package com.yorgo.browser;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Real website icons for tiles and list rows.
 * Sources: the icon a visited page reports, otherwise DuckDuckGo's icon service (no Google lookup).
 * Icons are cached in memory and on disk; they are not personal browsing data, so wiping keeps them.
 */
final class Favicons {
    private static final long FRESH = 14L * 24 * 60 * 60 * 1000;
    private static final long RETRY_AFTER = 24L * 60 * 60 * 1000;
    private static final int MAX_BYTES = 256 * 1024;
    private static final int STORE_PX = 96;
    private static final int CARD = 0xFF181B20, MUTED = 0xFF9AA1AA;

    private final Context app;
    private final Resources res;
    private final File dir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };

    Favicons(Context context) {
        app = context.getApplicationContext();
        res = app.getResources();
        dir = new File(app.getCacheDir(), "icons");
    }

    /** Called with the icon a page reports while the user visits it. Not used for private tabs. */
    void remember(String host, Bitmap icon) {
        String key = key(host);
        if (key == null || icon == null || icon.getWidth() < 16) return;
        Bitmap small = shrink(icon);
        memory.put(key, small);
        work.execute(() -> save(key, small));
    }

    /** Shows the site's icon in a letter tile (the letter stays if no icon is found). */
    void into(TextView tile, String host, int sizePx, boolean allowNetwork) {
        String key = key(host);
        if (key == null) return;
        tile.setTag(key);
        Bitmap cached = memory.get(key);
        if (cached != null) { apply(tile, key, cached, sizePx); return; }
        work.execute(() -> {
            Bitmap icon = load(key, host, allowNetwork);
            if (icon != null) main.post(() -> apply(tile, key, icon, sizePx));
        });
    }

    /** A small rounded icon for list rows: the site's icon, or its first letter until one arrives. */
    TextView rowIcon(String host, int boxPx, int iconPx, int marginEndPx, boolean allowNetwork) {
        TextView v = new TextView(app);
        String key = key(host);
        v.setText(key == null ? "" : key.substring(0, 1).toUpperCase(Locale.ROOT));
        v.setTextSize(13);
        v.setTextColor(MUTED);
        v.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(boxPx / 4f);
        v.setBackground(bg);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(boxPx, boxPx);
        p.setMarginEnd(marginEndPx);
        v.setLayoutParams(p);
        if (key != null) into(v, host, iconPx, allowNetwork);
        return v;
    }

    // ---------- inside ----------

    private void apply(TextView tile, String key, Bitmap icon, int sizePx) {
        if (!key.equals(tile.getTag())) return; // the view now shows another site
        Bitmap sized = Bitmap.createScaledBitmap(icon, sizePx, sizePx, true);
        sized.setDensity(res.getDisplayMetrics().densityDpi);
        tile.setForeground(new BitmapDrawable(res, sized));
        tile.setForegroundGravity(Gravity.CENTER);
        tile.setText("");
    }

    /** Runs on a background thread. */
    private Bitmap load(String key, String host, boolean allowNetwork) {
        File png = new File(dir, key + ".png");
        File fail = new File(dir, key + ".fail");
        long now = System.currentTimeMillis();
        if (png.exists()) {
            Bitmap b = BitmapFactory.decodeFile(png.getPath());
            if (b != null) {
                memory.put(key, b);
                if (now - png.lastModified() < FRESH || !allowNetwork) return b;
                Bitmap fresh = download(host);
                if (fresh != null) { memory.put(key, fresh); save(key, fresh); return fresh; }
                return b;
            }
        }
        if (!allowNetwork) return null;
        if (fail.exists() && now - fail.lastModified() < RETRY_AFTER) return null;
        Bitmap b = download(host);
        if (b == null) {
            try { dir.mkdirs(); new FileOutputStream(fail).close(); fail.setLastModified(now); }
            catch (IOException ignored) { }
            return null;
        }
        memory.put(key, b);
        save(key, b);
        fail.delete();
        return b;
    }

    private Bitmap download(String host) {
        String address = "https://icons.duckduckgo.com/ip3/" + host.toLowerCase(Locale.ROOT) + ".ico";
        try {
            for (int hop = 0; hop < 3; hop++) {
                HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                c.setRequestProperty("Accept", "image/*");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String next = c.getHeaderField("Location");
                    c.disconnect();
                    if (next == null) return null;
                    next = new URL(new URL(address), next).toString();
                    if (!next.startsWith("https://")) return null;
                    address = next;
                    continue;
                }
                if (code != 200 || c.getContentLength() > MAX_BYTES) { c.disconnect(); return null; }
                byte[] data;
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    for (int n; (n = in.read(buf)) > 0; ) {
                        out.write(buf, 0, n);
                        if (out.size() > MAX_BYTES) return null;
                    }
                    data = out.toByteArray();
                } finally {
                    c.disconnect();
                }
                return decode(data);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return null;
    }

    private static Bitmap decode(byte[] data) {
        if (data.length < 64) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth < 16 || bounds.outHeight < 16) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        int sample = 1;
        while (Math.min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= STORE_PX) sample *= 2;
        opts.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        return b == null ? null : shrink(b);
    }

    private static Bitmap shrink(Bitmap b) {
        int side = Math.max(b.getWidth(), b.getHeight());
        if (side <= STORE_PX) return b;
        float f = STORE_PX / (float) side;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * f)),
                Math.max(1, Math.round(b.getHeight() * f)), true);
    }

    private void save(String key, Bitmap b) {
        dir.mkdirs();
        File png = new File(dir, key + ".png");
        File part = new File(dir, key + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (IOException e) {
            part.delete();
            return;
        }
        if (!part.renameTo(png)) part.delete();
        new File(dir, key + ".fail").delete();
    }

    /** One cache entry per site: lower case, without "www." and "m.". */
    private static String key(String host) {
        if (host == null || host.isEmpty()) return null;
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("www.")) h = h.substring(4);
        else if (h.startsWith("m.")) h = h.substring(2);
        if (h.isEmpty()) return null;
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(h.getBytes("UTF-8"));
            StringBuilder s = new StringBuilder();
            for (byte x : d) s.append(String.format(Locale.ROOT, "%02x", x));
            return h.charAt(0) + s.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
