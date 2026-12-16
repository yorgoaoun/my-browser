package com.yorgo.browser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private static final int BG = 0xFF0E1013, CARD = 0xFF181B20, FIELD = 0xFF20242A;
    private static final int TEXT = 0xFFF2F4F5, MUTED = 0xFF9AA1AA, MINT = 0xFF5DE2B5;
    private static final int MAX_TABS = 8;
    private static final String SEARCH = "https://duckduckgo.com/?q=";

    /** A tab with home == true shows the start screen instead of its page. */
    private static class Tab { WebView web; boolean home = true; volatile String host; }

    private final ArrayList<Tab> tabs = new ArrayList<>();
    private Tab current;
    private Blocker blocker;
    private TextView blockedLabel;
    private final java.util.concurrent.atomic.AtomicInteger blocked = new java.util.concurrent.atomic.AtomicInteger();
    private volatile java.util.Set<String> unblockedSites = new java.util.HashSet<>();
    private FrameLayout root, pages;
    private LinearLayout ui;
    private View homeView, fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenDone;
    private EditText address;
    private ProgressBar progress;
    private TextView back, forward, tabCount;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        blocker = new Blocker(this);
        blocker.start();
        unblockedSites = new java.util.HashSet<>(getPreferences(MODE_PRIVATE)
                .getStringSet("off", new java.util.HashSet<>()));
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        ui = column();
        root.addView(ui, match());
        pages = new FrameLayout(this);
        ui.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
        homeView = buildHome();
        pages.addView(homeView, match());

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.INVISIBLE);
        ui.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        address = new EditText(this);
        address.setHint("Search or type a site");
        address.setHintTextColor(MUTED);
        address.setTextColor(TEXT);
        address.setTextSize(15);
        address.setSingleLine(true);
        address.setSelectAllOnFocus(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setBackground(round(FIELD, 26));
        address.setPadding(dp(18), dp(12), dp(18), dp(12));
        address.setOnEditorActionListener((v, action, event) -> {
            String typed = v.getText().toString().trim();
            if (!typed.isEmpty()) open(toUrl(typed));
            return true;
        });
        LinearLayout.LayoutParams field = new LinearLayout.LayoutParams(-1, -2);
        field.setMargins(dp(14), dp(6), dp(14), 0);
        ui.addView(address, field);

        LinearLayout bar = new LinearLayout(this);
        back = barButton(bar, "\u2190", "Back", v -> goBack());
        forward = barButton(bar, "\u2192", "Forward", v -> {
            if (current.home && current.web.getUrl() != null) { current.home = false; show(); }
            else if (current.web.canGoForward()) current.web.goForward();
        });
        barButton(bar, "\u2302", "Home", v -> { current.home = true; show(); });
        tabCount = barButton(bar, "1", "Tabs", v -> showTabs());
        barButton(bar, "\u22EE", "Menu", v -> showMenu());
        ui.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));

        // Keep content clear of the status bar, navigation bar and keyboard.
        ui.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });

        setContentView(root);
        newTab();
    }

    // ---------- tabs ----------

    private void newTab() {
        if (tabs.size() >= MAX_TABS) { toast("Close a tab first"); return; }
        Tab tab = new Tab();
        tab.web = buildWebView(tab);
        tabs.add(tab);
        pages.addView(tab.web, 0, match());
        current = tab;
        show();
    }

    private void closeTab(Tab tab) {
        tabs.remove(tab);
        pages.removeView(tab.web);
        tab.web.destroy();
        if (tabs.isEmpty()) newTab();
        else { if (current == tab) current = tabs.get(tabs.size() - 1); show(); }
    }

    private void show() {
        hideKeyboard();
        for (Tab t : tabs) {
            boolean visible = t == current && !t.home;
            t.web.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) t.web.onResume(); else t.web.onPause();
        }
        homeView.setVisibility(current.home ? View.VISIBLE : View.GONE);
        blockedLabel.setText(blocked.get() + " ads and trackers blocked since you opened the app");
        address.setText(current.home ? "" : current.web.getUrl());
        address.clearFocus();
        tabCount.setText(String.valueOf(tabs.size()));
        progress.setVisibility(View.INVISIBLE);
        updateButtons();
    }

    private void updateButtons() {
        back.setAlpha(current.home ? 0.35f : 1f);
        boolean canForward = current.home ? current.web.getUrl() != null : current.web.canGoForward();
        forward.setAlpha(canForward ? 1f : 0.35f);
    }

    private void showTabs() {
        String[] names = new String[tabs.size()];
        for (int i = 0; i < names.length; i++) {
            Tab t = tabs.get(i);
            String title = t.home || t.web.getTitle() == null ? "Home" : t.web.getTitle();
            names[i] = (t == current ? "\u25CF " : "") + title;
        }
        new AlertDialog.Builder(this).setTitle("Tabs")
                .setItems(names, (d, i) -> { current = tabs.get(i); show(); })
                .setPositiveButton("New tab", (d, w) -> newTab())
                .setNegativeButton("Close this tab", (d, w) -> closeTab(current))
                .show();
    }

    private void showMenu() {
        String host = current.home ? null : current.host;
        String toggle = host != null && unblockedSites.contains(host)
                ? "Block ads on this site" : "Allow ads on this site";
        String[] items = {"Reload", toggle, "Open in another browser", "Update app", "Clear my data"};
        new AlertDialog.Builder(this).setItems(items, (d, i) -> {
            if (i == 0 && !current.home) current.web.reload();
            if (i == 1) toggleBlocking(host);
            if (i == 2) openOutside();
            if (i == 3) updateApp();
            if (i == 4) clearData();
        }).show();
    }

    private void toggleBlocking(String host) {
        if (host == null) { toast("Open a site first"); return; }
        java.util.Set<String> next = new java.util.HashSet<>(unblockedSites);
        if (!next.remove(host)) next.add(host);
        unblockedSites = next;
        getPreferences(MODE_PRIVATE).edit().putStringSet("off", next).apply();
        current.web.reload();
    }

    /** Downloads the newest version in the phone's browser; opening the file installs it. */
    private void updateApp() {
        Intent view = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://github.com/yorgoaoun/my-browser/releases/latest/download/my-browser.apk"));
        try { startActivity(view); }
        catch (android.content.ActivityNotFoundException e) { toast("No other browser found"); }
    }

    private void openOutside() {
        if (current.home || current.web.getUrl() == null) { toast("Open a site first"); return; }
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(current.web.getUrl()));
        try { startActivity(Intent.createChooser(view, "Open with")); }
        catch (android.content.ActivityNotFoundException e) { toast("No other browser found"); }
    }

    private void clearData() {
        CookieManager.getInstance().removeAllCookies(null);
        WebStorage.getInstance().deleteAllData();
        current.web.clearCache(true);
        for (Tab t : new ArrayList<>(tabs)) { pages.removeView(t.web); t.web.destroy(); }
        tabs.clear();
        newTab();
        toast("Data cleared");
    }

    // ---------- loading ----------

    /** Turns typed text into a secure address, or a search. */
    private static String toUrl(String typed) {
        if (typed.startsWith("https://")) return typed;
        if (typed.startsWith("http://")) return "https://" + typed.substring(7);
        if (!typed.contains(" ") && typed.contains(".")) return "https://" + typed;
        return SEARCH + Uri.encode(typed);
    }

    private void open(String url) {
        current.home = false;
        current.web.loadUrl(url);
        show();
        address.setText(url);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView buildWebView(Tab tab) {
        WebView web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                if ("https".equals(scheme)) {
                    String url = request.getUrl().toString(), clean = Blocker.clean(url);
                    if (!request.isForMainFrame() || clean.equals(url) || !"GET".equals(request.getMethod())) return false;
                    view.loadUrl(clean);
                    return true;
                }
                if ("http".equals(scheme) && request.isForMainFrame())
                    view.loadUrl(toUrl(request.getUrl().toString()));
                return true; // other schemes would launch apps: blocked
            }
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                String page = tab.host;
                if (request.isForMainFrame() || (page != null && unblockedSites.contains(page))
                        || !blocker.shouldBlock(request.getUrl(), page)) return null;
                blocked.incrementAndGet();
                return new android.webkit.WebResourceResponse("text/plain", "utf-8",
                        new java.io.ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView view, String url) { hideAds(tab); }
            @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
                tab.host = Uri.parse(url).getHost();
                if (tab == current && !tab.home && !address.hasFocus()) address.setText(url);
            }
            @Override public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                if (tab != current || tab.home) return;
                if (!address.hasFocus()) address.setText(url);
                updateButtons();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int percent) {
                if (tab != current || tab.home) return;
                progress.setProgress(percent);
                progress.setVisibility(percent < 100 ? View.VISIBLE : View.INVISIBLE);
            }
            // Pop-ups are refused. A real link that asks for a new window opens in this tab.
            @Override public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
                WebView.HitTestResult hit = view.getHitTestResult();
                if (gesture && hit.getType() == WebView.HitTestResult.SRC_ANCHOR_TYPE && hit.getExtra() != null) {
                    view.loadUrl(toUrl(hit.getExtra()));
                } else {
                    toast("Pop-up blocked");
                }
                return false;
            }
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
            @Override public void onShowCustomView(View view, CustomViewCallback done) { enterFullscreen(view, done); }
            @Override public void onHideCustomView() { exitFullscreen(); }
        });

        web.setDownloadListener((url, agent, disposition, mime, length) -> toast("Downloads are not ready yet"));
        return web;
    }

    private void hideAds(Tab tab) {
        String host = tab.host;
        if (host == null || unblockedSites.contains(host)) return;
        tab.web.evaluateJavascript(blocker.hideScript(host), null);
        if (host.equals("youtube.com") || host.endsWith(".youtube.com"))
            tab.web.evaluateJavascript(Blocker.YOUTUBE_SCRIPT, null);
    }

    // ---------- full-screen video ----------

    private void enterFullscreen(View view, WebChromeClient.CustomViewCallback done) {
        if (fullscreen != null) { done.onCustomViewHidden(); return; }
        fullscreen = view;
        fullscreenDone = done;
        view.setBackgroundColor(Color.BLACK);
        view.setKeepScreenOn(true);
        root.addView(view, match());
        ui.setVisibility(View.GONE);
        systemBars(false);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void exitFullscreen() {
        if (fullscreen == null) return;
        root.removeView(fullscreen);
        fullscreen = null;
        ui.setVisibility(View.VISIBLE);
        systemBars(true);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        fullscreenDone.onCustomViewHidden();
    }

    @SuppressWarnings("deprecation")
    private void systemBars(boolean visible) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (visible) c.show(WindowInsets.Type.systemBars()); else c.hide(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(visible ? 0
                    : View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    // ---------- navigation and lifecycle ----------

    private void goBack() {
        if (current.home) return;
        if (current.web.canGoBack()) current.web.goBack();
        else { current.home = true; show(); }
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (fullscreen != null) exitFullscreen();
        else if (!current.home) goBack();
        else if (tabs.size() > 1) closeTab(current);
        else super.onBackPressed();
    }

    @Override protected void onPause() {
        super.onPause();
        if (current != null) current.web.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (current != null && !current.home) current.web.onResume();
    }

    @Override protected void onDestroy() {
        for (Tab t : tabs) t.web.destroy();
        super.onDestroy();
    }

    // ---------- views ----------

    private View buildHome() {
        LinearLayout home = column();
        home.setBackgroundColor(BG);
        home.setClickable(true);
        home.setPadding(dp(20), dp(36), dp(20), 0);
        home.addView(label("My Browser", 34, TEXT));
        blockedLabel = label("", 14, MINT);
        home.addView(blockedLabel);

        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(32), 0, 0);
        String[][] sites = {
                {"Y", "YouTube", "https://m.youtube.com"},
                {"G", "Google", "https://www.google.com"},
                {"N", "News", "https://news.google.com"},
                {"W", "Wiki", "https://www.wikipedia.org"}};
        for (String[] site : sites) {
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView tile = label(site[0], 22, MINT);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(round(CARD, 18));
            cell.addView(tile, new LinearLayout.LayoutParams(dp(60), dp(60)));
            TextView name = label(site[1], 12, MUTED);
            name.setPadding(0, dp(8), 0, 0);
            cell.addView(name, new LinearLayout.LayoutParams(-2, -2));
            cell.setOnClickListener(v -> open(site[2]));
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        home.addView(row);
        return home;
    }

    private TextView barButton(LinearLayout bar, String icon, String name, View.OnClickListener tap) {
        TextView b = label(icon, 22, MUTED);
        b.setGravity(Gravity.CENTER);
        b.setContentDescription(name);
        b.setOnClickListener(tap);
        bar.addView(b, new LinearLayout.LayoutParams(0, -1, 1));
        return b;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView label(String text, int size, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private void hideKeyboard() {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
