package com.yorgo.browser;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Video helpers: keeps a playing video going when the app is in the background or the
 * screen is locked (with a notification to pause or stop it), playback speed, and
 * double-tap to skip 10 seconds in a full-screen video.
 */
final class Video {
    static final float[] SPEEDS = {0.5f, 1f, 1.25f, 1.5f, 2f};
    private static final long POLL_MS = 2000;
    private static final int REQUEST_NOTIFY = 4712;
    private static WeakReference<Video> live = new WeakReference<>(null);

    private final Activity activity;
    private final Supplier<WebView> currentPage;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean polling, playing, serviceOn, keepingAlive;
    private float speed = 1f;

    Video(Activity activity, Supplier<WebView> currentPage) {
        this.activity = activity;
        this.currentPage = currentPage;
        this.prefs = activity.getSharedPreferences("video", Context.MODE_PRIVATE);
        live = new WeakReference<>(this);
    }

    static Video live() { return live.get(); }

    // ---------- background play ----------

    boolean backgroundOn() { return prefs.getBoolean("background", true); }

    String backgroundLabel() { return "Keep playing in background: " + (backgroundOn() ? "On" : "Off"); }

    void toggleBackground() {
        prefs.edit().putBoolean("background", !backgroundOn()).apply();
        if (backgroundOn()) askForNotifications();
    }

    /** True while the activity must leave the page running even though it isn't visible. */
    boolean keepingAlive() { return keepingAlive; }

    /** Called from the activity's onResume. */
    void onVisible() {
        keepingAlive = false;
        stopService();
        if (!polling) { polling = true; main.post(poll); }
    }

    /**
     * Called from the activity's onPause. Returns true when a video is playing and should keep
     * going, so the activity must not pause the page.
     */
    boolean onHidden() {
        polling = false;
        main.removeCallbacks(poll);
        keepingAlive = backgroundOn() && playing;
        if (keepingAlive) startService();
        return keepingAlive;
    }

    /** Called when the activity is destroyed. */
    void release() {
        polling = false;
        main.removeCallbacks(poll);
        keepingAlive = false;
        stopService();
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            check(null);
            main.postDelayed(this, POLL_MS);
        }
    };

    /** Asks the page whether a video is playing, then runs {@code after} (may be null). */
    private void check(Runnable after) {
        WebView web = currentPage.get();
        if (web == null) { playing = false; if (after != null) after.run(); return; }
        try {
            web.evaluateJavascript(IS_PLAYING, value -> {
                boolean now = "true".equals(value);
                if (now && !playing && backgroundOn()) askForNotificationsOnce();
                playing = now;
                if (serviceOn) MediaService.update(activity, playing);
                if (after != null) after.run();
            });
        } catch (RuntimeException e) {
            if (after != null) after.run();
        }
    }

    private void startService() {
        try {
            Intent i = new Intent(activity, MediaService.class).putExtra(MediaService.EXTRA_PLAYING, true);
            if (Build.VERSION.SDK_INT >= 26) activity.startForegroundService(i); else activity.startService(i);
            serviceOn = true;
        } catch (RuntimeException e) {
            // Android refused a background start: the video simply pauses like before.
            serviceOn = false;
            keepingAlive = false;
        }
    }

    private void stopService() {
        if (!serviceOn) return;
        serviceOn = false;
        activity.stopService(new Intent(activity, MediaService.class));
    }

    /** From the notification's buttons. */
    void fromNotification(String action) {
        WebView web = currentPage.get();
        if (MediaService.ACTION_CLOSE.equals(action)) {
            if (web != null) web.evaluateJavascript(PAUSE, null);
            playing = false;
            keepingAlive = false;
            stopService();
            if (web != null && !activity.hasWindowFocus()) web.onPause();
            return;
        }
        if (web == null) return;
        boolean play = MediaService.ACTION_PLAY.equals(action);
        web.evaluateJavascript(play ? PLAY : PAUSE, null);
        playing = play;
        if (serviceOn) MediaService.update(activity, play);
    }

    private void askForNotificationsOnce() {
        if (prefs.getBoolean("askedNotify", false)) return;
        prefs.edit().putBoolean("askedNotify", true).apply();
        askForNotifications();
    }

    private void askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFY);
        }
    }

    // ---------- speed and double-tap seek ----------

    float speed() { return speed; }

    static String speedName(float s) {
        return (s == Math.rint(s) ? String.valueOf((int) s) : String.valueOf(s)) + "x";
    }

    void setSpeed(float s) {
        speed = s;
        WebView web = currentPage.get();
        if (web != null) web.evaluateJavascript(pageScript(), null);
    }

    /** Run on every finished page load: applies the speed and adds double-tap seeking. */
    void onPageFinished(WebView web) {
        try { web.evaluateJavascript(pageScript(), null); } catch (RuntimeException ignored) { }
    }

    private String pageScript() {
        return "(function(){try{window.__mbRate=" + String.format(Locale.US, "%.2f", speed) + ";" + PAGE_SCRIPT
                + "}catch(e){}})()";
    }

    private static final String IS_PLAYING = "(function(){try{var v=document.querySelectorAll('video');"
            + "for(var i=0;i<v.length;i++){if(!v[i].paused&&!v[i].ended&&v[i].readyState>2)return true;}}catch(e){}"
            + "return false;})()";
    private static final String PAUSE = "(function(){try{document.querySelectorAll('video').forEach(function(v){v.pause();});}catch(e){}})()";
    private static final String PLAY = "(function(){try{var v=document.querySelector('video');if(v)v.play().catch(function(){});}catch(e){}})()";

    /**
     * Sets the playback speed on every video (also ones added later), and, outside YouTube
     * (which has its own), double-tapping the left or right third of a full-screen video
     * skips 10 seconds back or forward.
     */
    private static final String PAGE_SCRIPT =
            "var r=window.__mbRate||1;"
            + "document.querySelectorAll('video').forEach(function(v){try{v.playbackRate=r;}catch(e){}});"
            + "if(window.__mbVid)return;window.__mbVid=1;"
            + "document.addEventListener('play',function(e){try{var t=e.target;"
            + "if(t&&t.tagName==='VIDEO'&&t.playbackRate!==(window.__mbRate||1))t.playbackRate=window.__mbRate||1;}catch(x){}},true);"
            + "if(/(^|\\.)youtube\\.com$/.test(location.hostname))return;"
            + "var last=0,lastX=-1;"
            + "document.addEventListener('touchend',function(e){try{"
            + "var fs=document.fullscreenElement||document.webkitFullscreenElement;if(!fs)return;"
            + "var v=fs.tagName==='VIDEO'?fs:fs.querySelector('video');if(!v||!isFinite(v.duration))return;"
            + "var t=e.changedTouches&&e.changedTouches[0];if(!t)return;"
            + "var now=Date.now(),x=t.clientX,w=window.innerWidth;"
            + "if(now-last<320&&Math.abs(x-lastX)<60){"
            + "var d=x<w/3?-10:(x>w*2/3?10:0);"
            + "if(d){v.currentTime=Math.max(0,Math.min(v.duration,v.currentTime+d));"
            + "if(fs!==v){var o=document.createElement('div');o.textContent=d<0?'\\u00ab 10s':'10s \\u00bb';"
            + "o.style.cssText='position:absolute;top:50%;'+(d<0?'left:12%;':'right:12%;')+'transform:translateY(-50%);"
            + "padding:12px 18px;border-radius:24px;background:rgba(0,0,0,.55);color:#fff;font:600 18px sans-serif;"
            + "z-index:2147483647;pointer-events:none;transition:opacity .4s';"
            + "if(getComputedStyle(fs).position==='static')fs.style.position='relative';"
            + "fs.appendChild(o);setTimeout(function(){o.style.opacity='0';},450);setTimeout(function(){o.remove();},900);}"
            + "e.preventDefault();}last=0;return;}"
            + "last=now;lastX=x;}catch(x){}},{capture:true,passive:false});";
}
