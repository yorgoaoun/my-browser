package com.yorgo.browser;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Browsing tools: history, find in page, share, copy link, desktop site and text size. */
final class Tools {
    private static final int FIELD = 0xFF20242A, TEXT = 0xFFF2F4F5, MUTED = 0xFF9AA1AA, MINT = 0xFF5DE2B5;
    private static final String PREFS = "tools";
    private static final int MAX_HISTORY = 300;
    static final int[] TEXT_SIZES = {75, 100, 125, 150};
    private static final String DESKTOP_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final Activity activity;
    private final SharedPreferences prefs;
    /** Tabs showing the desktop version of sites. Weak, so closed tabs are forgotten. */
    private final Set<WebView> desktop = Collections.newSetFromMap(new WeakHashMap<>());
    private ArrayList<String[]> history;

    private LinearLayout findBar;
    private EditText findField;
    private TextView findCount;
    private WebView findTarget;

    Tools(Activity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------- history ----------

    /** Newest first; each item is {title, address}. */
    List<String[]> history() {
        if (history != null) return history;
        history = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("history", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                history.add(new String[]{o.optString("t"), o.optString("u")});
            }
        } catch (JSONException ignored) { }
        return history;
    }

    /** Records a visit. Only secure pages are kept, and the same address is never listed twice. */
    void remember(String url, String title) {
        if (url == null || !url.startsWith("https://")) return;
        List<String[]> h = history();
        for (int i = 0; i < h.size(); i++) {
            if (h.get(i)[1].equals(url)) {
                if (i == 0) { if (title != null && !title.isEmpty()) setTitle(0, title); return; }
                h.remove(i);
                break;
            }
        }
        h.add(0, new String[]{title == null ? "" : title, url});
        while (h.size() > MAX_HISTORY) h.remove(h.size() - 1);
        save();
    }

    /** Pages often get their title after the visit is recorded. */
    void retitle(String url, String title) {
        if (url == null || title == null || title.isEmpty()) return;
        List<String[]> h = history();
        if (!h.isEmpty() && h.get(0)[1].equals(url) && !title.equals(h.get(0)[0])) setTitle(0, title);
    }

    private void setTitle(int index, String title) {
        history().get(index)[0] = title;
        save();
    }

    private void save() {
        JSONArray a = new JSONArray();
        try {
            for (String[] e : history()) a.put(new JSONObject().put("t", e[0]).put("u", e[1]));
        } catch (JSONException ignored) { }
        prefs.edit().putString("history", a.toString()).apply();
    }

    void clearHistory() {
        history = new ArrayList<>();
        clearHistory(activity);
    }

    /** Also called by the wipe, which has no Tools object. */
    static void clearHistory(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("history").apply();
    }

    // ---------- find in page ----------

    /** The bar that sits just above the search pill. Hidden until find is opened. */
    View findBar() {
        if (findBar != null) return findBar;
        findBar = new LinearLayout(activity);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(FIELD);
        bg.setCornerRadius(dp(26));
        findBar.setBackground(bg);
        findBar.setPadding(dp(16), 0, dp(4), 0);
        findBar.setVisibility(View.GONE);

        findField = new EditText(activity);
        findField.setHint("Find in page");
        findField.setHintTextColor(MUTED);
        findField.setTextColor(TEXT);
        findField.setTextSize(16);
        findField.setSingleLine(true);
        findField.setBackground(null);
        findField.setPadding(0, 0, dp(8), 0);
        findField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        findField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        findField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (findTarget == null) return;
                if (s.length() == 0) { findTarget.clearMatches(); findCount.setText(""); }
                else findTarget.findAllAsync(s.toString());
            }
        });
        findField.setOnEditorActionListener((v, action, event) -> { step(true); return true; });
        findBar.addView(findField, new LinearLayout.LayoutParams(0, -1, 1));

        findCount = new TextView(activity);
        findCount.setTextColor(MUTED);
        findCount.setTextSize(13);
        findCount.setPadding(dp(4), 0, dp(4), 0);
        findBar.addView(findCount, new LinearLayout.LayoutParams(-2, -2));

        findBar.addView(findButton(R.drawable.ic_up, "Previous match", v -> step(false)));
        findBar.addView(findButton(R.drawable.ic_down, "Next match", v -> step(true)));
        findBar.addView(findButton(R.drawable.ic_close, "Close find", v -> closeFind()));
        return findBar;
    }

    private View findButton(int drawable, String name, View.OnClickListener tap) {
        ImageView b = new ImageView(activity);
        b.setImageResource(drawable);
        b.setImageTintList(ColorStateList.valueOf(MUTED));
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setContentDescription(name);
        b.setOnClickListener(tap);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        return b;
    }

    private void step(boolean forward) {
        if (findTarget != null && findField.length() > 0) findTarget.findNext(forward);
    }

    void openFind(WebView web) {
        findBar();
        if (findTarget != null && findTarget != web) closeFind();
        findTarget = web;
        web.setFindListener((active, count, done) -> {
            if (!done || findTarget != web) return;
            findCount.setText(count == 0 ? "No matches" : (active + 1) + " of " + count);
            findCount.setTextColor(count == 0 ? MUTED : MINT);
        });
        findBar.setVisibility(View.VISIBLE);
        findField.requestFocus();
        findField.selectAll();
        ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE))
                .showSoftInput(findField, 0);
        if (findField.length() > 0) web.findAllAsync(findField.getText().toString());
    }

    boolean findOpen() { return findBar != null && findBar.getVisibility() == View.VISIBLE; }

    void closeFind() {
        if (findBar == null) return;
        if (findTarget != null) {
            findTarget.clearMatches();
            findTarget.setFindListener(null);
            findTarget = null;
        }
        findCount.setText("");
        findBar.setVisibility(View.GONE);
        ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(findField.getWindowToken(), 0);
    }

    // ---------- share and copy ----------

    void share(String url, String title) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, url);
        if (title != null && !title.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title);
        try { activity.startActivity(Intent.createChooser(send, "Share page")); }
        catch (ActivityNotFoundException e) { toast("No app to share with"); }
    }

    void copy(String url) {
        ClipboardManager clip = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clip == null) return;
        clip.setPrimaryClip(ClipData.newPlainText("Link", url));
        // Android 13 and newer show their own confirmation.
        if (android.os.Build.VERSION.SDK_INT < 33) toast("Link copied");
    }

    // ---------- desktop site ----------

    boolean isDesktop(WebView web) { return desktop.contains(web); }

    void toggleDesktop(WebView web) {
        WebSettings s = web.getSettings();
        if (desktop.remove(web)) {
            // back to the phone's own browser identity, without the in-app markers
            s.setUserAgentString(SiteFixes.cleanAgent(WebSettings.getDefaultUserAgent(activity)));
        } else {
            desktop.add(web);
            s.setUserAgentString(DESKTOP_AGENT);
        }
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        if (web.getUrl() != null) web.reload();
    }

    // ---------- text size ----------

    int textZoom() {
        int z = prefs.getInt("textZoom", 100);
        for (int size : TEXT_SIZES) if (size == z) return z;
        return 100;
    }

    void setTextZoom(int percent, List<WebView> webViews) {
        prefs.edit().putInt("textZoom", percent).apply();
        for (WebView w : webViews) w.getSettings().setTextZoom(percent);
    }

    // ---------- helpers ----------

    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
    private int dp(int v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }
}
