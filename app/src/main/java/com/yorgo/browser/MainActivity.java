package com.yorgo.browser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.text.NumberFormat;
import java.util.ArrayList;

public class MainActivity extends Activity {
    // Colors. Secondary text (MUTED) is about 7.4:1 on BG and 6.8:1 on CARD.
    private static final int BG = 0xFF0E1013, CARD = 0xFF181B20, FIELD = 0xFF20242A, PRESSED = 0xFF262B32;
    private static final int TEXT = 0xFFF2F4F5, MUTED = 0xFF9AA1AA, MINT = 0xFF5DE2B5, DANGER = 0xFFFF8A80;
    private static final int MAX_TABS = 8;
    private static final int P_BG = 0xFF150F22, P_FIELD = 0xFF2A2140, P_ACCENT = 0xFFB69CFF; // private tabs look purple
    private static final String PRIVATE_PROFILE = "private";
    private boolean buildPrivate;   // set while a private tab's web view is being created
    private TextView protectLabel;
    /** Search engines: name, then the address the search words are added to. */
    private static final String[][] ENGINES = {
            {"DuckDuckGo", "https://duckduckgo.com/?q="},
            {"Google", "https://www.google.com/search?q="},
            {"Brave Search", "https://search.brave.com/search?q="},
            {"Bing", "https://www.bing.com/search?q="},
            {"Startpage", "https://www.startpage.com/do/search?q="}};
    private static String search = ENGINES[0][1];

    /** Built-in shortcuts: letter, name, address. */
    private static final String[][] WATCH = {
            {"Y", "YouTube", "https://m.youtube.com"},
            {"V", "Vimeo", "https://vimeo.com/watch"},
            {"D", "Dailymotion", "https://www.dailymotion.com"},
            {"T", "Twitch", "https://m.twitch.tv"}};
    private static final String[][] BROWSE = {
            {"G", "Google", "https://www.google.com"},
            {"W", "Wikipedia", "https://www.wikipedia.org"},
            {"N", "News", "https://news.google.com"},
            {"R", "Reddit", "https://www.reddit.com"}};

    /** A tab with home == true shows the start screen instead of its page. */
    private static class Tab {
        WebView web; boolean home = true; volatile String host;
        Tab opener; // set when a page opened this tab itself, like a sign-in window
    }

    private final ArrayList<Tab> tabs = new ArrayList<>();
    private Tab current;
    private SiteFixes.UndoBar undoBar;
    private Blocker blocker;
    private Privacy privacy;
    private Reading reading;
    private final Links links = new Links(); // links from other apps, long-press menu, file uploads
    private Tools tools; // history, find in page, share, desktop site, text size
    private Favicons favicons; // real website icons
    private Video video;
    private TextView blockedLabel;
    private final java.util.concurrent.atomic.AtomicInteger blocked = new java.util.concurrent.atomic.AtomicInteger();
    private volatile java.util.Set<String> unblockedSites = new java.util.HashSet<>();
    private FrameLayout root, pages;
    private LinearLayout ui;
    private View homeView, fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenDone;
    private EditText address;
    private ProgressBar progress;
    private View back, forward, tabsButton;
    private ImageView homeIcon;
    private TextView tabCount;
    private View pillView, barView;
    private Suggest suggest;          // address suggestions and the short site name
    private PullRefresh pullRefresh;  // pull down at the top of a page to reload
    private LinearLayout savedRow;
    private TextView savedTitle;

    // Bottom sheet used for the tab list and the menu.
    private FrameLayout sheetLayer;
    private View scrim;
    private LinearLayout sheet;
    private Gestures.SheetScrollView sheetScroll;
    private boolean sheetOpen;
    /** Parent sheets, so Back returns to them; the open sheet rebuilds itself with currentSheet. */
    private final java.util.ArrayDeque<Runnable> sheetStack = new java.util.ArrayDeque<>();
    private Runnable currentSheet;
    private int sheetHeaderViews;
    private View fullscreenClose;
    private final Runnable hideFullscreenClose = () -> {
        if (fullscreenClose != null) fullscreenClose.animate().alpha(0f).setDuration(250).start();
    };
    private int bottomInset;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        WebView.setWebContentsDebuggingEnabled(false);
        blocker = new Blocker(this);
        favicons = new Favicons(this);
        blocker.start();
        reading = new Reading(this);
        unblockedSites = new java.util.HashSet<>(getPreferences(MODE_PRIVATE)
                .getStringSet("off", new java.util.HashSet<>()));
        String savedEngine = getPreferences(MODE_PRIVATE).getString("engine", null);
        for (String[] e : ENGINES) if (e[1].equals(savedEngine)) search = e[1];
        edgeToEdge();

        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        ui = column();
        root.addView(ui, match());
        pullRefresh = new PullRefresh(this, () -> current == null || current.home || fullscreen != null ? null : current.web);
        pages = pullRefresh.container();
        ui.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
        homeView = buildHome();
        pages.addView(homeView, match());
        undoBar = new SiteFixes.UndoBar(this);
        FrameLayout.LayoutParams undoParams = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        undoParams.bottomMargin = dp(12);
        pages.addView(undoBar.view, undoParams);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(MINT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        progress.setVisibility(View.INVISIBLE);
        ui.addView(progress, new LinearLayout.LayoutParams(-1, dp(2)));

        tools = new Tools(this);
        LinearLayout.LayoutParams findParams = new LinearLayout.LayoutParams(-1, dp(52));
        findParams.setMargins(dp(16), dp(8), dp(16), 0);
        ui.addView(tools.findBar(), findParams);
        pillView = buildSearchPill();
        ui.addView(suggest.view(), suggestParams());
        ui.addView(pillView, pillParams());
        barView = buildBar();
        ui.addView(barView, new LinearLayout.LayoutParams(-1, dp(56)));

        // Draw edge to edge, and keep content clear of the status bar, navigation bar and keyboard.
        ui.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                bottomInset = bars.bottom;
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            }
            bottomInset = insets.getStableInsetBottom();
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });

        buildSheetLayer();
        video = new Video(this, () -> current == null || current.home ? null : current.web);
        privacy = new Privacy(this, root);
        setContentView(root);
        applyCompact();
        newTab();
        if (privacy.wipeOn()) Privacy.wipe(this, allWebViews()); // also covers an app swiped away from recents
        else restoreTabs();
        openFromIntent(getIntent());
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

    /** Closes a tab the person chose to close, and offers to bring it back. */
    private void closeTab(Tab tab) {
        String url = tab.home ? null : tab.web.getUrl();
        boolean undoable = url != null && url.startsWith("https://") && !Reading.isPrivate(tab.web);
        closeTabQuietly(tab);
        if (undoable && undoBar != null) undoBar.show("Tab closed", () -> {
            int before = tabs.size();
            newTab();
            if (tabs.size() > before) open(url);
        });
    }

    private void closeTabQuietly(Tab tab) {
        if (!tabs.contains(tab)) return;
        tabs.remove(tab);
        pages.removeView(tab.web);
        boolean wasPrivate = Reading.isPrivate(tab.web);
        Reading.forgetPrivate(tab.web);
        tab.web.destroy();
        if (wasPrivate) dropPrivateProfile();
        for (Tab t : tabs) if (t.opener == tab) t.opener = null;
        if (tabs.isEmpty()) newTab();
        else {
            if (current == tab) current = tab.opener != null && tabs.contains(tab.opener) ? tab.opener : tabs.get(tabs.size() - 1);
            show();
        }
    }

    private boolean privateIsolated() {
        return androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE);
    }

    /** When the last private tab closes, throw away everything the private profile stored (cookies, logins, cache). */
    private void dropPrivateProfile() {
        if (!privateIsolated()) return;
        for (Tab t : tabs) if (t.web != null && Reading.isPrivate(t.web)) return;
        try { androidx.webkit.ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE); } catch (Exception ignored) { }
    }

    private void applyTheme(boolean priv) {
        root.setBackgroundColor(priv ? P_BG : BG);
        homeView.setBackgroundColor(priv ? P_BG : BG);
        progress.setProgressTintList(ColorStateList.valueOf(priv ? P_ACCENT : MINT));
        if (pillView != null) pillView.setBackground(round(priv ? P_FIELD : FIELD, 26));
        if (protectLabel != null) protectLabel.setText(priv ? "Private tab \u00B7 nothing is saved" : "Protection on");
        if (protectLabel != null) protectLabel.setTextColor(priv ? P_ACCENT : MINT);
        homeIcon.setImageTintList(ColorStateList.valueOf(current.home ? (priv ? P_ACCENT : MINT) : MUTED));
    }

    private void show() {
        if (tools != null && tools.findOpen()) tools.closeFind();
        hideKeyboard();
        for (Tab t : tabs) {
            boolean visible = t == current && !t.home;
            t.web.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) t.web.onResume(); else t.web.onPause();
        }
        homeView.setVisibility(current.home ? View.VISIBLE : View.GONE);
        blockedLabel.setText(NumberFormat.getIntegerInstance().format(blocked.get()));
        suggest.showUrl(current.home ? null : current.web.getUrl());
        address.clearFocus();
        tabCount.setText(String.valueOf(tabs.size()));
        tabsButton.setContentDescription("Tabs");
        progress.setVisibility(View.INVISIBLE);
        applyTheme(Reading.isPrivate(current.web));
        updateButtons();
    }

    private void updateButtons() {
        back.setEnabled(!current.home);
        back.setAlpha(current.home ? 0.45f : 1f);
        boolean canForward = current.home ? current.web.getUrl() != null : current.web.canGoForward();
        forward.setEnabled(canForward);
        forward.setAlpha(canForward ? 1f : 0.45f);
    }

    // ---------- reading features ----------

    private void newPrivateTab() {
        int before = tabs.size();
        buildPrivate = true;
        try { newTab(); } finally { buildPrivate = false; }
        if (tabs.size() == before) return; // tab limit reached
        Reading.markPrivate(current.web);
        show();
        toast(privateIsolated() ? "Private tab: nothing is saved and it is kept apart from your other tabs"
                                : "Private tab: history isn't saved. Cookies are shared with other tabs");
    }

    private void readerMode() {
        if (current.home) { toast("Open an article first"); return; }
        reading.toggleReader(current.web);
    }

    private void translatePage() {
        String url = current.home ? null : Reading.translateUrl(current.web.getUrl());
        if (url == null) { toast("Open a site first"); return; }
        open(url);
    }

    private void toggleDarkPages() {
        reading.toggleDark();
        for (Tab t : tabs) reading.applyDark(t.web);
        if (!current.home) current.web.reload();
    }

    private void showTabs() {
        fillTabsSheet();
        openSheet();
    }

    private void fillTabsSheet() {
        startSheet("Tabs", this::fillTabsSheet);
        for (Tab t : tabs) {
            String title = t.home ? "Home" : t.web.getTitle();
            if (TextUtils.isEmpty(title)) title = t.host != null ? t.host : "Loading";
            if (Reading.isPrivate(t.web)) title = "Private \u00B7 " + title;
            sheet.addView(tabRow(t, title), new LinearLayout.LayoutParams(-1, dp(56)));
        }
        sheet.addView(sheetRow(R.drawable.ic_plus, "New tab", MINT, this::newTab),
                new LinearLayout.LayoutParams(-1, dp(56)));
        sheet.addView(sheetRow(R.drawable.ic_private, "New private tab", TEXT, this::newPrivateTab),
                new LinearLayout.LayoutParams(-1, dp(56)));
    }

    private View tabRow(Tab tab, String title) {
        LinearLayout row = row();
        View dot = new View(this);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(tab == current ? MINT : Color.TRANSPARENT);
        dot.setBackground(d);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotParams.setMarginEnd(dp(14));
        row.addView(dot, dotParams);
        if (!tab.home) row.addView(favicons.rowIcon(tab.host, dp(28), dp(20), dp(14), !Reading.isPrivate(tab.web)));

        TextView name = label(title, 16, TEXT);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));

        ImageView close = icon(R.drawable.ic_close, MUTED);
        close.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        close.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        close.setPadding(dp(12), dp(12), dp(12), dp(12));
        close.setContentDescription("Close " + title);
        close.setOnClickListener(v -> {
            closeTab(tab);
            if (sheetOpen) fillTabsSheet();
        });
        row.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));

        row.setOnClickListener(v -> { closeSheet(); current = tab; show(); });
        Gestures.swipeToRemove(row, this::reducedMotion, () -> {
            closeTab(tab);
            if (sheetOpen) fillTabsSheet();
        });
        return row;
    }

    /** Page actions first; settings one level deeper so the menu fits on one screen. */
    private void showMenu() {
        String host = current.home ? null : current.host;
        boolean allowed = host != null && unblockedSites.contains(host);
        startSheet(null, this::showMenu);
        int h = dp(56);
        sheet.addView(sheetRow(R.drawable.ic_reload, "Reload", TEXT,
                () -> { if (!current.home) current.web.reload(); }), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_pip, "Mini player", TEXT, this::miniPlayer),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_reader, "Reader mode", TEXT, this::readerMode),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_translate, "Translate page", TEXT, this::translatePage),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_plus, "Add this site to home", TEXT, this::addCurrentSite),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_shield, allowed ? "Block ads on this site" : "Allow ads on this site",
                TEXT, () -> toggleBlocking(host)), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_external, "Open in another browser", TEXT, this::openOutside),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(navRow(R.drawable.ic_tools, "More tools", TEXT, this::showTools),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(navRow(R.drawable.ic_settings, "Settings", TEXT, this::showSettings),
                new LinearLayout.LayoutParams(-1, h));
        openSheet();
    }

    private void showSettings() {
        startSheet("Settings", this::showSettings);
        int h = dp(56);
        sheet.addView(navRow(R.drawable.ic_search, "Search engine: " + engineName(), TEXT,
                this::showEngines), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_moon, reading.darkLabel(), TEXT, this::toggleDarkPages),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(navRow(R.drawable.ic_speed, "Playback speed: " + Video.speedName(video.speed()), TEXT,
                this::showSpeeds), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_play, video.backgroundLabel(), TEXT, video::toggleBackground),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_lock, privacy.lockLabel(), TEXT, privacy::toggleLock),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_trash, privacy.wipeLabel(), TEXT, privacy::toggleWipe),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_download, "Update app", TEXT, this::updateApp),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(navRow(R.drawable.ic_trash, "Clear my data", DANGER, this::confirmClear),
                new LinearLayout.LayoutParams(-1, h));
        openSheet();
    }

    // ---------- more tools (history, find, share, copy, desktop site, text size) ----------

    private void showTools() {
        boolean page = !current.home && current.web.getUrl() != null;
        startSheet("More tools", this::showTools);
        int h = dp(56);
        sheet.addView(navRow(R.drawable.ic_history, "History", TEXT, this::showHistory),
                new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_find, "Find in page", TEXT, () -> {
            if (page) tools.openFind(current.web); else toast("Open a site first");
        }), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_share, "Share page", TEXT, () -> {
            if (page) tools.share(current.web.getUrl(), current.web.getTitle()); else toast("Open a site first");
        }), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_copy, "Copy link", TEXT, () -> {
            if (page) tools.copy(current.web.getUrl()); else toast("Open a site first");
        }), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(sheetRow(R.drawable.ic_desktop, "Desktop site: " + (tools.isDesktop(current.web) ? "On" : "Off"),
                TEXT, () -> tools.toggleDesktop(current.web)), new LinearLayout.LayoutParams(-1, h));
        sheet.addView(navRow(R.drawable.ic_text, "Text size: " + tools.textZoom() + "%", TEXT,
                this::showTextSizes), new LinearLayout.LayoutParams(-1, h));
        openSheet();
    }

    private void showTextSizes() {
        startSheet("Text size", this::showTextSizes);
        int now = tools.textZoom();
        for (int size : Tools.TEXT_SIZES) {
            boolean chosen = size == now;
            sheet.addView(sheetRow(R.drawable.ic_text, size + "%" + (chosen ? "  \u2713" : ""), chosen ? MINT : TEXT,
                    () -> tools.setTextZoom(size, allWebViews())), new LinearLayout.LayoutParams(-1, dp(56)));
        }
        openSheet();
    }

    private void showSpeeds() {
        startSheet("Playback speed", this::showSpeeds);
        for (float s : Video.SPEEDS) {
            boolean chosen = s == video.speed();
            sheet.addView(sheetRow(R.drawable.ic_speed, Video.speedName(s) + (chosen ? "  \u2713" : ""),
                    chosen ? MINT : TEXT, () -> video.setSpeed(s)), new LinearLayout.LayoutParams(-1, dp(56)));
        }
        openSheet();
    }

    private void showHistory() {
        startSheet("History", this::showHistory);
        java.util.List<String[]> items = tools.history();
        if (items.isEmpty()) {
            TextView none = label("Pages you visit show up here.", 15, MUTED);
            none.setPadding(dp(24), dp(8), dp(24), dp(16));
            sheet.addView(none);
            openSheet();
            return;
        }
        sheet.addView(sheetRow(R.drawable.ic_trash, "Clear history", DANGER, () -> {
            tools.clearHistory();
            toast("History cleared");
        }), new LinearLayout.LayoutParams(-1, dp(56)));
        // The sheet scrolls; 100 rows keeps it quick to open.
        for (int i = 0; i < items.size() && i < 100; i++) {
            String[] item = items.get(i);
            sheet.addView(historyRow(item[0], item[1]), new LinearLayout.LayoutParams(-1, dp(64)));
        }
        openSheet();
    }

    private View historyRow(String title, String url) {
        LinearLayout row = row();
        LinearLayout text = column();
        String host = Uri.parse(url).getHost();
        row.addView(favicons.rowIcon(host, dp(28), dp(20), dp(14), true));
        TextView name = label(TextUtils.isEmpty(title) ? (host != null ? host : url) : title, 16, TEXT);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(name);
        TextView link = label(url.replaceFirst("^https://(www\\.)?", ""), 13, MUTED);
        link.setSingleLine(true);
        link.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        text.addView(link);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription(name.getText() + ", " + url);
        row.setOnClickListener(v -> { closeSheet(); open(url); });
        return row;
    }

    private void confirmClear() {
        startSheet("Clear cookies, site data and all tabs?", this::confirmClear);
        sheet.addView(sheetRow(R.drawable.ic_trash, "Clear everything", DANGER, this::clearData),
                new LinearLayout.LayoutParams(-1, dp(56)));
        View cancel = sheetRow(R.drawable.ic_close, "Cancel", TEXT, () -> { });
        cancel.setOnClickListener(v -> sheetBack());
        sheet.addView(cancel, new LinearLayout.LayoutParams(-1, dp(56)));
        openSheet();
    }

    private void toggleBlocking(String host) {
        if (host == null) { toast("Open a site first"); return; }
        java.util.Set<String> next = new java.util.HashSet<>(unblockedSites);
        if (!next.remove(host)) next.add(host);
        unblockedSites = next;
        getPreferences(MODE_PRIVATE).edit().putStringSet("off", next).apply();
        current.web.reload();
    }

    private String engineName() {
        for (String[] e : ENGINES) if (e[1].equals(search)) return e[0];
        return ENGINES[0][0];
    }

    private void showEngines() {
        startSheet("Search engine", this::showEngines);
        for (String[] e : ENGINES) {
            boolean chosen = e[1].equals(search);
            sheet.addView(sheetRow(R.drawable.ic_search, e[0] + (chosen ? "  \u2713" : ""), chosen ? MINT : TEXT, () -> {
                search = e[1];
                getPreferences(MODE_PRIVATE).edit().putString("engine", e[1]).apply();
                toast(e[0] + " is now your search engine");
            }), new LinearLayout.LayoutParams(-1, dp(56)));
        }
        openSheet();
    }

    // ---------- your own shortcuts ----------

    /** Saved as lines of "name<TAB>address", newest last. */
    private ArrayList<String[]> savedSites() {
        ArrayList<String[]> out = new ArrayList<>();
        String raw = getPreferences(MODE_PRIVATE).getString("sites", "");
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t", 2);
            if (p.length == 2 && p[1].startsWith("https://")) out.add(p);
        }
        return out;
    }

    private void saveSites(ArrayList<String[]> sites) {
        StringBuilder b = new StringBuilder();
        for (String[] p : sites) b.append(p[0]).append('\t').append(p[1]).append('\n');
        getPreferences(MODE_PRIVATE).edit().putString("sites", b.toString()).apply();
        refreshSaved();
    }

    private void addCurrentSite() {
        String url = current.home ? null : current.web.getUrl();
        if (url == null || !url.startsWith("https://")) { toast("Open a site first"); return; }
        ArrayList<String[]> sites = savedSites();
        for (String[] p : sites) if (p[1].equals(url)) { toast("Already on your home screen"); return; }
        if (sites.size() >= 12) { toast("Home is full. Hold a shortcut to remove it"); return; }
        String name = current.web.getTitle();
        if (TextUtils.isEmpty(name)) name = current.host;
        if (name == null) name = "Site";
        name = name.replace('\t', ' ').replace('\n', ' ').trim();
        if (name.length() > 18) name = name.substring(0, 18).trim();
        sites.add(new String[]{name, url});
        saveSites(sites);
        toast("Added to home");
    }

    private void removeSite(String url) {
        ArrayList<String[]> sites = savedSites();
        for (int i = sites.size() - 1; i >= 0; i--) if (sites.get(i)[1].equals(url)) sites.remove(i);
        saveSites(sites);
        toast("Removed from home");
    }

    // ---------- mini player (picture-in-picture) ----------

    private boolean canMiniPlay() {
        return android.os.Build.VERSION.SDK_INT >= 26
                && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private void miniPlayer() {
        if (!canMiniPlay()) { toast("Your phone doesn't support the mini player"); return; }
        if (current.home) { toast("Play a video first"); return; }
        // Fit the page's video to the window, so the mini player shows the video and not the whole page.
        if (fullscreen == null) current.web.evaluateJavascript(FOCUS_VIDEO, null);
        enterPip();
    }

    // Makes the page's video fill the small window, so the phone doesn't have to draw the whole page at tiny size.
    private static final String FOCUS_VIDEO = "(function(){var v=document.querySelector('video');if(!v)return;"
            + "if(!document.getElementById('mb-pip-css')){var s=document.createElement('style');s.id='mb-pip-css';"
            + "s.textContent='video.mb-pip{position:fixed!important;top:0!important;left:0!important;width:100vw!important;"
            + "height:100vh!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important}"
            + "html,body{overflow:hidden!important}';document.head.appendChild(s);}v.classList.add('mb-pip');})()";
    private static final String UNFOCUS_VIDEO = "(function(){var v=document.querySelector('video.mb-pip');if(v)v.classList.remove('mb-pip');"
            + "var s=document.getElementById('mb-pip-css');if(s)s.remove();})()";

    private void enterPip() {
        try {
            android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(new android.util.Rational(16, 9));
            if (android.os.Build.VERSION.SDK_INT >= 31) b.setSeamlessResizeEnabled(false); // smoother when the window shrinks
            enterPictureInPictureMode(b.build());
        } catch (IllegalStateException | IllegalArgumentException e) {
            toast("The mini player couldn't start");
        }
    }

    /** Leaving the app while a video is full screen turns it into a floating mini player. */
    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (fullscreen != null && canMiniPlay()) enterPip();
    }

    @Override public void onPictureInPictureModeChanged(boolean inPip, android.content.res.Configuration config) {
        super.onPictureInPictureModeChanged(inPip, config);
        hideSheetNow();
        int bars = inPip ? View.GONE : View.VISIBLE;
        progress.setVisibility(inPip ? View.GONE : View.INVISIBLE);
        pillView.setVisibility(bars);
        barView.setVisibility(bars);
        if (current != null && !current.home) current.web.evaluateJavascript(inPip ? FOCUS_VIDEO : UNFOCUS_VIDEO, null);
        if (!inPip) applyCompact();
    }

    /** In a small or split-screen window the bars shrink, so the page keeps most of the space. */
    private void applyCompact() {
        if (pillView == null || barView == null) return;
        boolean small = getResources().getConfiguration().screenHeightDp < 520;
        LinearLayout.LayoutParams pp = (LinearLayout.LayoutParams) pillView.getLayoutParams();
        pp.height = dp(small ? 40 : 52);
        pp.setMargins(dp(small ? 8 : 16), dp(small ? 4 : 8), dp(small ? 8 : 16), 0);
        pillView.setLayoutParams(pp);
        LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) barView.getLayoutParams();
        bp.height = dp(small ? 44 : 56);
        barView.setLayoutParams(bp);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        applyCompact();
    }

    /** Closing the mini player with its X stops the video too. */
    @Override protected void onStart() {
        super.onStart();
        privacy.onStart();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (links.onResult(request, result, data)) return;
        privacy.onResult(request, result);
    }

    private ArrayList<WebView> allWebViews() {
        ArrayList<WebView> list = new ArrayList<>();
        for (Tab t : tabs) list.add(t.web);
        return list;
    }

    /** Reopens the tabs from last time (only when "Wipe when closed" is off). */
    private void restoreTabs() {
        ArrayList<String> urls = SiteFixes.savedTabs(this);
        if (urls.isEmpty()) return;
        int pick = SiteFixes.savedCurrent(this);
        for (int i = 0; i < urls.size(); i++) {
            if (i > 0) newTab();
            current.home = false;
            current.web.loadUrl(urls.get(i));
        }
        current = tabs.get(Math.max(0, Math.min(pick, tabs.size() - 1)));
        show();
    }

    private void saveTabs() {
        if (privacy.wipeOn()) { SiteFixes.clearSavedTabs(this); return; }
        ArrayList<String> urls = new ArrayList<>();
        int pick = 0;
        for (Tab t : tabs) {
            String u = t.home ? null : t.web.getUrl();
            if (u == null || !u.startsWith("https://") || Reading.isPrivate(t.web)) continue;
            if (t == current) pick = urls.size();
            urls.add(u);
        }
        SiteFixes.saveTabs(this, urls, pick);
    }

    @Override protected void onStop() {
        super.onStop();
        saveTabs();
        privacy.onStop();
        if (!isInPip() && fullscreen != null && !video.keepingAlive()) exitFullscreen();
        if (current != null && !isInPip() && !video.keepingAlive()) current.web.onPause();
    }

    private boolean isInPip() {
        return android.os.Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode();
    }

    // ---------- downloads ----------

    private void download(String url, String agent, String disposition, String mime) {
        if (!storageReady()) return;
        if (SiteFixes.saveDataUrl(this, url, disposition, mime)) return; // files built inside the page
        if (url == null || !url.startsWith("https://")) { toast("Only secure downloads are allowed"); return; }
        String name = android.webkit.URLUtil.guessFileName(url, disposition, mime);
        try {
            android.app.DownloadManager.Request r = new android.app.DownloadManager.Request(Uri.parse(url));
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) r.addRequestHeader("Cookie", cookies);
            if (agent != null) r.addRequestHeader("User-Agent", agent);
            if (mime != null) r.setMimeType(mime);
            r.setTitle(name);
            r.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name);
            ((android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
            toast("Downloading " + name);
        } catch (RuntimeException e) {
            toast("This download couldn't start");
        }
    }

    /** Android 8 and 9 need the storage permission to save to Downloads. */
    private boolean storageReady() {
        if (android.os.Build.VERSION.SDK_INT >= 29 || checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return true;
        requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        toast("Allow storage, then tap the download again");
        return false;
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
        tools.clearHistory();
        newTab();
        toast("Data cleared");
    }

    // ---------- links from other apps and the long-press menu ----------

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openFromIntent(intent);
    }

    /** Opens a link or search shared from another app; reuses an empty home tab. */
    private void openFromIntent(Intent intent) {
        String target = Links.fromIntent(intent);
        if (target == null) return;
        setIntent(new Intent(Intent.ACTION_MAIN)); // don't open it again after a restart
        if (fullscreen != null) exitFullscreen();
        if (sheetOpen) hideSheetNow();
        String url = toUrl(target);
        if (current.home && current.web.getUrl() == null) open(url);
        else openInNewTab(url, false);
    }

    private void openInNewTab(String url, boolean privateTab) {
        int before = tabs.size();
        buildPrivate = privateTab;
        try { newTab(); } finally { buildPrivate = false; }
        if (tabs.size() == before) return; // tab limit reached; newTab already said so
        if (privateTab) Reading.markPrivate(current.web);
        show();
        open(url);
    }

    /** Receives the link and image address of a linked image, which arrive asynchronously. */
    private final android.os.Handler linkHandler = new android.os.Handler(android.os.Looper.getMainLooper(), msg -> {
        showLinkSheet(msg.getData().getString("url"), msg.getData().getString("src"));
        return true;
    });

    private boolean onLongPress(WebView web) {
        WebView.HitTestResult hit = web.getHitTestResult();
        String extra = hit.getExtra();
        switch (hit.getType()) {
            case WebView.HitTestResult.SRC_ANCHOR_TYPE:
                if (!Links.isHttps(extra)) return false;
                showLinkSheet(extra, null);
                return true;
            case WebView.HitTestResult.IMAGE_TYPE:
                if (!Links.isHttps(extra)) return false;
                showLinkSheet(null, extra);
                return true;
            case WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE:
                Message m = linkHandler.obtainMessage();
                web.requestFocusNodeHref(m);
                return true;
            default:
                return false; // text: keep the normal selection
        }
    }

    private void showLinkSheet(String link, String image) {
        if (!Links.isHttps(link)) link = null;
        if (!Links.isHttps(image)) image = null;
        if (link == null && image == null) return;
        final String url = link, src = image;
        String host = Uri.parse(url != null ? url : src).getHost();
        startSheet(url != null ? host : "Image", () -> showLinkSheet(url, src));
        int h = dp(56);
        if (url != null) {
            sheet.addView(sheetRow(R.drawable.ic_plus, "Open in new tab", TEXT, () -> openInNewTab(url, false)),
                    new LinearLayout.LayoutParams(-1, h));
            sheet.addView(sheetRow(R.drawable.ic_private, "Open in private tab", TEXT, () -> openInNewTab(url, true)),
                    new LinearLayout.LayoutParams(-1, h));
            sheet.addView(sheetRow(R.drawable.ic_copy, "Copy link", TEXT, () -> copyText(url, "Link copied")),
                    new LinearLayout.LayoutParams(-1, h));
            sheet.addView(sheetRow(R.drawable.ic_share, "Share link", TEXT, () -> shareText(url)),
                    new LinearLayout.LayoutParams(-1, h));
        }
        if (src != null) {
            sheet.addView(sheetRow(R.drawable.ic_external, "Open image", TEXT, () -> open(src)),
                    new LinearLayout.LayoutParams(-1, h));
            sheet.addView(sheetRow(R.drawable.ic_download, "Download image", TEXT,
                    () -> download(src, current.web.getSettings().getUserAgentString(), null, null)),
                    new LinearLayout.LayoutParams(-1, h));
        }
        openSheet();
    }

    private void copyText(String text, String done) {
        android.content.ClipboardManager clip = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clip == null) return;
        clip.setPrimaryClip(android.content.ClipData.newPlainText("link", text));
        if (android.os.Build.VERSION.SDK_INT < 33) toast(done); // Android 13+ shows its own notice
    }

    private void shareText(String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        try { startActivity(Intent.createChooser(send, "Share link")); }
        catch (android.content.ActivityNotFoundException e) { toast("No app to share with"); }
    }

    // ---------- loading ----------

    /** Turns typed text into a secure address, or a search. */
    private static String toUrl(String typed) {
        if (typed.startsWith("https://")) return typed;
        if (typed.startsWith("http://")) return "https://" + typed.substring(7);
        if (!typed.contains(" ") && typed.contains(".")) return "https://" + typed;
        return search + Uri.encode(typed);
    }

    private void open(String url) {
        current.home = false;
        current.web.loadUrl(url);
        show();
        suggest.showUrl(url);
    }

    // Note: onReceivedSslError is deliberately not overridden, so bad certificates are always refused.
    @SuppressLint("SetJavaScriptEnabled")
    private WebView buildWebView(Tab tab) {
        WebView web = new WebView(this);
        if (buildPrivate && privateIsolated()) {
            try { androidx.webkit.WebViewCompat.setProfile(web, PRIVATE_PROFILE); } catch (Exception ignored) { }
        }
        web.setBackgroundColor(buildPrivate ? P_BG : BG);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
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
        s.setOffscreenPreRaster(true); // draws just outside the screen first, so scrolling stays smooth
        if (buildPrivate) { s.setCacheMode(WebSettings.LOAD_NO_CACHE); s.setSaveFormData(false); }
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setTextZoom(tools.textZoom());
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        // Without the in-app markers, sign-in pages and video sites treat this like a normal browser.
        s.setUserAgentString(SiteFixes.cleanAgent(s.getUserAgentString()));
        addYouTubeHelper(web);
        reading.applyDark(web);

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                if ("https".equals(scheme)) {
                    String url = request.getUrl().toString(), clean = Blocker.clean(url);
                    if (!request.isForMainFrame() || request.isRedirect() || clean.equals(url) || !"GET".equals(request.getMethod())) return false;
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
            @Override public void onPageFinished(WebView view, String url) { hideAds(tab); video.onPageFinished(view); }
            @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
                if (url == null || !url.startsWith("http")) return; // the built-in error page
                tab.host = Uri.parse(url).getHost();
                // Third-party cookies only where ads are allowed (comment boxes, players that need a sign-in).
                CookieManager.getInstance().setAcceptThirdPartyCookies(view, tab.host != null && unblockedSites.contains(tab.host));
                if (tab == current && !tab.home) suggest.showUrl(url);
            }
            @Override public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                if (!reload && !Reading.isPrivate(view)) tools.remember(url, view.getTitle());
                if (tab != current || tab.home) return;
                suggest.showUrl(url);
                updateButtons();
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request,
                                                  android.webkit.WebResourceError error) {
                if (!request.isForMainFrame() || !Links.isNetworkFailure(error.getErrorCode())) return;
                String failed = request.getUrl().toString();
                view.loadDataWithBaseURL(null, Links.errorPage(failed), "text/html", "utf-8", failed);
            }
            @Override public void onReceivedHttpAuthRequest(WebView view, android.webkit.HttpAuthHandler handler,
                                                            String host, String realm) {
                SiteFixes.askHttpAuth(MainActivity.this, handler, host, realm);
            }
            // A crashed page must not take the whole app down: close just that tab.
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (fullscreen != null && tab == current) exitFullscreen();
                if (tabs.contains(tab) && tab.web == view) {
                    closeTabQuietly(tab);
                    toast("A page stopped working and was closed");
                }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int percent) {
                if (tab != current || tab.home) return;
                progress.setProgress(percent);
                progress.setVisibility(percent < 100 ? View.VISIBLE : View.INVISIBLE);
            }
            // Pop-ups the page opens by itself are refused. A tapped link that asks for a new window
            // opens in this tab; a window opened by a tap on a button (Sign in with Google, PayPal)
            // opens as a new tab and closes itself when the site is done with it.
            @Override public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
                WebView.HitTestResult hit = view.getHitTestResult();
                if (gesture && hit.getType() == WebView.HitTestResult.SRC_ANCHOR_TYPE && hit.getExtra() != null) {
                    view.loadUrl(toUrl(hit.getExtra()));
                    return false;
                }
                if (!gesture) { toast("Pop-up blocked"); return false; }
                int before = tabs.size();
                buildPrivate = Reading.isPrivate(view);
                try { newTab(); } finally { buildPrivate = false; }
                if (tabs.size() == before) return false; // tab limit reached
                Tab child = current;
                child.opener = tab;
                child.home = false;
                if (Reading.isPrivate(view)) Reading.markPrivate(child.web);
                ((WebView.WebViewTransport) result.obj).setWebView(child.web);
                result.sendToTarget();
                show();
                return true;
            }
            @Override public void onCloseWindow(WebView window) {
                for (Tab t : new ArrayList<>(tabs)) if (t.web == window) { closeTabQuietly(t); break; }
            }
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
            @Override public boolean onShowFileChooser(WebView view, android.webkit.ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                links.chooseFiles(MainActivity.this, callback, params);
                return true;
            }
            @Override public void onReceivedTitle(WebView view, String title) { tools.retitle(view.getUrl(), title); }
            @Override public void onReceivedIcon(WebView view, Bitmap icon) {
                if (!Reading.isPrivate(view) && view.getUrl() != null) favicons.remember(Uri.parse(view.getUrl()).getHost(), icon);
            }
            @Override public void onShowCustomView(View view, CustomViewCallback done) { enterFullscreen(view, done); }
            @Override public void onHideCustomView() { exitFullscreen(); }
        });

        web.setDownloadListener((url, agent, disposition, mime, length) -> {
            if (url != null && url.startsWith("blob:")) {
                if (storageReady()) SiteFixes.saveBlob(this, web, url, disposition, mime);
            } else {
                download(url, agent, disposition, mime);
            }
        });
        web.setOnLongClickListener(v -> onLongPress((WebView) v));
        return web;
    }

    private String youtubeScript;

    private String youtubeScript() {
        if (youtubeScript != null) return youtubeScript;
        try (java.io.InputStream in = getResources().openRawResource(R.raw.youtube)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            youtubeScript = out.toString("UTF-8");
        } catch (java.io.IOException e) {
            youtubeScript = Blocker.YOUTUBE_SCRIPT;
        }
        return youtubeScript;
    }

    /** Where the phone's web engine allows it, the YouTube helper runs before YouTube's own scripts. */
    private void addYouTubeHelper(WebView web) {
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                java.util.Set<String> where = new java.util.HashSet<>();
                where.add("https://youtube.com");
                where.add("https://*.youtube.com");
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, youtubeScript(), where);
            }
        } catch (RuntimeException ignored) { }
    }

    private void hideAds(Tab tab) {
        String host = tab.host;
        if (host == null || unblockedSites.contains(host)) return;
        tab.web.evaluateJavascript(blocker.hideScript(host), null);
        if (host.equals("youtube.com") || host.endsWith(".youtube.com")) {
            tab.web.evaluateJavascript(youtubeScript(), null);
            tab.web.evaluateJavascript(Blocker.YOUTUBE_SCRIPT, null);
        }
    }

    // ---------- full-screen video ----------

    private void enterFullscreen(View view, WebChromeClient.CustomViewCallback done) {
        if (fullscreen != null) { done.onCustomViewHidden(); return; }
        hideSheetNow();
        fullscreen = view;
        fullscreenDone = done;
        view.setBackgroundColor(Color.BLACK);
        view.setKeepScreenOn(true);
        root.addView(view, match());
        addFullscreenClose();
        ui.setVisibility(View.GONE);
        systemBars(false);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void exitFullscreen() {
        if (fullscreen == null) return;
        root.removeCallbacks(hideFullscreenClose);
        if (fullscreenClose != null) { root.removeView(fullscreenClose); fullscreenClose = null; }
        root.removeView(fullscreen);
        fullscreen = null;
        ui.setVisibility(View.VISIBLE);
        systemBars(true);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        fullscreenDone.onCustomViewHidden();
    }

    /** A close button over full-screen video; it fades after 3 seconds and comes back on a tap. */
    private void addFullscreenClose() {
        ImageView close = icon(R.drawable.ic_close, TEXT);
        close.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        close.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        close.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x80000000);
        close.setBackground(circle);
        close.setContentDescription("Exit full screen");
        close.setOnClickListener(v -> exitFullscreen());
        pressable(close, 0.9f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.START);
        lp.setMargins(dp(16), dp(16), 0, 0);
        root.addView(close, lp);
        fullscreenClose = close;
        showFullscreenClose();
    }

    private void showFullscreenClose() {
        if (fullscreenClose == null) return;
        root.removeCallbacks(hideFullscreenClose);
        fullscreenClose.animate().cancel();
        fullscreenClose.animate().alpha(1f).setDuration(150).start();
        root.postDelayed(hideFullscreenClose, 3000);
    }

    /** Any touch on full-screen video brings the close button back; the video still gets the touch. */
    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        if (fullscreen != null && ev.getActionMasked() == MotionEvent.ACTION_DOWN) showFullscreenClose();
        return super.dispatchTouchEvent(ev);
    }

    @SuppressWarnings("deprecation")
    private static final int LAYOUT_FLAGS = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;

    /** Lays the app out behind the status and navigation bars; the insets listener pads it back. */
    @SuppressWarnings("deprecation")
    private void edgeToEdge() {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(LAYOUT_FLAGS);
    }

    @SuppressWarnings("deprecation")
    private void systemBars(boolean visible) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (visible) c.show(WindowInsets.Type.systemBars()); else c.hide(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(visible ? LAYOUT_FLAGS
                    : LAYOUT_FLAGS | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    // ---------- navigation and lifecycle ----------

    private void goBack() {
        if (current.home) return;
        Tab tab = current;
        // Back from reader mode shows the normal page instead of leaving it.
        tab.web.evaluateJavascript("!!document.getElementById('mb-reader')", inReader -> {
            if (tab != current || tab.home) return;
            if ("true".equals(inReader)) tab.web.reload();
            else if (tab.web.canGoBack()) tab.web.goBack();
            else { tab.home = true; show(); }
        });
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (suggest.onBack()) return;
        if (sheetOpen) sheetBack();
        else if (tools.findOpen()) tools.closeFind();
        else if (fullscreen != null) exitFullscreen();
        else if (!current.home) goBack();
        else if (tabs.size() > 1) closeTab(current);
        else super.onBackPressed();
    }

    @Override protected void onPause() {
        super.onPause();
        // In the mini player the activity is paused but the video must keep playing.
        // A playing video keeps going in the background (the mini player handles its own case).
        boolean keepPlaying = !isInPip() && video.onHidden();
        if (current != null && !isInPip() && !keepPlaying) current.web.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (current != null && !current.home) current.web.onResume();
        video.onVisible();
        refreshSaved();
    }

    @Override protected void onDestroy() {
        if (isFinishing() && privacy != null && privacy.wipeOn()) Privacy.wipe(this, allWebViews());
        if (video != null) video.release();
        links.cancelFiles();
        for (Tab t : tabs) t.web.destroy();
        super.onDestroy();
    }

    // ---------- home screen ----------

    private View buildHome() {
        LinearLayout home = column();
        home.setBackgroundColor(BG);
        home.setClickable(true);
        home.setPadding(dp(24), dp(40), dp(24), 0);

        LinearLayout status = new LinearLayout(this);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.addView(icon(R.drawable.ic_shield, MINT), new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView on = label("Protection on", 14, MINT);
        protectLabel = on;
        on.setPadding(dp(8), 0, 0, 0);
        status.addView(on);
        home.addView(status);

        // The one big thing on the screen: how much was blocked.
        blockedLabel = label("0", 64, TEXT);
        blockedLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        blockedLabel.setLetterSpacing(-0.04f);
        blockedLabel.setIncludeFontPadding(false);
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(-2, -2);
        countParams.topMargin = dp(18);
        home.addView(blockedLabel, countParams);
        TextView caption = label("ads and trackers blocked", 15, MUTED);
        caption.setPadding(0, dp(4), 0, 0);
        home.addView(caption);

        home.addView(sectionTitle("Watch"), sectionParams(40));
        home.addView(shortcutRow(WATCH, false));
        home.addView(sectionTitle("Browse"), sectionParams(32));
        home.addView(shortcutRow(BROWSE, false));
        savedTitle = sectionTitle("Your sites");
        home.addView(savedTitle, sectionParams(32));
        savedRow = column();
        home.addView(savedRow);
        TextView hint = label("Hold one of your sites to remove it.", 13, MUTED);
        hint.setPadding(0, dp(28), 0, dp(32));
        home.addView(hint);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(home, new FrameLayout.LayoutParams(-1, -2));
        return scroll;
    }

    private TextView sectionTitle(String text) {
        TextView t = label(text, 13, MUTED);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLetterSpacing(0.02f);
        return t;
    }

    private LinearLayout.LayoutParams sectionParams(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = dp(top);
        p.bottomMargin = dp(12);
        return p;
    }

    /** Rows of four tiles. Your own sites can be removed by holding them. */
    private View shortcutRow(String[][] sites, boolean removable) {
        LinearLayout rows = column();
        LinearLayout row = null;
        for (int i = 0; i < sites.length; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) rp.topMargin = dp(16);
                rows.addView(row, rp);
            }
            String[] site = sites[i];
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView tile = label(site[0], 22, site[2].isEmpty() ? MINT : TEXT);
            tile.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(round(CARD, 18));
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (!site[2].isEmpty()) favicons.into(tile, Uri.parse(site[2]).getHost(), dp(32), true);
            cell.addView(tile, new LinearLayout.LayoutParams(dp(60), dp(60)));
            TextView name = label(site[1], 12, MUTED);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER);
            name.setPadding(dp(2), dp(8), dp(2), 0);
            cell.addView(name, new LinearLayout.LayoutParams(-1, -2));
            cell.setContentDescription(site[1]);
            if (site[2].isEmpty()) cell.setOnClickListener(v -> onAddTile());
            else cell.setOnClickListener(v -> open(site[2]));
            if (removable && !site[2].isEmpty()) cell.setOnLongClickListener(v -> { removeSite(site[2]); return true; });
            pressable(cell, 0.96f);
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        // Keep tiles the same width when the last row isn't full.
        if (row != null) for (int k = sites.length % 4; k > 0 && k < 4; k++)
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        return rows;
    }

    private void onAddTile() {
        toast("Open a site, then choose \"Add this site to home\" in the menu");
        address.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(address, 0);
    }

    private void refreshSaved() {
        if (savedRow == null) return;
        ArrayList<String[]> saved = savedSites();
        savedRow.removeAllViews();
        String[][] tiles = new String[saved.size() + 1][];
        tiles[saved.size()] = new String[]{"+", "Add", ""};
        for (int i = 0; i < saved.size(); i++) {
            String n = saved.get(i)[0];
            String letter = n.isEmpty() ? "?" : n.substring(0, n.offsetByCodePoints(0, 1)).toUpperCase();
            tiles[i] = new String[]{letter, n, saved.get(i)[1]};
        }
        savedRow.addView(shortcutRow(tiles, true));
    }

    // ---------- bottom controls ----------

    private View buildSearchPill() {
        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(round(FIELD, 26));
        pill.setPadding(dp(16), 0, dp(8), 0);
        ImageView pillIcon = icon(R.drawable.ic_search, MINT);
        pill.addView(pillIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));

        address = new EditText(this);
        address.setHint("Search or type a site");
        address.setHintTextColor(MUTED);
        address.setTextColor(TEXT);
        address.setTextSize(16);
        address.setSingleLine(true);
        address.setSelectAllOnFocus(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setBackground(null);
        address.setPadding(dp(12), 0, dp(8), 0);
        address.setOnEditorActionListener((v, action, event) -> {
            String typed = v.getText().toString().trim();
            suggest.hide();
            if (!typed.isEmpty()) open(toUrl(typed));
            return true;
        });
        suggest = new Suggest(this, address, pillIcon, suggestHost());
        pill.addView(address, new LinearLayout.LayoutParams(0, -1, 1));
        pill.setOnClickListener(v -> {
            address.requestFocus();
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(address, 0);
        });
        return pill;
    }

    private LinearLayout.LayoutParams suggestParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(16), dp(8), dp(16), 0);
        return p;
    }

    /** What the address suggestions draw on: your sites, the shortcuts and history. */
    private Suggest.Host suggestHost() {
        return new Suggest.Host() {
            @Override public void go(String text) { open(toUrl(text)); }
            @Override public String searchPrefix() { return search; }
            @Override public java.util.List<String[]> places() {
                ArrayList<String[]> out = new ArrayList<>(savedSites());
                for (String[] s : WATCH) out.add(new String[]{s[1], s[2]});
                for (String[] s : BROWSE) out.add(new String[]{s[1], s[2]});
                out.addAll(tools.history()); // private tabs are never saved to history
                return out;
            }
        };
    }

    private LinearLayout.LayoutParams pillParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(52));
        p.setMargins(dp(16), dp(8), dp(16), 0);
        return p;
    }

    private View buildBar() {
        LinearLayout bar = new Gestures.SwipeBar(this, this::switchTab);
        back = barButton(bar, R.drawable.ic_back, "Back", v -> goBack());
        forward = barButton(bar, R.drawable.ic_forward, "Forward", v -> {
            if (current.home && current.web.getUrl() != null) { current.home = false; show(); }
            else if (current.web.canGoForward()) current.web.goForward();
        });
        FrameLayout home = barButton(bar, R.drawable.ic_home, "Home", v -> { current.home = true; show(); });
        homeIcon = (ImageView) home.getChildAt(0);
        FrameLayout tabsCell = barButton(bar, R.drawable.ic_tabs, "Tabs", v -> showTabs());
        tabCount = label("1", 12, TEXT);
        tabCount.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tabCount.setGravity(Gravity.CENTER);
        tabCount.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tabsCell.addView(tabCount, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        tabsButton = tabsCell;
        barButton(bar, R.drawable.ic_menu, "Menu", v -> showMenu());
        return bar;
    }

    /** Swipe the bottom bar: left for the next tab, right for the previous one. */
    private void switchTab(int direction) {
        if (sheetOpen || fullscreen != null) return;
        int i = tabs.indexOf(current) + direction;
        if (i < 0 || i >= tabs.size()) return;
        current = tabs.get(i);
        show();
        if (reducedMotion()) return;
        pages.setTranslationX(direction * dp(48));
        pages.setAlpha(0.6f);
        pages.animate().translationX(0).alpha(1f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator(2f)).withLayer().start();
    }

    /** A 48dp-plus touch target holding a 24dp icon. */
    private FrameLayout barButton(LinearLayout bar, int drawable, String name, View.OnClickListener tap) {
        FrameLayout cell = new FrameLayout(this);
        cell.addView(icon(drawable, MUTED), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        cell.setContentDescription(name);
        cell.setOnClickListener(tap);
        pressable(cell, 0.92f);
        bar.addView(cell, new LinearLayout.LayoutParams(0, -1, 1));
        return cell;
    }

    // ---------- bottom sheet ----------

    private void buildSheetLayer() {
        sheetLayer = new FrameLayout(this);
        sheetLayer.setVisibility(View.GONE);
        scrim = new View(this);
        scrim.setBackgroundColor(0x99000000);
        scrim.setOnClickListener(v -> closeSheet());
        scrim.setContentDescription("Close");
        sheetLayer.addView(scrim, match());

        sheet = column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        float r = dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setClickable(true);
        // The sheet scrolls when it holds more rows than fit on the screen.
        sheetScroll = new Gestures.SheetScrollView(this, scrim, this::sheetHeaderBottom, this::reducedMotion,
                new Gestures.SheetListener() {
                    @Override public boolean isOpen() { return sheetOpen; }
                    @Override public void onDragDismiss() {
                        sheetOpen = false;
                        sheetStack.clear();
                    }
                    @Override public void onDragDismissEnd() {
                        if (!sheetOpen) sheetLayer.setVisibility(View.GONE);
                    }
                });
        sheetScroll.setBackground(bg);
        sheetScroll.setClipToOutline(true);
        sheetScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sheetScroll.setVerticalScrollBarEnabled(false);
        sheetScroll.addView(sheet, new FrameLayout.LayoutParams(-1, -2));
        sheetLayer.addView(sheetScroll, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(sheetLayer, match());
    }

    /**
     * Clears the sheet and adds its grabber and optional title. A sheet opened from another
     * one gets a back arrow that returns to its parent.
     */
    private void startSheet(String title, Runnable self) {
        if (!sheetOpen) sheetStack.clear();
        currentSheet = self;
        sheet.removeAllViews();
        View grabber = new View(this);
        grabber.setBackground(round(0xFF646A73, 3));
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(dp(36), dp(5));
        g.gravity = Gravity.CENTER_HORIZONTAL;
        boolean back = !sheetStack.isEmpty();
        g.setMargins(0, dp(10), 0, dp(title == null && !back ? 10 : 2));
        sheet.addView(grabber, g);
        sheetHeaderViews = 1;
        if (title != null || back) {
            LinearLayout header = new LinearLayout(this);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setMinimumHeight(dp(48));
            header.setPadding(back ? dp(8) : dp(24), 0, dp(24), 0);
            if (back) {
                ImageView arrow = icon(R.drawable.ic_back, MUTED);
                arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                arrow.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                arrow.setPadding(dp(12), dp(12), dp(12), dp(12));
                arrow.setContentDescription("Back");
                arrow.setOnClickListener(v -> sheetBack());
                pressable(arrow, 0.9f);
                header.addView(arrow, new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
            if (title != null) {
                TextView t = label(title, 17, TEXT);
                t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                t.setPadding(back ? dp(4) : 0, dp(8), 0, dp(8));
                header.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            }
            sheet.addView(header, new LinearLayout.LayoutParams(-1, -2));
            sheetHeaderViews = 2;
        }
        sheet.setPadding(0, 0, 0, bottomInset + dp(12));
    }

    /** Bottom of the grabber and title: dragging there always moves the sheet. */
    private int sheetHeaderBottom() {
        int n = Math.min(sheetHeaderViews, sheet.getChildCount());
        return n == 0 ? 0 : sheet.getChildAt(n - 1).getBottom() + dp(8);
    }

    /** Opens another sheet in place of this one; Back returns here. */
    private void openNested(Runnable builder) {
        if (sheetOpen && currentSheet != null) sheetStack.push(currentSheet);
        builder.run();
    }

    /** Back inside sheets: to the parent sheet, or closed at the top level. */
    private void sheetBack() {
        if (sheetStack.isEmpty()) { closeSheet(); return; }
        sheetStack.pop().run();
    }

    /** A row that opens a sheet one level deeper. */
    private View navRow(int drawable, String text, int color, Runnable builder) {
        View row = sheetRow(drawable, text, color, () -> { });
        row.setOnClickListener(v -> openNested(builder));
        return row;
    }

    private View sheetRow(int drawable, String text, int color, Runnable action) {
        LinearLayout row = row();
        row.addView(icon(drawable, color), new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView name = label(text, 16, color);
        name.setPadding(dp(16), 0, 0, 0);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        row.setOnClickListener(v -> { closeSheet(); action.run(); });
        return row;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), 0, dp(16), 0);
        // Highlight on touch-down, no ripple flash.
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(PRESSED));
        states.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
        row.setBackground(states);
        return row;
    }

    private void openSheet() {
        if (sheetOpen) {
            // Moving between sheets: swap the content where it is, no slide out and back in.
            if (sheetScroll.isDragging()) return;
            fitSheet();
            if (!reducedMotion()) {
                sheet.setAlpha(0f);
                sheet.animate().alpha(1f).setDuration(150).start();
            }
            return;
        }
        sheetOpen = true;
        hideKeyboard();
        sheetScroll.stopSpring();
        sheetScroll.animate().cancel();
        scrim.animate().cancel();
        sheet.animate().cancel();
        sheet.setAlpha(1f);
        sheetLayer.setVisibility(View.VISIBLE);
        fitSheet();
        if (reducedMotion()) {
            sheetScroll.setTranslationY(0);
            scrim.setAlpha(1f);
            return;
        }
        // Start off screen so the first frame never shows the sheet in place.
        sheetScroll.setTranslationY(root.getHeight());
        scrim.setAlpha(0f);
        sheetScroll.post(() -> {
            if (!sheetOpen) return;
            sheetScroll.setTranslationY(sheetScroll.getHeight());
            sheetScroll.animate().translationY(0).setDuration(280)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
            scrim.animate().alpha(1f).setDuration(220).start();
        });
    }

    /** Never taller than 85% of the screen; the rest scrolls. */
    private void fitSheet() {
        sheetScroll.scrollTo(0, 0);
        sheet.measure(View.MeasureSpec.makeMeasureSpec(root.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int cap = Math.round(root.getHeight() * 0.85f);
        sheetScroll.getLayoutParams().height = sheet.getMeasuredHeight() > cap ? cap : ViewGroup.LayoutParams.WRAP_CONTENT;
        sheetScroll.requestLayout();
    }

    /** Leaves the way it came in: back down to the bottom edge. */
    private void closeSheet() {
        if (!sheetOpen) return;
        sheetOpen = false;
        sheetStack.clear();
        sheetScroll.stopSpring();
        if (reducedMotion()) { hideSheetNow(); return; }
        sheetScroll.animate().translationY(sheetScroll.getHeight()).setDuration(200)
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(() -> { if (!sheetOpen) sheetLayer.setVisibility(View.GONE); }).start();
        scrim.animate().alpha(0f).setDuration(200).start();
    }

    private void hideSheetNow() {
        sheetOpen = false;
        sheetStack.clear();
        sheetScroll.stopSpring();
        sheetScroll.animate().cancel();
        scrim.animate().cancel();
        sheetLayer.setVisibility(View.GONE);
    }

    // ---------- small helpers ----------

    /** Shrinks a control the instant a finger lands, and eases it back on release. */
    @SuppressLint("ClickableViewAccessibility")
    private void pressable(View v, float scale) {
        DecelerateInterpolator ease = new DecelerateInterpolator();
        v.setOnTouchListener((view, e) -> {
            if (reducedMotion()) return false;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN)
                view.animate().scaleX(scale).scaleY(scale).setDuration(120).setInterpolator(ease).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)
                view.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(ease).start();
            return false;
        });
    }

    private boolean reducedMotion() {
        return Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
    }

    private ImageView icon(int drawable, int color) {
        ImageView i = new ImageView(this);
        i.setImageResource(drawable);
        i.setImageTintList(ColorStateList.valueOf(color));
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return i;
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
