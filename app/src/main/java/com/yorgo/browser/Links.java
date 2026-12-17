package com.yorgo.browser;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.widget.Toast;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Links coming from other apps, the long-press menu's address checks, file uploads for web forms,
 * and the page shown when a site can't be reached.
 */
final class Links {
    static final int REQUEST_FILES = 4712; // Privacy uses 4711
    private static final Pattern WEB_LINK = Pattern.compile("https?://[^\\s<>\"]+", Pattern.CASE_INSENSITIVE);

    private ValueCallback<Uri[]> pendingFiles;

    // ---------- links from other apps ----------

    /**
     * What another app asked to open: a web address, or words to search for. Returns null for
     * anything else, so other schemes (file:, content:, intent:, javascript:) are never opened.
     */
    static String fromIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return null;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) {
            Uri data = intent.getData();
            if (data == null) return null;
            String scheme = data.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return null;
            return data.toString();
        }
        if (Intent.ACTION_SEND.equals(action) && "text/plain".equals(intent.getType())) {
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (text == null) return null;
            String shared = text.toString().trim();
            Matcher link = WEB_LINK.matcher(shared);
            if (link.find()) return link.group();
            return words(shared);
        }
        if (Intent.ACTION_WEB_SEARCH.equals(action)) {
            return words(intent.getStringExtra(SearchManager.QUERY));
        }
        return null;
    }

    private static String words(String text) {
        if (text == null) return null;
        String t = text.trim().replace('\n', ' ');
        if (t.isEmpty()) return null;
        return t.length() > 300 ? t.substring(0, 300) : t;
    }

    static boolean isHttps(String url) {
        return url != null && url.regionMatches(true, 0, "https://", 0, 8) && Uri.parse(url).getHost() != null;
    }

    // ---------- file uploads ----------

    /** Opens the phone's file picker for a web form. The page's callback is always answered. */
    void chooseFiles(Activity activity, ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        cancelFiles(); // a page asking again must not leave the first request hanging
        Intent pick;
        try {
            pick = params.createIntent();
        } catch (RuntimeException e) {
            callback.onReceiveValue(null);
            return;
        }
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        if (params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
            pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        pendingFiles = callback;
        try {
            activity.startActivityForResult(Intent.createChooser(pick, "Choose a file"), REQUEST_FILES);
        } catch (ActivityNotFoundException e) {
            pendingFiles = null;
            callback.onReceiveValue(null);
            Toast.makeText(activity, "No app can pick files", Toast.LENGTH_SHORT).show();
        }
    }

    /** Returns true when the result belonged to a file upload. */
    boolean onResult(int request, int result, Intent data) {
        if (request != REQUEST_FILES) return false;
        ValueCallback<Uri[]> callback = pendingFiles;
        pendingFiles = null;
        if (callback == null) return true;
        Uri[] files = null;
        if (result == Activity.RESULT_OK && data != null) {
            ClipData many = data.getClipData();
            if (many != null && many.getItemCount() > 0) {
                files = new Uri[many.getItemCount()];
                for (int i = 0; i < files.length; i++) files[i] = many.getItemAt(i).getUri();
            } else {
                files = WebChromeClient.FileChooserParams.parseResult(result, data);
            }
        }
        callback.onReceiveValue(files);
        return true;
    }

    void cancelFiles() {
        if (pendingFiles != null) {
            pendingFiles.onReceiveValue(null);
            pendingFiles = null;
        }
    }

    // ---------- error page ----------

    /** Only real "couldn't reach the site" failures; a cancelled load or a download is not one. */
    static boolean isNetworkFailure(int code) {
        switch (code) {
            case android.webkit.WebViewClient.ERROR_HOST_LOOKUP:
            case android.webkit.WebViewClient.ERROR_CONNECT:
            case android.webkit.WebViewClient.ERROR_TIMEOUT:
            case android.webkit.WebViewClient.ERROR_IO:
            case android.webkit.WebViewClient.ERROR_FAILED_SSL_HANDSHAKE:
            case android.webkit.WebViewClient.ERROR_REDIRECT_LOOP:
            case android.webkit.WebViewClient.ERROR_PROXY_AUTHENTICATION:
                return true;
            default:
                return false;
        }
    }

    /** A plain dark page for a site that couldn't load. Only the escaped address goes into it. */
    static String errorPage(String failingUrl) {
        Uri u = failingUrl == null ? null : Uri.parse(failingUrl);
        String host = u == null || u.getHost() == null ? "This site" : escape(u.getHost());
        String retry = isHttps(failingUrl)
                ? "<a class=\"b\" href=\"" + escape(failingUrl) + "\">Retry</a>"
                : "";
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"color-scheme\" content=\"dark\"><style>"
                + "html,body{margin:0;height:100%;background:#0E1013;color:#F2F4F5;"
                + "font-family:system-ui,sans-serif;-webkit-tap-highlight-color:transparent}"
                + "main{display:flex;flex-direction:column;justify-content:center;min-height:100%;"
                + "padding:0 28px;box-sizing:border-box}"
                + "h1{font-size:24px;font-weight:500;margin:0 0 8px;letter-spacing:-.01em}"
                + "p{color:#9AA1AA;font-size:16px;line-height:1.5;margin:0 0 28px}"
                + ".h{color:#F2F4F5;word-break:break-all}"
                + ".b{display:inline-block;background:#5DE2B5;color:#0E1013;text-decoration:none;"
                + "font-size:16px;font-weight:500;padding:14px 28px;border-radius:24px}"
                + ".b:active{transform:scale(.97)}"
                + "</style></head><body><main>"
                + "<h1>Can't open this page</h1>"
                + "<p><span class=\"h\">" + host + "</span> didn't load. Check your connection.</p>"
                + "<div>" + retry + "</div>"
                + "</main></body></html>";
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&#39;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }
}
