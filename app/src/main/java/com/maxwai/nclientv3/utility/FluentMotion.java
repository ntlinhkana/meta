package com.maxwai.nclientv3.utility;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;

import com.maxwai.nclientv3.R;

/**
 * Lightweight, native Fluent UI micro-animation utilities.
 * Automatically honors the system animator duration scale.
 */
public final class FluentMotion {
    private static final FastOutSlowInInterpolator FLUENT_EASE = new FastOutSlowInInterpolator();
    private static final DecelerateInterpolator PRESS_EASE = new DecelerateInterpolator();

    private FluentMotion() {
    }

    public static boolean animatorsEnabled() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    /**
     * Attaches subtle tactile press feedback (scales to pressedScale on touch down,
     * springs cleanly back to 1.0 on release/cancel) without consuming click events.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void attachPressScale(@Nullable View view, float pressedScale) {
        if (view == null) return;
        view.setOnTouchListener((v, event) -> {
            if (!animatorsEnabled()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate()
                    .scaleX(pressedScale)
                    .scaleY(pressedScale)
                    .setDuration(90L)
                    .setInterpolator(PRESS_EASE)
                    .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(130L)
                    .setInterpolator(FLUENT_EASE)
                    .start();
            }
            return false;
        });
    }

    public static void attachPressScale(@Nullable View view) {
        attachPressScale(view, 0.96f);
    }

    public static void animateTabSelected(@Nullable View pill, @Nullable ImageView icon, boolean animate) {
        if (!animate || !animatorsEnabled()) {
            if (pill != null) {
                pill.setScaleX(1f);
                pill.setScaleY(1f);
                pill.setAlpha(1f);
            }
            if (icon != null) {
                icon.setScaleX(1f);
                icon.setScaleY(1f);
            }
            return;
        }
        if (pill != null) {
            pill.animate().cancel();
            pill.setScaleX(0.76f);
            pill.setScaleY(0.88f);
            pill.setAlpha(0.35f);
            pill.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(160L)
                .setInterpolator(FLUENT_EASE)
                .start();
        }
        if (icon != null) {
            icon.animate().cancel();
            icon.setScaleX(0.9f);
            icon.setScaleY(0.9f);
            icon.animate()
                .scaleX(1.07f)
                .scaleY(1.07f)
                .setDuration(90L)
                .setInterpolator(FLUENT_EASE)
                .withEndAction(() -> icon.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(90L)
                    .setInterpolator(FLUENT_EASE)
                    .start())
                .start();
        }
    }

    public static void animateFabVisibility(@Nullable View fab, boolean visible, boolean animate) {
        if (fab == null) return;
        fab.animate().cancel();
        if (!animate || !animatorsEnabled()) {
            fab.setVisibility(visible ? View.VISIBLE : View.GONE);
            fab.setAlpha(visible ? 1f : 0f);
            fab.setScaleX(visible ? 1f : 0.85f);
            fab.setScaleY(visible ? 1f : 0.85f);
            return;
        }
        if (visible) {
            if (fab.getVisibility() != View.VISIBLE) {
                fab.setAlpha(0f);
                fab.setScaleX(0.85f);
                fab.setScaleY(0.85f);
                fab.setVisibility(View.VISIBLE);
            }
            fab.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(150L)
                .setInterpolator(FLUENT_EASE)
                .start();
        } else {
            if (fab.getVisibility() != View.VISIBLE) return;
            fab.animate()
                .alpha(0f)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .setDuration(120L)
                .setInterpolator(FLUENT_EASE)
                .withEndAction(() -> fab.setVisibility(View.GONE))
                .start();
        }
    }

    public static void scrollChipIntoCenter(@Nullable HorizontalScrollView strip, @Nullable View chip) {
        if (strip == null || chip == null) return;
        strip.post(() -> {
            int target = chip.getLeft() - (strip.getWidth() - chip.getWidth()) / 2;
            strip.smoothScrollTo(Math.max(0, target), 0);
        });
    }

    @SuppressWarnings("deprecation")
    public static void applyChildOpenTransition(@NonNull Activity activity) {
        if (!animatorsEnabled()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN,
                R.anim.meta_child_enter,
                R.anim.meta_child_exit
            );
        } else {
            activity.overridePendingTransition(R.anim.meta_child_enter, R.anim.meta_child_exit);
        }
    }

    @SuppressWarnings("deprecation")
    public static void applyGalleryOpenTransition(@NonNull Activity activity) {
        if (!animatorsEnabled()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN,
                R.anim.meta_gallery_enter,
                R.anim.meta_gallery_exit
            );
        } else {
            activity.overridePendingTransition(R.anim.meta_gallery_enter, R.anim.meta_gallery_exit);
        }
    }

    @SuppressWarnings("deprecation")
    public static void applyGalleryCloseTransition(@NonNull Activity activity) {
        if (!animatorsEnabled()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.meta_gallery_close_enter,
                R.anim.meta_gallery_close_exit
            );
        } else {
            activity.overridePendingTransition(R.anim.meta_gallery_close_enter, R.anim.meta_gallery_close_exit);
        }
    }
}
