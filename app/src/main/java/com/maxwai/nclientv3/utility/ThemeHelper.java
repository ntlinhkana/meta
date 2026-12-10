package com.maxwai.nclientv3.utility;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.AttrRes;
import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.components.activities.CrashApplication;

import java.lang.ref.WeakReference;

/**
 * Fluent UI + Android 12+ Monet theme utilities: semantic attribute lookup,
 * smooth cross-dissolve Dark/Light/OLED mode switching, and Monet-harmonized gradient drawables
 * for focal buttons (center Random and floating Search).
 */
public final class ThemeHelper {
    private static final String PREF_LAST_DARK_THEME = "meta_last_dark_theme";
    private static final long SNAPSHOT_TTL_MS = 2500L;
    private static final long CROSS_DISSOLVE_MS = 210L;

    @Nullable
    private static Bitmap pendingTransitionSnapshot = null;
    private static long pendingSnapshotTimestampMs = 0L;

    private ThemeHelper() {
    }

    @ColorInt
    public static int resolveColor(@NonNull Context context, @AttrRes int attr, @ColorInt int fallback) {
        TypedValue tv = new TypedValue();
        if (context.getTheme().resolveAttribute(attr, tv, true)) {
            if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return tv.data;
            }
            if (tv.resourceId != 0) {
                try {
                    return context.getColor(tv.resourceId);
                } catch (Exception ignored) {
                }
            }
        }
        return fallback;
    }

    public static boolean isDarkThemeActive(@NonNull Context context) {
        int uiMode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
    }

    public static boolean isOledBlackEnabled(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        return prefs.getBoolean(context.getString(R.string.preference_key_black_theme), false);
    }

    public static void tintWithMetaIcon(@NonNull Context context, @Nullable Drawable drawable) {
        if (drawable == null) return;
        int color = resolveColor(context, R.attr.metaIcon, context.getColor(R.color.tint_dark));
        DrawableCompat.setTint(drawable.mutate(), color);
    }

    /**
     * Toggles between Light and Dark (restoring True OLED Black if the user had OLED Black selected).
     */
    public static void toggleDarkLightMode(@NonNull Activity activity) {
        SharedPreferences prefs = activity.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String[] themes = activity.getResources().getStringArray(R.array.theme_data);
        String lightVal = themes[0];
        String darkVal = themes[1];
        String blackVal = themes[2];

        String themeKey = activity.getString(R.string.preference_key_theme_select);
        String blackKey = activity.getString(R.string.preference_key_black_theme);
        String current = prefs.getString(themeKey, isDarkThemeActive(activity) ? darkVal : lightVal);
        boolean currentlyDark = !lightVal.equals(current) && (isDarkThemeActive(activity) || blackVal.equals(current) || darkVal.equals(current));

        String targetTheme;
        if (currentlyDark) {
            // Remember whether the user preferred dark or true OLED black
            prefs.edit().putString(PREF_LAST_DARK_THEME, blackVal.equals(current) ? blackVal : darkVal).apply();
            targetTheme = lightVal;
        } else {
            targetTheme = prefs.getString(PREF_LAST_DARK_THEME, darkVal);
            if (!darkVal.equals(targetTheme) && !blackVal.equals(targetTheme)) {
                targetTheme = darkVal;
            }
        }

        boolean targetBlack = blackVal.equals(targetTheme);
        prefs.edit()
            .putString(themeKey, targetTheme)
            .putBoolean(blackKey, targetBlack)
            .commit();

        captureAndSwitchTheme(activity, targetTheme);
    }

    /**
     * Captures the current window into an in-memory snapshot, applies the new theme, and
     * performs a single recreation with a smooth alpha cross-dissolve (no jarring blink/flash).
     */
    @SuppressWarnings("deprecation")
    public static void captureAndSwitchTheme(@NonNull Activity activity, @NonNull String targetTheme) {
        String[] availableThemes = activity.getResources().getStringArray(R.array.theme_data);
        boolean wasDark = isDarkThemeActive(activity);
        boolean willBeDark = !targetTheme.equals(availableThemes[0]);

        captureWindowSnapshot(activity);
        applyNightMode(activity, targetTheme);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0);
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            activity.overridePendingTransition(0, 0);
        }

        // On API 31+, UiModeManager#setApplicationNightMode triggers a single OS config-change
        // recreation whenever night mode flips; calling recreate() immediately on top of that
        // causes a double-recreate flash. Only force recreate immediately when staying in the
        // same night mode (Dark <-> OLED Black) or below API 31, with a short safety fallback.
        if (wasDark == willBeDark || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            activity.recreate();
        } else {
            WeakReference<Activity> ref = new WeakReference<>(activity);
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                Activity a = ref.get();
                if (a != null && !a.isFinishing() && !a.isDestroyed() && pendingTransitionSnapshot != null) {
                    a.recreate();
                }
            }, 140L);
        }
    }

    private static void captureWindowSnapshot(@NonNull Activity activity) {
        clearPendingSnapshot();
        if (!FluentMotion.animatorsEnabled()) return;
        try {
            View decor = activity.getWindow().getDecorView();
            int w = decor.getWidth();
            int h = decor.getHeight();
            if (w <= 0 || h <= 0 || w > 4096 || h > 4096) return;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            decor.draw(canvas);
            pendingTransitionSnapshot = bmp;
            pendingSnapshotTimestampMs = SystemClock.uptimeMillis();
        } catch (Throwable ignored) {
            clearPendingSnapshot();
        }
    }

    /**
     * Attaches and smoothly fades out the pre-theme-switch snapshot overlay on top of the
     * newly recreated Activity so Light <-> Dark <-> OLED transitions dissolve cleanly.
     */
    @SuppressWarnings("deprecation")
    public static void consumeAndFadeTransitionOverlay(@NonNull Activity activity) {
        Bitmap snapshot = pendingTransitionSnapshot;
        if (snapshot == null) return;
        pendingTransitionSnapshot = null;

        if (snapshot.isRecycled() || SystemClock.uptimeMillis() - pendingSnapshotTimestampMs > SNAPSHOT_TTL_MS) {
            if (!snapshot.isRecycled()) snapshot.recycle();
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overridePendingTransition(0, 0);
        }

        View decorView = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (!(decorView instanceof ViewGroup)) {
            snapshot.recycle();
            return;
        }
        ViewGroup decor = (ViewGroup) decorView;

        ImageView overlay = new ImageView(activity);
        overlay.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));
        overlay.setScaleType(ImageView.ScaleType.FIT_XY);
        overlay.setImageBitmap(snapshot);
        overlay.setClickable(false);
        overlay.setFocusable(false);
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        overlay.setElevation(1000f);
        overlay.setAlpha(1f);

        Runnable cleanup = () -> {
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
            overlay.setImageDrawable(null);
            if (!snapshot.isRecycled()) {
                snapshot.recycle();
            }
        };

        overlay.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View v) {
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View v) {
                overlay.animate().cancel();
                overlay.setImageDrawable(null);
                if (!snapshot.isRecycled()) {
                    snapshot.recycle();
                }
            }
        });

        decor.addView(overlay);
        overlay.post(() -> overlay.animate()
            .alpha(0f)
            .setDuration(CROSS_DISSOLVE_MS)
            .setInterpolator(new FastOutSlowInInterpolator())
            .withEndAction(cleanup)
            .start());
    }

    private static void clearPendingSnapshot() {
        if (pendingTransitionSnapshot != null) {
            if (!pendingTransitionSnapshot.isRecycled()) {
                pendingTransitionSnapshot.recycle();
            }
            pendingTransitionSnapshot = null;
        }
    }

    public static void applyNightMode(@NonNull Context context, @NonNull String themeValue) {
        String[] availableThemes = context.getResources().getStringArray(R.array.theme_data);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            UiModeManager uim = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
            if (uim != null) {
                int mode = themeValue.equals(availableThemes[0])
                    ? UiModeManager.MODE_NIGHT_NO
                    : UiModeManager.MODE_NIGHT_YES;
                uim.setApplicationNightMode(mode);
            }
        } else {
            CrashApplication.setDarkLightTheme(themeValue, context);
        }
    }

    /**
     * Creates a Monet-harmonized diagonal gradient drawable (primary -> tertiary/blended accent)
     * with a crisp 1dp translucent highlight stroke for focal controls (center Random & floating Search).
     */
    @NonNull
    public static GradientDrawable createMonetGradientDrawable(
        @NonNull Context context,
        float cornerRadiusPx,
        boolean circular
    ) {
        int primary = resolveColor(context, androidx.appcompat.R.attr.colorPrimary,
            context.getColor(R.color.colorPrimary));
        int tertiary = resolveColor(context, com.google.android.material.R.attr.colorTertiary,
            context.getColor(R.color.meta_tertiary));

        // Harmonize stops so they never look garish even with high-contrast wallpapers
        int startColor = primary;
        int endColor = ColorUtils.blendARGB(primary, tertiary, 0.58f);
        if (startColor == endColor) {
            endColor = ColorUtils.blendARGB(primary,
                isDarkThemeActive(context) ? Color.WHITE : Color.BLACK, 0.18f);
        }

        GradientDrawable gd = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{startColor, endColor}
        );
        gd.setShape(circular ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
        if (!circular) {
            gd.setCornerRadius(cornerRadiusPx);
        }
        int strokePx = Math.max(1, Math.round(context.getResources().getDisplayMetrics().density));
        int strokeColor = isDarkThemeActive(context)
            ? ColorUtils.setAlphaComponent(Color.WHITE, 56)
            : ColorUtils.setAlphaComponent(Color.WHITE, 96);
        gd.setStroke(strokePx, strokeColor);
        return gd;
    }

    public static int dp(@NonNull Context context, float dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    /**
     * Tightly computes RecyclerView bottom padding from the exact overlapping bottom chrome
     * (bottom nav bar + PageSwitcher when visible) plus a small breathing margin, eliminating
     * dead blank space at the end of gallery feeds.
     */
    public static void updateFeedBottomPadding(
        @Nullable androidx.recyclerview.widget.RecyclerView recycler,
        @Nullable View pageSwitcher,
        boolean hasBottomBar
    ) {
        if (recycler == null) return;
        Context ctx = recycler.getContext();
        boolean switcherVisible = pageSwitcher != null && pageSwitcher.getVisibility() == View.VISIBLE;
        int bottomDp;
        if (hasBottomBar) {
            // Bottom bar = 58dp; PageSwitcher = 44dp at 68dp bottom margin (top edge 112dp)
            bottomDp = switcherVisible ? 124 : 72;
        } else {
            // Sub-screen without bottom bar; PageSwitcher = 44dp at 12dp bottom margin (top edge 56dp)
            bottomDp = switcherVisible ? 68 : 16;
        }
        recycler.setPadding(
            recycler.getPaddingLeft(),
            recycler.getPaddingTop(),
            recycler.getPaddingRight(),
            dp(ctx, bottomDp)
        );
    }
}
