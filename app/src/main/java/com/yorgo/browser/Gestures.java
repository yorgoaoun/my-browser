package com.yorgo.browser;

import android.animation.TimeAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Touch handling that follows the finger: a bottom sheet you can drag away,
 * tab rows you can swipe to close, and a bottom bar you can swipe to change tabs.
 * Motion starts from where things are on screen, carries the finger's speed, and
 * can be grabbed again mid-flight.
 */
final class Gestures {
    private Gestures() { }

    /** How far a flick would carry, the way scrolling slows down (Apple's 0.998 rate). */
    static float project(float velocityPxPerSec) {
        final float rate = 0.998f;
        return (velocityPxPerSec / 1000f) * rate / (1f - rate);
    }

    /** Past an edge, the further you pull the less it follows. */
    static float rubberBand(float overshoot, float dimension) {
        final float c = 0.55f;
        if (dimension <= 0) return 0;
        return (overshoot * dimension * c) / (dimension + c * Math.abs(overshoot));
    }

    // ---------- bottom sheet ----------

    interface SheetListener {
        /** Whether the sheet is open, so a closing sheet isn't grabbed back. */
        boolean isOpen();
        /** The finger threw the sheet away; it is now on its way out. */
        void onDragDismiss();
        /** The sheet has left the screen. */
        void onDragDismissEnd();
    }

    /**
     * The sheet's scrolling container. A downward drag on the header, or on the content
     * while it is scrolled to the top, moves the whole sheet; anything else scrolls.
     */
    @SuppressLint("ViewConstructor")
    static final class SheetScrollView extends ScrollView {
        private final View scrim;
        private final IntSupplier headerBottom;
        private final BooleanSupplier reducedMotion;
        private final SheetListener listener;
        private final int slop;
        private final float dismissVelocity, minExitVelocity;
        private final VelocityTracker velocity = VelocityTracker.obtain();
        private final TimeAnimator spring = new TimeAnimator();

        private boolean dragging, fromHeader;
        private float downX, downY, dragStartY, startTranslation;

        // Spring: critically damped, response 0.3s.
        private static final float OMEGA = (float) (2 * Math.PI / 0.3);
        private float springFrom, springTo, springV0;
        private boolean springDismiss;

        SheetScrollView(Context context, View scrim, IntSupplier headerBottom,
                        BooleanSupplier reducedMotion, SheetListener listener) {
            super(context);
            this.scrim = scrim;
            this.headerBottom = headerBottom;
            this.reducedMotion = reducedMotion;
            this.listener = listener;
            slop = Math.max(ViewConfiguration.get(context).getScaledTouchSlop(), 10);
            float density = getResources().getDisplayMetrics().density;
            dismissVelocity = 1000 * density;
            minExitVelocity = 600 * density;
            spring.setTimeListener((animation, total, delta) -> stepSpring(total / 1000f));
        }

        boolean isDragging() { return dragging || spring.isStarted(); }

        /** Stops drag motion where it is (the activity is about to animate the sheet itself). */
        void stopSpring() {
            if (spring.isStarted()) spring.cancel();
            setLayerType(LAYER_TYPE_NONE, null);
        }

        private void track(MotionEvent ev) {
            // Measure speed in the parent's frame, since the sheet moves under the finger.
            float dy = getTranslationY() - getScrollY();
            ev.offsetLocation(0, dy);
            velocity.addMovement(ev);
            ev.offsetLocation(0, -dy);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    velocity.clear();
                    track(ev);
                    downX = ev.getRawX();
                    downY = ev.getRawY();
                    dragging = false;
                    // The header scrolls with the content, so only its visible part counts.
                    fromHeader = ev.getY() < headerBottom.getAsInt() - getScrollY();
                    // Grab the sheet mid-flight instead of waiting for it to finish.
                    if (listener.isOpen() && (spring.isStarted() || Math.abs(getTranslationY()) > 0.5f)) {
                        animate().cancel();
                        scrim.animate().cancel();
                        if (spring.isStarted() && springDismiss) return false; // already leaving
                        stopSpring();
                        beginDrag(ev.getRawY());
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_MOVE: {
                    track(ev);
                    float dx = ev.getRawX() - downX, dy = ev.getRawY() - downY;
                    if (!dragging && Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)
                            && (fromHeader || (dy > 0 && getScrollY() == 0))) {
                        beginDrag(ev.getRawY());
                        return true;
                    }
                    break;
                }
                default:
                    break;
            }
            return super.onInterceptTouchEvent(ev) || dragging;
        }

        private void beginDrag(float rawY) {
            dragging = true;
            dragStartY = rawY;
            startTranslation = getTranslationY();
            setLayerType(LAYER_TYPE_HARDWARE, null);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked() != MotionEvent.ACTION_DOWN) track(ev); // the down was tracked on the way in
            if (!dragging) {
                float dx = ev.getRawX() - downX, dy = ev.getRawY() - downY;
                // From the header in either direction, or scrolled back to the top and still pulling down:
                // hand over from scrolling to moving the sheet.
                if (ev.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)
                        && (fromHeader || (dy > 0 && getScrollY() == 0)) && listener.isOpen()) {
                    beginDrag(ev.getRawY());
                    return true;
                }
                return super.onTouchEvent(ev);
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    place(startTranslation + ev.getRawY() - dragStartY);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    velocity.computeCurrentVelocity(1000);
                    release(velocity.getYVelocity());
                    return true;
                default:
                    return true;
            }
        }

        /** Moves the sheet; above its resting place it resists. The dim follows. */
        private void place(float t) {
            float h = Math.max(1, getHeight());
            if (t < 0) t = -rubberBand(-t, h);
            setTranslationY(t);
            scrim.setAlpha(1f - Math.max(0f, Math.min(1f, t / h)));
        }

        private void release(float v) {
            float h = getHeight();
            float t = getTranslationY();
            final boolean dismiss = t + project(v) > 0.35f * h || v > dismissVelocity;
            if (dismiss) listener.onDragDismiss();
            float target = dismiss ? h : 0;
            if (reducedMotion.getAsBoolean()) {
                setLayerType(LAYER_TYPE_NONE, null);
                setTranslationY(target);
                scrim.animate().alpha(dismiss ? 0f : 1f).setDuration(150).withEndAction(() -> {
                    if (dismiss) listener.onDragDismissEnd();
                }).start();
                return;
            }
            springFrom = t;
            springTo = target;
            springV0 = dismiss ? Math.max(v, minExitVelocity) : v;
            springDismiss = dismiss;
            setLayerType(LAYER_TYPE_HARDWARE, null);
            spring.start();
        }

        private void stepSpring(float s) {
            if (springDismiss) {
                // Keep the throw's speed and speed up a little; done once off screen.
                float x = springFrom + springV0 * s + 0.5f * 4000f * s * s;
                if (x >= springTo || s > 1f) {
                    place(springTo);
                    stopSpring();
                    listener.onDragDismissEnd();
                    return;
                }
                place(x);
                return;
            }
            // Critically damped: x(t) = (x0 + (v0 + w*x0) t) e^(-w t), starting at the finger's speed.
            float x0 = springFrom - springTo;
            float e = (float) Math.exp(-OMEGA * s);
            float rel = (x0 + (springV0 + OMEGA * x0) * s) * e;
            float vel = (springV0 - OMEGA * (springV0 + OMEGA * x0) * s) * e;
            if ((Math.abs(rel) < 0.5f && Math.abs(vel) < 20f) || s > 1.2f) {
                place(springTo);
                stopSpring();
                return;
            }
            place(springTo + rel);
        }

        @Override protected void onDetachedFromWindow() {
            stopSpring();
            super.onDetachedFromWindow();
        }
    }

    // ---------- swipe a row away ----------

    /** Swipe a row left or right to remove it. Taps still work. */
    @SuppressLint("ClickableViewAccessibility")
    static void swipeToRemove(View row, BooleanSupplier reducedMotion, Runnable onRemove) {
        final int slop = ViewConfiguration.get(row.getContext()).getScaledTouchSlop();
        final float flingSpeed = 1000 * row.getResources().getDisplayMetrics().density;
        final DecelerateInterpolator ease = new DecelerateInterpolator(1.5f);
        final float[] state = new float[3]; // grab x, down y, swiping (0/1)
        final VelocityTracker[] tracker = new VelocityTracker[1];
        row.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    state[0] = e.getRawX() - v.getTranslationX(); // respect where it was grabbed
                    state[1] = e.getRawY();
                    state[2] = Math.abs(v.getTranslationX()) > 0.5f ? 1 : 0;
                    recycle(tracker);
                    tracker[0] = VelocityTracker.obtain();
                    addRaw(tracker[0], e, v);
                    if (state[2] == 1 && v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    return state[2] == 1;
                case MotionEvent.ACTION_MOVE: {
                    if (tracker[0] != null) addRaw(tracker[0], e, v);
                    float dx = e.getRawX() - state[0], dy = e.getRawY() - state[1];
                    if (state[2] == 0) {
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            state[2] = 1;
                            state[0] += dx > 0 ? slop : -slop; // no jump when the swipe starts
                            v.setPressed(false);
                            v.cancelLongPress();
                            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                            v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                        } else {
                            return false;
                        }
                    }
                    float x = e.getRawX() - state[0];
                    v.setTranslationX(x);
                    v.setAlpha(1f - Math.min(0.8f, Math.abs(x) / Math.max(1, v.getWidth())));
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (state[2] == 0) { recycle(tracker); return false; }
                    state[2] = 0;
                    float speed = 0;
                    if (tracker[0] != null) {
                        tracker[0].computeCurrentVelocity(1000);
                        speed = tracker[0].getXVelocity();
                    }
                    recycle(tracker);
                    v.setLayerType(View.LAYER_TYPE_NONE, null);
                    float x = v.getTranslationX(), w = Math.max(1, v.getWidth());
                    boolean remove = e.getActionMasked() == MotionEvent.ACTION_UP
                            && (Math.abs(x) > 0.4f * w
                                || (Math.abs(speed) > flingSpeed && Math.signum(speed) == Math.signum(x)));
                    boolean reduced = reducedMotion.getAsBoolean();
                    if (remove) {
                        float out = Math.signum(x) * w;
                        long ms = reduced ? 0
                                : Math.max(90, Math.min(220, (long) (Math.abs(out - x) / Math.max(Math.abs(speed), 1500f) * 1000)));
                        v.animate().translationX(out).alpha(0f).setDuration(ms).setInterpolator(ease)
                                .withLayer().withEndAction(() -> {
                                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                                    onRemove.run();
                                }).start();
                    } else {
                        v.animate().translationX(0).alpha(1f).setDuration(reduced ? 0 : 220)
                                .setInterpolator(ease).withLayer().start();
                    }
                    return true;
                }
                default:
                    return state[2] == 1;
            }
        });
    }

    private static void addRaw(VelocityTracker t, MotionEvent e, View v) {
        float dx = v.getTranslationX();
        e.offsetLocation(dx, 0);
        t.addMovement(e);
        e.offsetLocation(-dx, 0);
    }

    private static void recycle(VelocityTracker[] t) {
        if (t[0] != null) { t[0].recycle(); t[0] = null; }
    }

    // ---------- bottom bar ----------

    /** A bar of buttons that also switches tabs when swiped sideways. */
    @SuppressLint("ViewConstructor")
    static final class SwipeBar extends LinearLayout {
        private final IntConsumer onSwipe; // -1 = previous tab, +1 = next tab
        private final int slop;
        private final float threshold;
        private float downX, downY;
        private boolean swiping;

        SwipeBar(Context context, IntConsumer onSwipe) {
            super(context);
            this.onSwipe = onSwipe;
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
            threshold = 60 * getResources().getDisplayMetrics().density;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    swiping = false;
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getX() - downX, dy = ev.getY() - downY;
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) swiping = true;
                    break;
                }
                default:
                    break;
            }
            return swiping;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_UP && swiping) {
                float dx = ev.getX() - downX, dy = ev.getY() - downY;
                if (Math.abs(dx) >= threshold && Math.abs(dx) > Math.abs(dy)) {
                    // Swipe left brings in the next tab from the right.
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    onSwipe.accept(dx < 0 ? 1 : -1);
                }
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) swiping = false;
            return true;
        }
    }
}
