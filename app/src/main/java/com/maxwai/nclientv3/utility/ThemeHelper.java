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

public final class ThemeHelper {
    private static final String PREF_LAST_DARK_THEME = "meta_last_dark_theme";
    private static final long THEME_RECREATION_WINDOW_MS = 2500L;

    private static volatile long themeRecreationUntilMs = 0L;

    public enum ThemeSwitchAction {
        NONE,
        APPLY_NIGHT_MODE,
        MANUAL_RECREATE
    }

    private ThemeHelper() {
    }

    @NonNull
    public static ThemeSwitchAction resolveSwitchAction(
        boolean renderedDark,
        boolean targetDark,
        boolean wasBlackOverlay,
        boolean targetBlackOverlay
    ) {
        if (renderedDark != targetDark) {
            return ThemeSwitchAction.APPLY_NIGHT_MODE;
        }
        if (wasBlackOverlay != targetBlackOverlay) {
            return ThemeSwitchAction.MANUAL_RECREATE;
        }
        return ThemeSwitchAction.NONE;
    }

    @NonNull
    public static String resolveToggleTarget(
        boolean renderedDark,
        boolean renderedBlackOverlay,
        @Nullable String lastDarkTheme,
        @NonNull String lightVal,
        @NonNull String darkVal,
        @NonNull String blackVal
    ) {
        if (renderedDark) {
            return lightVal;
        }
        if (blackVal.equals(lastDarkTheme)) {
            return blackVal;
        }
        return darkVal;
    }

    public static boolean needsManualRecreate(
        boolean wasDark,
        boolean willBeDark,
        boolean wasBlack,
        boolean willBeBlack
    ) {
        return resolveSwitchAction(wasDark, willBeDark, wasBlack, willBeBlack) == ThemeSwitchAction.MANUAL_RECREATE;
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
        String themeKey = context.getString(R.string.preference_key_theme_select);
        String[] available = context.getResources().getStringArray(R.array.theme_data);
        boolean blackFlag = prefs.getBoolean(context.getString(R.string.preference_key_black_theme), false);
        if (!blackFlag) return false;
        if (available.length >= 3) {
            String savedTheme = prefs.getString(themeKey, "");
            if (available[0].equals(savedTheme)) return false;
        }
        return isDarkThemeActive(context);
    }

    @NonNull
    public static String getEffectiveThemeValue(@NonNull Context context) {
        String[] available = context.getResources().getStringArray(R.array.theme_data);
        String lightVal = available[0];
        String darkVal = available[1];
        String blackVal = available[2];
        if (!isDarkThemeActive(context)) {
            return lightVal;
        }
        return isOledBlackEnabled(context) ? blackVal : darkVal;
    }

    public static void syncStartupTheme(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String themeKey = context.getString(R.string.preference_key_theme_select);
        if (!prefs.contains(themeKey)) {
            return;
        }
        String[] available = context.getResources().getStringArray(R.array.theme_data);
        String savedTheme = prefs.getString(themeKey, available[0]);
        if (savedTheme == null || savedTheme.isEmpty()) {
            return;
        }
        boolean isBlack = available.length >= 3 && available[2].equals(savedTheme);
        String blackKey = context.getString(R.string.preference_key_black_theme);
        if (prefs.getBoolean(blackKey, false) != isBlack) {
            prefs.edit().putBoolean(blackKey, isBlack).apply();
        }
        applyNightMode(context, savedTheme);
    }

    public static void tintWithMetaIcon(@NonNull Context context, @Nullable Drawable drawable) {
        if (drawable == null) return;
        int color = resolveColor(context, R.attr.metaIcon, context.getColor(R.color.tint_dark));
        DrawableCompat.setTint(drawable.mutate(), color);
    }

    public static void toggleDarkLightMode(@NonNull Activity activity) {
        SharedPreferences prefs = activity.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String[] themes = activity.getResources().getStringArray(R.array.theme_data);
        String lightVal = themes[0];
        String darkVal = themes[1];
        String blackVal = themes[2];

        boolean renderedDark = isDarkThemeActive(activity);
        boolean renderedBlack = isOledBlackEnabled(activity);
        if (renderedDark) {
            prefs.edit().putString(PREF_LAST_DARK_THEME, renderedBlack ? blackVal : darkVal).commit();
        }
        String lastDark = prefs.getString(PREF_LAST_DARK_THEME, darkVal);
        String targetTheme = resolveToggleTarget(renderedDark, renderedBlack, lastDark, lightVal, darkVal, blackVal);
        applyThemeSwitch(activity, targetTheme);
    }

    public static void applyThemeSwitch(@NonNull Activity activity, @NonNull String targetTheme) {
        String[] availableThemes = activity.getResources().getStringArray(R.array.theme_data);
        String lightVal = availableThemes[0];
        String darkVal = availableThemes[1];
        String blackVal = availableThemes[2];

        boolean renderedDark = isDarkThemeActive(activity);
        boolean renderedBlack = isOledBlackEnabled(activity);
        boolean targetDark = !lightVal.equals(targetTheme);
        boolean targetBlack = blackVal.equals(targetTheme);

        SharedPreferences prefs = activity.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit()
            .putString(activity.getString(R.string.preference_key_theme_select), targetTheme)
            .putBoolean(activity.getString(R.string.preference_key_black_theme), targetBlack);
        if (targetDark) {
            editor.putString(PREF_LAST_DARK_THEME, targetBlack ? blackVal : darkVal);
        }
        editor.commit();

        ThemeSwitchAction action = resolveSwitchAction(renderedDark, targetDark, renderedBlack, targetBlack);
        if (action == ThemeSwitchAction.NONE) {
            return;
        }

        markThemeRecreationWindow();

        if (action == ThemeSwitchAction.APPLY_NIGHT_MODE) {
            applyNightMode(activity, targetTheme);
        } else {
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
            bottomDp = switcherVisible ? 136 : 78;
        } else {
            bottomDp = switcherVisible ? 80 : 20;
        }
        recycler.setPadding(
            recycler.getPaddingLeft(),
            recycler.getPaddingTop(),
            recycler.getPaddingRight(),
            dp(ctx, bottomDp)
        );
    }
}
