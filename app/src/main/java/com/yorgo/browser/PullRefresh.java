package com.yorgo.browser;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.webkit.WebView;
import android.widget.FrameLayout;

/**
 * Pull down at the top of a page to reload it. The page keeps receiving every touch, so
 * scrolling, horizontal swipes and the page's own gestures still work; this only watches.
 */
final class PullRefresh {
    interface Pages {
        /** The page on screen, or null when the home screen or a full-screen video is showing. */
        WebView visiblePage();
    }

    private static final int FIELD = 0xFF20242A, MINT = 0xFF5DE2B5;

    private final Context context;
    private final Pages pages;
    private final Spinner spinner;
    private final float slop, trigger, maxPull, size;
    private float startX, startY, pull;
    private boolean watching, pulling, refreshing;
    private WebView target;

    PullRefresh(Context context, Pages pages) {
        this.context = context;
        this.pages = pages;
        float d = context.getResources().getDisplayMetrics().density;
        slop = Math.max(ViewConfiguration.get(context).getScaledTouchSlop(), 10 * d);
        trigger = 80 * d;
        maxPull = 140 * d;
        size = 40 * d;
        spinner = new Spinner(context);
        spinner.setElevation(8 * d);
        spinner.setAlpha(0f);
        spinner.setVisibility(View.GONE);
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Use in place of the page container: it watches touches and shows the spinner on top. */
    FrameLayout container() {
        FrameLayout box = new FrameLayout(context) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                watch(e);
                return super.dispatchTouchEvent(e);
            }
        };
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams((int) size, (int) size,
                android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
        box.addView(spinner, p);
        return box;
    }

    private void watch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                target = refreshing ? null : pages.visiblePage();
                // Only a touch that starts with the page already at its top can pull.
                watching = target != null && target.getScrollY() == 0 && !target.canScrollVertically(-1);
                pulling = false;
                startX = e.getX();
                startY = e.getY();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                cancel();
                break;
            case MotionEvent.ACTION_MOVE:
                if (!watching) break;
                float dx = e.getX() - startX, dy = e.getY() - startY;
                if (!pulling) {
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) { watching = false; break; }
                    if (dy < -slop) { watching = false; break; }
                    if (dy > slop && Math.abs(dy) > Math.abs(dx)) { pulling = true; startY = e.getY(); }
                    else break;
                }
                // If the page scrolled after all, it was the page's own gesture: step aside.
                if (target.getScrollY() > 0) { cancel(); break; }
                pull = rubberband(Math.max(0, e.getY() - startY));
                show(pull);
                break;
            case MotionEvent.ACTION_UP:
                if (pulling && pull >= trigger) refresh();
                else if (pulling) retract();
                watching = pulling = false;
                break;
            case MotionEvent.ACTION_CANCEL:
                cancel();
                break;
        }
    }

    /** The further it's pulled, the less it follows, like a real elastic. */
    private float rubberband(float distance) {
        return (distance * maxPull * 0.55f) / (maxPull + 0.55f * distance);
    }

    private void show(float y) {
        spinner.animate().cancel();
        spinner.setVisibility(View.VISIBLE);
        float progress = Math.min(1f, y / trigger);
        spinner.setTranslationY(y - size * 0.5f);
        spinner.setAlpha(Math.min(1f, progress * 1.5f));
        spinner.setRotation(progress * 270f);
        spinner.setProgress(progress);
    }

    private void refresh() {
        WebView page = target;
        refreshing = true;
        spinner.setProgress(1f);
        if (page != null) page.reload();
        // Settle into place and spin briefly so the reload is seen, then tuck away.
        boolean still = reducedMotion();
        spinner.animate().cancel();
        spinner.animate().translationY(trigger * 0.6f).rotationBy(still ? 0 : 540)
                .setDuration(still ? 0 : 700).setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    refreshing = false;
                    retract();
                }).start();
    }

    private void retract() {
        spinner.animate().cancel();
        spinner.animate().translationY(-size).alpha(0f).setDuration(reducedMotion() ? 0 : 180)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> spinner.setVisibility(View.GONE)).start();
        pull = 0;
    }

    private void cancel() {
        if (pulling) retract();
        watching = pulling = false;
    }

    private boolean reducedMotion() {
        return Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
    }

    /** A small dark circle with a mint arc that fills as you pull. */
    private static final class Spinner extends View {
        private final Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private float progress;

        Spinner(Context c) {
            super(c);
            circle.setColor(FIELD);
            arc.setColor(MINT);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setStrokeWidth(2.5f * c.getResources().getDisplayMetrics().density);
        }

        void setProgress(float p) {
            progress = p;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
            canvas.drawCircle(w / 2f, h / 2f, r, circle);
            float inset = r * 0.45f;
            box.set(w / 2f - r + inset, h / 2f - r + inset, w / 2f + r - inset, h / 2f + r - inset);
            canvas.drawArc(box, -90, 30 + 300 * progress, false, arc);
        }
    }
}
