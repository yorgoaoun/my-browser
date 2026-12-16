package com.yorgo.browser;

import android.content.Context;
import android.net.Uri;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Blocks ads and trackers using public filter lists. Only the common, safe rule
 * shapes are read: whole domains, domain plus path, exceptions and element hiding.
 */
final class Blocker {
    static final String[][] LISTS = {
            {"easylist.txt", "https://easylist.to/easylist/easylist.txt"},
            {"easyprivacy.txt", "https://easylist.to/easylist/easyprivacy.txt"},
            {"cookies.txt", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt"}};
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final long MAX_LIST_BYTES = 20L * 1024 * 1024;

    private static final class Rules {
        final HashSet<String> hosts = new HashSet<>(), thirdPartyHosts = new HashSet<>(), allowed = new HashSet<>();
        final HashMap<String, ArrayList<String>> paths = new HashMap<>(), hideOn = new HashMap<>();
        final StringBuilder hideEverywhere = new StringBuilder();
    }

    private volatile Rules rules = new Rules();
    private final Context context;

    Blocker(Context context) { this.context = context.getApplicationContext(); }

    /** Loads the lists, then refreshes any that are more than a day old. */
    void start() {
        new Thread(() -> {
            load();
            boolean changed = false;
            for (String[] list : LISTS) changed |= refresh(list[0], list[1]);
            if (changed) load();
        }).start();
    }

    private void load() {
        Rules next = new Rules();
        for (String[] list : LISTS) {
            File saved = new File(context.getFilesDir(), list[0]);
            try (InputStream in = saved.exists() ? new FileInputStream(saved) : context.getAssets().open(list[0]);
                 BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) add(next, line.trim());
            } catch (IOException ignored) { }
        }
        rules = next;
    }

    private boolean refresh(String name, String address) {
        File saved = new File(context.getFilesDir(), name);
        if (saved.exists() && System.currentTimeMillis() - saved.lastModified() < DAY) return false;
        File part = new File(context.getFilesDir(), name + ".part");
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false); // only the exact https address above is trusted
            if (c.getResponseCode() != 200) return false;
            long total = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[16384];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    total += n;
                    if (total > MAX_LIST_BYTES) { out.close(); part.delete(); return false; } // not a real list
                    out.write(buffer, 0, n);
                }
            }
            // A tiny file is an error page, not a filter list.
            return part.length() > 10000 && part.renameTo(saved);
        } catch (IOException e) {
            return false;
        }
    }

    private static void add(Rules r, String line) {
        if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return;
        int hide = line.indexOf("##");
        if (hide >= 0) {
            String selector = line.substring(hide + 2);
            if (selector.isEmpty() || selector.startsWith("+js") || selector.startsWith("^")
                    || selector.contains("{") || selector.contains("}") || selector.contains("@")
                    || selector.contains(";") || selector.contains("\\") || selector.toLowerCase().contains("url(")) return;
            if (hide == 0) r.hideEverywhere.append(selector).append("{display:none!important}\n");
            else for (String domain : line.substring(0, hide).split(","))
                if (!domain.startsWith("~")) r.hideOn.computeIfAbsent(domain, k -> new ArrayList<>()).add(selector);
            return;
        }
        boolean exception = line.startsWith("@@");
        if (exception) line = line.substring(2);
        if (!line.startsWith("||")) return;
        boolean thirdPartyOnly = false;
        int dollar = line.indexOf('$');
        if (dollar >= 0) {
            String option = line.substring(dollar + 1);
            thirdPartyOnly = option.equals("third-party") || option.equals("3p");
            if (!thirdPartyOnly) return; // other options need context we do not have
            line = line.substring(0, dollar);
        }
        String body = line.substring(2);
        if (body.endsWith("^")) body = body.substring(0, body.length() - 1);
        if (body.contains("*") || body.contains("^") || body.contains("|")) return;
        int slash = body.indexOf('/');
        if (slash < 0) {
            (exception ? r.allowed : thirdPartyOnly ? r.thirdPartyHosts : r.hosts).add(body);
        } else if (!exception) {
            r.paths.computeIfAbsent(body.substring(0, slash), k -> new ArrayList<>()).add(body.substring(slash));
        }
    }

    boolean shouldBlock(Uri url, String pageHost) {
        String host = url.getHost();
        if (host == null) return false;
        if (isYouTubeAd(host, url.getEncodedPath())) return true;
        Rules r = rules;
        boolean thirdParty = pageHost != null && !site(host).equals(site(pageHost));
        String path = url.getEncodedPath() + (url.getEncodedQuery() == null ? "" : "?" + url.getEncodedQuery());
        boolean blocked = false;
        // Check the host and every parent domain: a.ads.example.com, ads.example.com, example.com.
        for (String h = host; h.indexOf('.') > 0; h = h.substring(h.indexOf('.') + 1)) {
            if (r.allowed.contains(h)) return false;
            if (r.hosts.contains(h) || (thirdParty && r.thirdPartyHosts.contains(h))) blocked = true;
            ArrayList<String> starts = r.paths.get(h);
            if (starts != null) for (String start : starts) if (path.startsWith(start)) blocked = true;
        }
        return blocked;
    }

    /** YouTube's own ad and ad-tracking addresses. Video files (googlevideo.com) are never touched. */
    private static boolean isYouTubeAd(String host, String path) {
        if (path == null) return false;
        if (!(host.equals("youtube.com") || host.endsWith(".youtube.com"))) return false;
        return path.startsWith("/pagead/") || path.startsWith("/api/stats/ads") || path.startsWith("/ptracking")
                || path.contains("get_midroll_");
    }

    /** JavaScript that hides the empty boxes ads and cookie banners leave behind. */
    String hideScript(String pageHost) {
        Rules r = rules;
        StringBuilder css = new StringBuilder(r.hideEverywhere);
        for (String h = pageHost; h.indexOf('.') > 0; h = h.substring(h.indexOf('.') + 1)) {
            ArrayList<String> selectors = r.hideOn.get(h);
            if (selectors != null)
                for (String s : selectors) css.append(s).append("{display:none!important}\n");
        }
        return "(function(){var s=document.getElementById('mb-hide')||document.createElement('style');"
                + "s.id='mb-hide';s.textContent=" + JSONObject.quote(css.toString())
                + ";document.documentElement.appendChild(s);})()";
    }

    /** Skips YouTube video ads, which cannot be blocked by address. */
    static final String YOUTUBE_SCRIPT = "(function(){if(window.mbSkip)return;window.mbSkip=setInterval(function(){"
            + "var p=document.querySelector('.ad-showing');if(!p)return;"
            + "var v=p.querySelector('video');if(v&&isFinite(v.duration)){v.muted=true;v.currentTime=v.duration;}"
            + "var b=document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button');"
            + "if(b)b.click();},300);})()";

    /** Removes tags that only exist to track where a link was clicked. */
    static String clean(String url) {
        Uri u = Uri.parse(url);
        String query = u.getEncodedQuery();
        if (query == null) return url;
        StringBuilder kept = new StringBuilder();
        for (String pair : query.split("&")) {
            String key = pair.split("=", 2)[0];
            if (key.startsWith("utm_") || key.equals("fbclid") || key.equals("gclid")
                    || key.equals("msclkid") || key.equals("igshid")) continue;
            if (kept.length() > 0) kept.append('&');
            kept.append(pair);
        }
        if (kept.toString().equals(query)) return url;
        return u.buildUpon().encodedQuery(kept.length() == 0 ? null : kept.toString()).build().toString();
    }

    /** The registered part of a host, close enough to tell one site from another. */
    private static String site(String host) {
        String[] p = host.split("\\.");
        int n = p.length;
        if (n <= 2) return host;
        int keep = p[n - 1].length() == 2 && p[n - 2].length() <= 3 ? 3 : 2;
        StringBuilder out = new StringBuilder(p[n - keep]);
        for (int i = n - keep + 1; i < n; i++) out.append('.').append(p[i]);
        return out.toString();
    }
}
