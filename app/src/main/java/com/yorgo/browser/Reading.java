package com.yorgo.browser;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.webkit.WebView;
import android.widget.Toast;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewFeature;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

/** Reader mode, page translation, dark pages and private tabs. */
final class Reading {
    /** Web views of private tabs. A history feature should skip these. */
    private static final Set<WebView> PRIVATE = Collections.newSetFromMap(new WeakHashMap<>());

    private final Activity activity;
    private final SharedPreferences prefs;
    private String readerScript;

    Reading(Activity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences("reading", Context.MODE_PRIVATE);
    }

    // ---------- private tabs ----------

    static boolean isPrivate(WebView web) { return web != null && PRIVATE.contains(web); }

    static void markPrivate(WebView web) { PRIVATE.add(web); }

    /** Call before destroying a private tab's web view. */
    static void forgetPrivate(WebView web) {
        if (!PRIVATE.remove(web)) return;
        web.clearHistory();
        web.clearCache(true);
        web.clearFormData();
    }

    // ---------- reader mode ----------

    /** Switches the current page to a clean reading layout, or back to the normal page. */
    void toggleReader(WebView web) {
        String url = web.getUrl();
        if (url == null || !url.startsWith("https://")) { toast("Open an article first"); return; }
        web.evaluateJavascript(readerScript(), result -> {
            if ("\"none\"".equals(result) || result == null || "null".equals(result))
                toast("Reader mode isn't available on this page");
        });
    }

    private String readerScript() {
        if (readerScript != null) return readerScript;
        try (InputStream in = activity.getResources().openRawResource(R.raw.reader)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            readerScript = out.toString("UTF-8");
        } catch (IOException e) {
            readerScript = "'none'";
        }
        return readerScript;
    }

    // ---------- translation ----------

    /** Address that shows the page translated into the phone's language, or null if it can't be. */
    static String translateUrl(String url) {
        if (url == null || !url.startsWith("https://")) return null;
        String host = Uri.parse(url).getHost();
        if (host != null && (host.endsWith("translate.goog") || host.equals("translate.google.com"))) return null;
        String lang = Locale.getDefault().getLanguage();
        if (lang.isEmpty()) lang = "en";
        return "https://translate.google.com/translate?sl=auto&tl=" + Uri.encode(lang) + "&u=" + Uri.encode(url);
    }

    // ---------- dark pages ----------

    boolean darkOn() { return prefs.getBoolean("dark", true); }

    String darkLabel() { return "Dark pages: " + (darkOn() ? "On" : "Off"); }

    static boolean darkSupported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING);
    }

    /** Flips the setting. Apply it to every tab afterwards with applyDark. */
    void toggleDark() {
        if (!darkSupported()) { toast("Dark pages need Android 13 or a newer web engine"); return; }
        prefs.edit().putBoolean("dark", !darkOn()).apply();
        toast(darkOn() ? "Light pages will be shown dark" : "Pages keep their own colors");
    }

    /** Lets the web engine darken light pages. Pages that already have a dark style keep it. */
    void applyDark(WebView web) {
        if (!darkSupported()) return;
        try {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.getSettings(), darkOn());
        } catch (RuntimeException ignored) { }
    }

    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
