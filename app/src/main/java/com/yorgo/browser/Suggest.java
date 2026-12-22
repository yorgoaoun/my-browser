package com.yorgo.browser;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The address field's helpers: suggestions while typing (your sites, shortcuts, history and,
 * with DuckDuckGo, its search suggestions), and showing just the site's name when not typing.
 */
final class Suggest {
    interface Host {
        /** Opens a typed address or search. */
        void go(String text);
        /** The search address the words are added to. */
        String searchPrefix();
        /** Local places to match: {title, url}. History must already leave out private tabs. */
        List<String[]> places();
    }

    private static final int CARD = 0xFF181B20, TEXT = 0xFFF2F4F5, MUTED = 0xFF9AA1AA, MINT = 0xFF5DE2B5;
    private static final int MAX_ROWS = 6, MAX_LOCAL = 3;
    private static final String DDG = "https://duckduckgo.com/";

    private final Activity activity;
    private final EditText address;
    private final ImageView pillIcon;
    private final Host host;
    private final LinearLayout list;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "suggest");
        t.setDaemon(true);
        return t;
    });
    private Future<?> pending;
    private int generation;
    private boolean programmatic;
    private String fullUrl;

    Suggest(Activity activity, EditText address, ImageView pillIcon, Host host) {
        this.activity = activity;
        this.address = address;
        this.pillIcon = pillIcon;
        this.host = host;
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(18));
        list.setBackground(bg);
        list.setClipToOutline(true);
        list.setVisibility(View.GONE);

        address.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (!programmatic && address.hasFocus()) update(s.toString().trim());
            }
        });
        address.setOnFocusChangeListener((v, focused) -> {
            if (focused) {
                // Full address while typing, so it can be edited or copied.
                if (fullUrl != null) setText(fullUrl);
                address.selectAll();
                pillIcon.setImageResource(R.drawable.ic_search);
            } else {
                hide();
                showUrl(fullUrl);
            }
        });
    }

    /** The list, placed above the search pill. */
    View view() { return list; }

    // ---------- the address itself ----------

    /** Use instead of address.setText(url): shows just the site's name when not typing. */
    void showUrl(String url) {
        fullUrl = url;
        if (address.hasFocus()) return;
        if (url == null || url.isEmpty()) {
            setText("");
            pillIcon.setImageResource(R.drawable.ic_search);
            return;
        }
        Uri u = Uri.parse(url);
        String h = u.getHost();
        boolean secure = "https".equals(u.getScheme());
        setText(h == null ? url : h.startsWith("www.") ? h.substring(4) : h);
        pillIcon.setImageResource(secure ? R.drawable.ic_lock : R.drawable.ic_search);
    }

    private void setText(String text) {
        programmatic = true;
        address.setText(text);
        programmatic = false;
    }

    // ---------- suggestions ----------

    boolean isShowing() { return list.getVisibility() == View.VISIBLE; }

    void hide() {
        generation++;
        main.removeCallbacksAndMessages(null);
        if (pending != null) pending.cancel(true);
        list.removeAllViews();
        list.setVisibility(View.GONE);
    }

    /** Back closes the list first. */
    boolean onBack() {
        if (!isShowing()) return false;
        hide();
        return true;
    }

    private void update(String typed) {
        final int gen = ++generation;
        main.removeCallbacksAndMessages(null);
        if (pending != null) pending.cancel(true);
        if (typed.isEmpty()) { hide(); return; }

        ArrayList<String[]> local = matchLocal(typed);
        render(local, new ArrayList<>());
        boolean remote = host.searchPrefix().startsWith(DDG) && !looksLikeUrl(typed);
        if (!remote) return;
        // Wait for a pause in typing, then ask; older answers are dropped.
        main.postDelayed(() -> {
            if (gen != generation) return;
            pending = net.submit(() -> {
                List<String> words = fetch(typed);
                main.post(() -> {
                    if (gen != generation || !address.hasFocus()) return;
                    render(local, words);
                });
            });
        }, 200);
    }

    private ArrayList<String[]> matchLocal(String typed) {
        String q = typed.toLowerCase(Locale.ROOT);
        ArrayList<String[]> starts = new ArrayList<>(), contains = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (String[] p : host.places()) {
            if (p == null || p.length < 2 || TextUtils.isEmpty(p[1]) || !seen.add(p[1].toLowerCase(Locale.ROOT).replaceFirst("^https?://(www\\.)?", "").replaceAll("/+$", ""))) continue;
            Uri u = Uri.parse(p[1]);
            String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            String bare = h.startsWith("www.") ? h.substring(4) : h.startsWith("m.") ? h.substring(2) : h;
            String title = p[0] == null ? "" : p[0].toLowerCase(Locale.ROOT);
            if (bare.startsWith(q) || title.startsWith(q)) starts.add(p);
            else if (p[1].toLowerCase(Locale.ROOT).contains(q) || title.contains(q)) contains.add(p);
        }
        starts.addAll(contains);
        ArrayList<String[]> out = new ArrayList<>();
        for (int i = 0; i < starts.size() && out.size() < MAX_LOCAL; i++) out.add(starts.get(i));
        return out;
    }

    private void render(List<String[]> places, List<String> words) {
        list.removeAllViews();
        int rows = 0;
        for (String[] p : places) {
            if (rows >= MAX_ROWS) break;
            String title = TextUtils.isEmpty(p[0]) ? Uri.parse(p[1]).getHost() : p[0];
            list.addView(row(R.drawable.ic_globe, title, p[1], p[1], p[1]), rowParams());
            rows++;
        }
        for (String w : words) {
            if (rows >= MAX_ROWS) break;
            list.addView(row(R.drawable.ic_search, w, null, w, w), rowParams());
            rows++;
        }
        list.setVisibility(rows == 0 ? View.GONE : View.VISIBLE);
    }

    private LinearLayout.LayoutParams rowParams() {
        return new LinearLayout.LayoutParams(-1, dp(52));
    }

    private View row(int iconRes, String title, String subtitle, String opens, String fills) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), 0, 0, 0);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(0x14FFFFFF));
        states.addState(new int[]{}, new ColorDrawable(0x00000000));
        row.setBackground(states);

        ImageView icon = new ImageView(activity);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(MUTED));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));

        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(dp(14), 0, dp(4), 0);
        TextView t = new TextView(activity);
        t.setText(title);
        t.setTextColor(TEXT);
        t.setTextSize(15);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(t);
        if (subtitle != null) {
            TextView s = new TextView(activity);
            s.setText(subtitle.replaceFirst("^https://(www\\.)?", ""));
            s.setTextColor(MUTED);
            s.setTextSize(12);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(s);
        }
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));

        ImageView fill = new ImageView(activity);
        fill.setImageResource(R.drawable.ic_fill);
        fill.setImageTintList(ColorStateList.valueOf(MUTED));
        fill.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        fill.setPadding(dp(14), dp(14), dp(14), dp(14));
        fill.setContentDescription("Put \"" + title + "\" in the address field");
        fill.setOnClickListener(v -> {
            address.setText(fills);
            address.setSelection(address.getText().length());
        });
        row.addView(fill, new LinearLayout.LayoutParams(dp(52), dp(52)));

        row.setContentDescription(title);
        row.setOnClickListener(v -> {
            hide();
            host.go(opens);
        });
        return row;
    }

    // ---------- DuckDuckGo search suggestions ----------

    private static boolean looksLikeUrl(String s) {
        return s.startsWith("http://") || s.startsWith("https://") || (!s.contains(" ") && s.contains("."));
    }

    /** Asks DuckDuckGo for search suggestions; any problem just means none. */
    private static List<String> fetch(String typed) {
        ArrayList<String> out = new ArrayList<>();
        HttpURLConnection c = null;
        try {
            URL url = new URL(DDG + "ac/?type=list&q=" + Uri.encode(typed));
            c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200 || !"https".equals(c.getURL().getProtocol())) return out;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) > 0; ) {
                    body.write(buf, 0, n);
                    if (body.size() > 64 * 1024) return out;
                    if (Thread.currentThread().isInterrupted()) return out;
                }
            }
            JSONArray a = new JSONArray(new String(body.toByteArray(), StandardCharsets.UTF_8));
            JSONArray words = a.optJSONArray(1);
            if (words == null) return out;
            for (int i = 0; i < words.length() && out.size() < MAX_ROWS; i++) {
                String w = words.optString(i, "").trim();
                if (!w.isEmpty() && !w.equalsIgnoreCase(typed)) out.add(w);
            }
        } catch (IOException | org.json.JSONException | RuntimeException ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return out;
    }

    private int dp(int v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }
}
