package com.yorgo.browser;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewDatabase;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** Optional screen lock for the app, and wiping browsing data when the app is closed. */
final class Privacy {
    static final int REQUEST_UNLOCK = 4711;
    private static final long RELOCK_AFTER_MS = 30_000;

    private final Activity activity;
    private final SharedPreferences prefs;
    private final View cover;
    private boolean locked, asking;
    private long leftAt;

    Privacy(Activity activity, FrameLayout root) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences("privacy", Context.MODE_PRIVATE);
        TextView c = new TextView(activity);
        c.setBackgroundColor(Color.BLACK);
        c.setTextColor(0xFF9AA1AA);
        c.setTextSize(15);
        c.setGravity(Gravity.CENTER);
        c.setText("My Browser is locked");
        c.setClickable(true);   // swallows taps so nothing behind it can be used
        c.setElevation(10_000); // stays above full-screen video and the bottom sheet
        c.setVisibility(View.GONE);
        root.addView(c, new FrameLayout.LayoutParams(-1, -1));
        cover = c;
        if (lockOn()) {
            secure(true);
            locked = true;
            cover.setVisibility(View.VISIBLE);
        }
    }

    boolean lockOn() { return prefs.getBoolean("lock", false); }
    boolean wipeOn() { return prefs.getBoolean("wipe", true); }

    String lockLabel() { return "Lock with fingerprint: " + (lockOn() ? "On" : "Off"); }
    String wipeLabel() { return "Wipe when closed: " + (wipeOn() ? "On" : "Off"); }

    void toggleLock() {
        if (lockOn()) {
            prefs.edit().putBoolean("lock", false).apply();
            secure(false);
            toast("Lock turned off");
            return;
        }
        KeyguardManager km = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) {
            toast("Set a screen lock on your phone first");
            return;
        }
        prefs.edit().putBoolean("lock", true).apply();
        secure(true);
        toast("The app now asks for your fingerprint or screen lock");
    }

    void toggleWipe() {
        boolean on = !wipeOn();
        prefs.edit().putBoolean("wipe", on).apply();
        toast(on ? "Browsing data is wiped when you close the app" : "Browsing data is kept");
    }

    // ---------- lock ----------

    /** Call from onStart. Asks to unlock on open, and on return after 30 seconds away. */
    void onStart() {
        if (!lockOn()) { locked = false; cover.setVisibility(View.GONE); return; }
        if (leftAt != 0 && SystemClock.elapsedRealtime() - leftAt > RELOCK_AFTER_MS) locked = true;
        if (!locked) return;
        cover.setVisibility(View.VISIBLE);
        cover.bringToFront();
        ask();
    }

    /** Call from onStop. */
    void onStop() {
        if (!asking) leftAt = SystemClock.elapsedRealtime();
    }

    /** Call from onActivityResult. Returns true if the result was ours. */
    boolean onResult(int request, int result) {
        if (request != REQUEST_UNLOCK) return false;
        asking = false;
        if (result == Activity.RESULT_OK) unlock(); else activity.finish();
        return true;
    }

    private void ask() {
        if (asking) return;
        KeyguardManager km = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) {
            // The phone's screen lock was removed: a lock can't be enforced, so turn it off.
            prefs.edit().putBoolean("lock", false).apply();
            secure(false);
            unlock();
            toast("Lock turned off because the phone has no screen lock");
            return;
        }
        asking = true;
        if (Build.VERSION.SDK_INT >= 29) askBiometric();
        else askScreenLock(km);
    }

    @SuppressWarnings("deprecation")
    private void askScreenLock(KeyguardManager km) {
        Intent i = km.createConfirmDeviceCredentialIntent("Unlock My Browser", null);
        if (i == null) { asking = false; unlock(); return; }
        activity.startActivityForResult(i, REQUEST_UNLOCK);
    }

    @android.annotation.TargetApi(29) // only called on Android 10+
    @SuppressWarnings("deprecation")
    private void askBiometric() {
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(activity).setTitle("Unlock My Browser");
        if (Build.VERSION.SDK_INT >= 30) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                    | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        } else {
            b.setDeviceCredentialAllowed(true); // fingerprint, or the phone's PIN/pattern/password
        }
        b.build().authenticate(new CancellationSignal(), activity.getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                        asking = false;
                        unlock();
                    }
                    // Cancel, too many tries or any other error: close rather than show the pages.
                    @Override public void onAuthenticationError(int code, CharSequence message) {
                        asking = false;
                        activity.finish();
                    }
                    // A finger that didn't match: the prompt stays open for another try.
                    @Override public void onAuthenticationFailed() { }
                });
    }

    private void unlock() {
        locked = false;
        leftAt = 0;
        cover.setVisibility(View.GONE);
    }

    /** Keeps page contents out of the app switcher and screenshots while the lock is on. */
    private void secure(boolean on) {
        if (on) activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    // ---------- wipe ----------

    /** Clears cookies, site storage, cache, form data and history. Tabs stay open. */
    @SuppressWarnings("deprecation")
    static void wipe(Context context, List<WebView> webViews) {
        CookieManager cookies = CookieManager.getInstance();
        cookies.removeAllCookies(null);
        cookies.removeSessionCookies(null);
        cookies.flush();
        WebStorage.getInstance().deleteAllData();
        Tools.clearHistory(context);
        SiteFixes.clearSavedTabs(context);
        WebViewDatabase db = WebViewDatabase.getInstance(context);
        db.clearFormData();
        db.clearHttpAuthUsernamePassword();
        for (WebView w : webViews) {
            w.clearCache(true); // the cache is shared, so one call clears it for every tab
            w.clearFormData();
            w.clearHistory();
        }
    }

    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
