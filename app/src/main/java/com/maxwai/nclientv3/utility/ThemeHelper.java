package com.maxwai.nclientv3.utility;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.AttrRes;
import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.DrawableCompat;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.components.activities.CrashApplication;

/**
 * Fluent UI + Android 12+ Monet theme utilities: semantic attribute lookup,
 * single-recreation Dark/Light/OLED switching without double-recreate glitches,
 * and Monet-harmonized gradient drawables for focal controls.
 */
public final class ThemeHelper {
    private static final String PREF_LAST_DARK_THEME = "meta_last_dark_theme";
    private static final long THEME_RECREATION_WINDOW_MS = 2000L;

    private static volatile long themeRecreationUntilMs = 0L;

    private ThemeHelper() {
    }

    public static boolean needsManualRecreate(
        boolean wasDark,
        boolean willBeDark,
        boolean wasBlack,
        boolean willBeBlack
    ) {
        return wasDark == willBeDark && wasBlack != willBeBlack;
    }

    public static void markThemeRecreationWindow() {
        themeRecreationUntilMs = SystemClock.uptimeMillis() + THEME_RECREATION_WINDOW_MS;
    }

    public static boolean isThemeRecreationWindowActive() {
        return SystemClock.uptimeMillis() <= themeRecreationUntilMs;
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
        String current = prefs.getString(themeKey, isDarkThemeActive(activity) ? darkVal : lightVal);
        boolean currentlyDark = !lightVal.equals(current)
            && (isDarkThemeActive(activity) || blackVal.equals(current) || darkVal.equals(current));

        String targetTheme;
        if (currentlyDark) {
            prefs.edit().putString(PREF_LAST_DARK_THEME, blackVal.equals(current) ? blackVal : darkVal).apply();
            targetTheme = lightVal;
        } else {
            targetTheme = prefs.getString(PREF_LAST_DARK_THEME, darkVal);
            if (!darkVal.equals(targetTheme) && !blackVal.equals(targetTheme)) {
                targetTheme = darkVal;
            }
        }

        applyThemeSwitch(activity, targetTheme);
    }

    /**
     * Commits the selected theme and triggers exactly ONE Activity recreation:
     * delegates to Android's native night-mode recreation when Light <-> Dark changes,
     * and calls Activity#recreate() ONLY when staying in night mode (Dark <-> True OLED Black).
     */
    public static void applyThemeSwitch(@NonNull Activity activity, @NonNull String targetTheme) {
        String[] availableThemes = activity.getResources().getStringArray(R.array.theme_data);
        String lightVal = availableThemes[0];
        String blackVal = availableThemes[2];

        boolean wasDark = isDarkThemeActive(activity);
        boolean wasBlack = isOledBlackEnabled(activity);
        boolean willBeDark = !lightVal.equals(targetTheme);
        boolean willBeBlack = blackVal.equals(targetTheme);

        SharedPreferences prefs = activity.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        prefs.edit()
            .putString(activity.getString(R.string.preference_key_theme_select), targetTheme)
            .putBoolean(activity.getString(R.string.preference_key_black_theme), willBeBlack)
            .commit();

        if (wasDark == willBeDark && wasBlack == willBeBlack) {
            return;
        }

        markThemeRecreationWindow();

        if (wasDark != willBeDark) {
            applyNightMode(activity, targetTheme);
        } else if (needsManualRecreate(wasDark, willBeDark, wasBlack, willBeBlack)) {
            activity.recreate();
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
            bottomDp = switcherVisible ? 124 : 72;
        } else {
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
