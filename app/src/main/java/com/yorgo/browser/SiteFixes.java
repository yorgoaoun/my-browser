package com.yorgo.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.webkit.HttpAuthHandler;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fixes for things common sites need: a normal browser identity, sign-in boxes,
 * downloads made inside the page (data: and blob: links), undo for closed tabs
 * and reopening tabs after a restart.
 */
final class SiteFixes {
    private static final int CARD = 0xFF181B20, TEXT = 0xFFF2F4F5, MUTED = 0xFF9AA1AA, MINT = 0xFF5DE2B5;
    private static final long MAX_DOWNLOAD = 50L * 1024 * 1024;
    private static final int CHUNK = 512 * 1024; // a multiple of 4, so each base64 piece decodes on its own
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static int nextDownload;

    private SiteFixes() { }

    // ---------- browser identity ----------

    /** Removes the parts of the web engine's identity that tell sites it's an in-app view. */
    static String cleanAgent(String agent) {
        if (agent == null) return null;
        return agent.replace("; wv)", ")").replace("Version/4.0 ", "");
    }

    // ---------- sign-in boxes (HTTP authentication) ----------

    /** Asks for a user name and password. Nothing is saved. */
    static void askHttpAuth(Activity activity, HttpAuthHandler handler, String host, String realm) {
        float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * d);
        box.setPadding(pad, Math.round(8 * d), pad, 0);
        EditText user = field(activity, "User name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_NORMAL);
        EditText pass = field(activity, "Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(user);
        box.addView(pass);
        String where = TextUtils.isEmpty(host) ? "This site" : host;
        final boolean[] answered = {false};
        AlertDialog dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Sign in")
                .setMessage(where + " asks for a user name and password.")
                .setView(box)
                .setPositiveButton("Sign in", (dlg, w) -> {
                    answered[0] = true;
                    handler.proceed(user.getText().toString(), pass.getText().toString());
                })
                .setNegativeButton("Cancel", (dlg, w) -> { answered[0] = true; handler.cancel(); })
                .create();
        dialog.setOnDismissListener(dlg -> { if (!answered[0]) handler.cancel(); });
        dialog.show();
    }

    private static EditText field(Context context, String hint, int type) {
        EditText e = new EditText(context);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setTextSize(16);
        return e;
    }

    // ---------- downloads made inside the page ----------

    /** Saves a data: link. Returns false if it isn't one. */
    static boolean saveDataUrl(Activity activity, String url, String disposition, String mime) {
        if (url == null || !url.startsWith("data:")) return false;
        int comma = url.indexOf(',');
        if (comma < 0) { toast(activity, "This download couldn't start"); return true; }
        if (url.length() - comma > MAX_DOWNLOAD * 4 / 3 + 16) { toast(activity, "This file is too big to save"); return true; }
        String meta = url.substring(5, comma);
        boolean base64 = meta.endsWith(";base64");
        String type = meta.split(";", 2)[0];
        if (TextUtils.isEmpty(type)) type = TextUtils.isEmpty(mime) ? "text/plain" : mime;
        String payload = url.substring(comma + 1);
        String name = fileName(url, disposition, type);
        Context app = activity.getApplicationContext();
        final String fileType = type;
        toast(activity, "Downloading " + name);
        WRITER.execute(() -> {
            Target target = null;
            try {
                byte[] bytes = base64 ? Base64.decode(payload, Base64.DEFAULT)
                        : Uri.decode(payload).getBytes(StandardCharsets.UTF_8);
                target = Target.open(app, name, fileType);
                target.out.write(bytes);
                target.commit(app);
                done(app, "Saved " + name + " to Downloads");
            } catch (IOException | IllegalArgumentException e) {
                if (target != null) target.abort(app);
                done(app, "This download couldn't be saved");
            }
        });
        return true;
    }

    /**
     * Saves a blob: link. The file only exists inside the page, so the page reads it
     * and hands it over in pieces of 512 KB.
     */
    static void saveBlob(Activity activity, WebView web, String url, String disposition, String mime) {
        if (url == null || !url.startsWith("blob:https://")) { toast(activity, "Only secure downloads are allowed"); return; }
        int id = ++nextDownload;
        String slot = "window.__mbDl&&window.__mbDl[" + id + "]";
        String start = "(function(){try{window.__mbDl=window.__mbDl||{};var k=" + id + ";window.__mbDl[k]={s:'p'};"
                + "fetch(" + JSONObject.quote(url) + ").then(function(r){return r.blob();}).then(function(b){"
                + "if(b.size>" + MAX_DOWNLOAD + "){window.__mbDl[k]={s:'big'};return;}"
                + "var f=new FileReader();f.onload=function(){var d=String(f.result);"
                + "window.__mbDl[k]={s:'d',m:b.type||'',d:d.substring(d.indexOf(',')+1)};};"
                + "f.onerror=function(){window.__mbDl[k]={s:'e'};};f.readAsDataURL(b);"
                + "}).catch(function(){window.__mbDl[k]={s:'e'};});}catch(e){}return 1;})()";
        toast(activity, "Preparing download");
        web.evaluateJavascript(start, null);
        Context app = activity.getApplicationContext();
        poll(app, web, id, slot, url, disposition, mime, 0);
    }

    private static void poll(Context app, WebView web, int id, String slot, String url,
                             String disposition, String mime, int tries) {
        if (tries > 200) { forget(web, id); done(app, "This download couldn't be saved"); return; } // about 60 seconds
        String check = "(function(){var x=" + slot + ";if(!x)return 'n';if(x.s!=='d')return x.s;"
                + "return 'd:'+x.d.length+':'+x.m;})()";
        web.evaluateJavascript(check, r -> {
            String state = jsString(r);
            if (state == null || "n".equals(state) || "e".equals(state)) {
                if (tries > 3 || "e".equals(state)) { forget(web, id); done(app, "This download couldn't be saved"); }
                else MAIN.postDelayed(() -> poll(app, web, id, slot, url, disposition, mime, tries + 1), 300);
                return;
            }
            if ("big".equals(state)) { forget(web, id); done(app, "This file is too big to save"); return; }
            if ("p".equals(state)) {
                MAIN.postDelayed(() -> poll(app, web, id, slot, url, disposition, mime, tries + 1), 300);
                return;
            }
            String[] parts = state.split(":", 3);
            if (parts.length < 2) { forget(web, id); done(app, "This download couldn't be saved"); return; }
            long length;
            try { length = Long.parseLong(parts[1]); } catch (NumberFormatException e) { length = -1; }
            if (length < 0) { forget(web, id); done(app, "This download couldn't be saved"); return; }
            String type = parts.length > 2 && !parts[2].isEmpty() ? parts[2] : mime;
            if (TextUtils.isEmpty(type)) type = "application/octet-stream";
            String name = fileName(url, disposition, type);
            final String fileType = type;
            final Target[] target = new Target[1];
            WRITER.execute(() -> {
                try { target[0] = Target.open(app, name, fileType); }
                catch (IOException e) { target[0] = null; }
            });
            readChunk(app, web, id, slot, length, 0, target, name);
        });
    }

    private static void readChunk(Context app, WebView web, int id, String slot, long length, long offset,
                                  Target[] target, String name) {
        if (offset >= length) {
            forget(web, id);
            WRITER.execute(() -> {
                if (target[0] == null) { done(app, "This download couldn't be saved"); return; }
                try { target[0].commit(app); done(app, "Saved " + name + " to Downloads"); }
                catch (IOException e) { target[0].abort(app); done(app, "This download couldn't be saved"); }
            });
            return;
        }
        String read = "(function(){var x=" + slot + ";return x?x.d.substr(" + offset + "," + CHUNK + "):null;})()";
        web.evaluateJavascript(read, r -> {
            String piece = jsString(r);
            if (piece == null || piece.isEmpty()) {
                forget(web, id);
                WRITER.execute(() -> {
                    if (target[0] != null) target[0].abort(app);
                    done(app, "This download couldn't be saved");
                });
                return;
            }
            WRITER.execute(() -> {
                if (target[0] == null) return;
                try { target[0].out.write(Base64.decode(piece, Base64.DEFAULT)); }
                catch (IOException | IllegalArgumentException e) { target[0].abort(app); target[0] = null; }
            });
            readChunk(app, web, id, slot, length, offset + piece.length(), target, name);
        });
    }

    private static void forget(WebView web, int id) {
        web.evaluateJavascript("(function(){if(window.__mbDl)delete window.__mbDl[" + id + "];})()", null);
    }

    /** evaluateJavascript hands results back as JSON; this turns a JSON string into text. */
    private static String jsString(String json) {
        if (json == null || "null".equals(json)) return null;
        try { return new JSONArray("[" + json + "]").getString(0); }
        catch (JSONException e) { return null; }
    }

    private static String fileName(String url, String disposition, String mime) {
        String ext = mime == null ? null : MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (!TextUtils.isEmpty(disposition)) {
            String guess = URLUtil.guessFileName(url.startsWith("data:") ? "https://x/" : url, disposition, mime);
            if (!TextUtils.isEmpty(guess)) return clean(guess);
        }
        return "download-" + (System.currentTimeMillis() / 1000) + (ext == null ? "" : "." + ext);
    }

    private static String clean(String name) {
        String n = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (n.isEmpty() || n.startsWith(".")) n = "download" + n;
        return n.length() > 120 ? n.substring(n.length() - 120) : n;
    }

    /** A file being written to the phone's Downloads folder. */
    private static final class Target {
        OutputStream out;
        Uri uri;
        File file;

        static Target open(Context app, String name, String mime) throws IOException {
            Target t = new Target();
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                if (mime != null) v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                ContentResolver resolver = app.getContentResolver();
                t.uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (t.uri == null) throw new IOException("no download slot");
                t.out = resolver.openOutputStream(t.uri);
                if (t.out == null) throw new IOException("can't write");
            } else {
                @SuppressWarnings("deprecation")
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("no Downloads folder");
                File f = new File(dir, name);
                int dot = name.lastIndexOf('.');
                String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
                for (int i = 1; f.exists() && i < 100; i++) f = new File(dir, base + " (" + i + ")" + ext);
                t.file = f;
                t.out = new FileOutputStream(f);
            }
            return t;
        }

        void commit(Context app) throws IOException {
            out.close();
            if (uri != null) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.IS_PENDING, 0);
                app.getContentResolver().update(uri, v, null, null);
            } else if (file != null) {
                MediaScannerConnection.scanFile(app, new String[]{file.getAbsolutePath()}, null, null);
            }
        }

        void abort(Context app) {
            try { out.close(); } catch (IOException ignored) { }
            if (uri != null) app.getContentResolver().delete(uri, null, null);
            else if (file != null) //noinspection ResultOfMethodCallIgnored
                file.delete();
        }
    }

    private static void done(Context app, String message) {
        MAIN.post(() -> Toast.makeText(app, message, Toast.LENGTH_SHORT).show());
    }

    private static void toast(Context context, String message) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    // ---------- reopening tabs after a restart ----------

    private static SharedPreferences tabPrefs(Context c) {
        return c.getSharedPreferences("tabs", Context.MODE_PRIVATE);
    }

    static void saveTabs(Context c, ArrayList<String> urls, int current) {
        tabPrefs(c).edit().putString("urls", TextUtils.join("\n", urls)).putInt("current", current).apply();
    }

    static ArrayList<String> savedTabs(Context c) {
        ArrayList<String> out = new ArrayList<>();
        String raw = tabPrefs(c).getString("urls", "");
        for (String u : raw.split("\n")) if (u.startsWith("https://") && out.size() < 8) out.add(u);
        return out;
    }

    static int savedCurrent(Context c) { return tabPrefs(c).getInt("current", 0); }

    static void clearSavedTabs(Context c) { tabPrefs(c).edit().clear().apply(); }

    // ---------- "Tab closed · Undo" bar ----------

    /** A small dark bar that offers to bring back the last closed tab for 4 seconds. */
    static final class UndoBar {
        final LinearLayout view;
        private final TextView label;
        private Runnable undo;
        private final Runnable hide = this::hide;

        UndoBar(Context c) {
            float d = c.getResources().getDisplayMetrics().density;
            view = new LinearLayout(c);
            view.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(CARD);
            bg.setCornerRadius(12 * d);
            bg.setStroke(Math.max(1, Math.round(d)), 0xFF2A2F37);
            view.setBackground(bg);
            view.setElevation(6 * d);
            view.setPadding(Math.round(16 * d), 0, Math.round(4 * d), 0);
            label = new TextView(c);
            label.setTextColor(TEXT);
            label.setTextSize(14);
            view.addView(label, new LinearLayout.LayoutParams(-2, -2));
            TextView action = new TextView(c);
            action.setText("Undo");
            action.setTextColor(MINT);
            action.setTextSize(14);
            action.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            action.setGravity(Gravity.CENTER);
            action.setPadding(Math.round(16 * d), 0, Math.round(16 * d), 0);
            action.setContentDescription("Undo, reopen the closed tab");
            action.setOnClickListener(v -> {
                Runnable r = undo;
                hide();
                if (r != null) r.run();
            });
            view.addView(action, new LinearLayout.LayoutParams(-2, Math.round(48 * d)));
            view.setVisibility(View.GONE);
        }

        void show(String text, Runnable onUndo) {
            undo = onUndo;
            label.setText(text);
            view.removeCallbacks(hide);
            view.animate().cancel();
            view.setAlpha(0f);
            view.setVisibility(View.VISIBLE);
            view.bringToFront();
            view.animate().alpha(1f).setDuration(150).start();
            view.postDelayed(hide, 4000);
        }

        void hide() {
            undo = null;
            view.removeCallbacks(hide);
            if (view.getVisibility() != View.VISIBLE) return;
            view.animate().alpha(0f).setDuration(150).withEndAction(() -> view.setVisibility(View.GONE)).start();
        }
    }
}
