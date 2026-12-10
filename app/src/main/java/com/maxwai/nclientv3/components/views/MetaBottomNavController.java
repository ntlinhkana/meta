package com.maxwai.nclientv3.components.views;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.ImageViewCompat;

import com.maxwai.nclientv3.GalleryActivity;
import com.maxwai.nclientv3.MainActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.SearchActivity;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;

/**
 * Stationary Fluent UI + Monet bottom navigation bar controller for the
 * Single-Activity Fragment Host in MainActivity.
 *
 * Switching tabs updates the active pill/icon in-place with smooth Fluent motion
 * and NEVER launches separate Activity windows.
 */
public final class MetaBottomNavController {

    public enum Tab {
        HOME,
        FAVORITE,
        DOWNLOADED,
        SETTINGS
    }

    public interface OnTabSelectListener {
        void onTabSelected(@NonNull Tab tab);

        void onTabReselected(@NonNull Tab tab);

        default void onSearchClicked(@NonNull Tab activeTab) {
        }
    }

    private final Activity activity;
    private final View root;
    private final View searchFab;
    private final OnTabSelectListener listener;
    private Tab currentTab;

    private MetaBottomNavController(
        @NonNull Activity activity,
        @NonNull View root,
        @NonNull Tab initialTab,
        @NonNull OnTabSelectListener listener
    ) {
        this.activity = activity;
        this.root = root;
        this.searchFab = root.findViewById(R.id.meta_search_fab);
        this.currentTab = initialTab;
        this.listener = listener;
        setupFocalButtons();
        bindClickListeners();
        renderActiveState(initialTab, false);
    }

    @Nullable
    public static MetaBottomNavController attachHost(
        @NonNull Activity activity,
        @NonNull Tab initialTab,
        @NonNull OnTabSelectListener listener
    ) {
        View root = activity.findViewById(R.id.meta_bottom_dock_root);
        if (root == null) return null;
        return new MetaBottomNavController(activity, root, initialTab, listener);
    }

    /**
     * Convenience helper for standalone deep-link Activities (if opened directly):
     * routes bottom-bar taps cleanly into MainActivity's Single-Activity Fragment Host.
     */
    public static void attach(
        @NonNull Activity activity,
        @NonNull Tab activeTab,
        boolean showSearchFab,
        @Nullable Runnable onReselectCurrent
    ) {
        attachHost(activity, activeTab, new OnTabSelectListener() {
            @Override
            public void onTabSelected(@NonNull Tab tab) {
                navigateTo(activity, tab);
            }

            @Override
            public void onTabReselected(@NonNull Tab tab) {
                if (onReselectCurrent != null) onReselectCurrent.run();
            }

            @Override
            public void onSearchClicked(@NonNull Tab tab) {
                activity.startActivity(new Intent(activity, SearchActivity.class));
                FluentMotion.applyChildOpenTransition(activity);
            }
        });
        View fab = activity.findViewById(R.id.meta_search_fab);
        FluentMotion.animateFabVisibility(fab, showSearchFab, false);
    }

    public static void navigateTo(@NonNull Activity activity, @NonNull Tab destination) {
        Intent intent = new Intent(activity, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(MainActivity.EXTRA_INITIAL_TAB, destination.ordinal());
        activity.startActivity(intent);
        activity.finish();
    }

    public void setActiveTab(@NonNull Tab tab, boolean animate) {
        this.currentTab = tab;
        renderActiveState(tab, animate);
    }

    private void setupFocalButtons() {
        int onAccentColor = ThemeHelper.resolveColor(activity,
            com.google.android.material.R.attr.colorOnPrimary, activity.getColor(R.color.meta_on_primary));

        View randomFab = root.findViewById(R.id.meta_random_fab);
        ImageView randomIcon = root.findViewById(R.id.meta_random_fab_icon);
        if (randomFab != null) {
            randomFab.setBackground(ThemeHelper.createMonetGradientDrawable(activity, 0f, true));
            if (randomIcon != null) {
                ImageViewCompat.setImageTintList(randomIcon, ColorStateList.valueOf(onAccentColor));
            }
            FluentMotion.attachPressScale(randomFab, 0.93f);
            randomFab.setOnClickListener(v -> {
                activity.startActivity(GalleryActivity.createRandomIntent(activity));
                FluentMotion.applyGalleryOpenTransition(activity);
            });
        }

        ImageView searchIcon = root.findViewById(R.id.meta_search_fab_icon);
        if (searchFab != null) {
            searchFab.setBackground(ThemeHelper.createMonetGradientDrawable(
                activity, ThemeHelper.dp(activity, 16), false));
            if (searchIcon != null) {
                ImageViewCompat.setImageTintList(searchIcon, ColorStateList.valueOf(onAccentColor));
            }
            FluentMotion.attachPressScale(searchFab, 0.93f);
            searchFab.setOnClickListener(v -> listener.onSearchClicked(currentTab));
        }
    }

    private void bindClickListeners() {
        bindTabClick(Tab.HOME, R.id.meta_nav_home);
        bindTabClick(Tab.FAVORITE, R.id.meta_nav_favorite);
        bindTabClick(Tab.DOWNLOADED, R.id.meta_nav_downloaded);
        bindTabClick(Tab.SETTINGS, R.id.meta_nav_settings);
    }

    private void bindTabClick(@NonNull Tab tab, int containerId) {
        View container = root.findViewById(containerId);
        if (container == null) return;
        FluentMotion.attachPressScale(container, 0.95f);
        container.setOnClickListener(v -> {
            if (tab == currentTab) {
                listener.onTabReselected(tab);
                return;
            }
            if (tab == Tab.DOWNLOADED && !Global.hasStoragePermission(activity)) {
                activity.requestPermissions(new String[]{
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }, 1);
                return;
            }
            currentTab = tab;
            renderActiveState(tab, true);
            listener.onTabSelected(tab);
        });
    }

    private void renderActiveState(@NonNull Tab activeTab, boolean animate) {
        int accentColor = ThemeHelper.resolveColor(activity,
            androidx.appcompat.R.attr.colorPrimary, activity.getColor(R.color.colorPrimary));
        int inactiveColor = ThemeHelper.resolveColor(activity,
            R.attr.metaIconMuted, activity.getColor(R.color.meta_icon_muted));

        styleTab(Tab.HOME, activeTab, R.id.meta_nav_home_pill, R.id.meta_nav_home_icon, R.id.meta_nav_home_label,
            accentColor, inactiveColor, animate);
        styleTab(Tab.FAVORITE, activeTab, R.id.meta_nav_favorite_pill, R.id.meta_nav_favorite_icon, R.id.meta_nav_favorite_label,
            accentColor, inactiveColor, animate);
        styleTab(Tab.DOWNLOADED, activeTab, R.id.meta_nav_downloaded_pill, R.id.meta_nav_downloaded_icon, R.id.meta_nav_downloaded_label,
            accentColor, inactiveColor, animate);
        styleTab(Tab.SETTINGS, activeTab, R.id.meta_nav_settings_pill, R.id.meta_nav_settings_icon, R.id.meta_nav_settings_label,
            accentColor, inactiveColor, animate);

        if (searchFab != null) {
            if (searchFab.getVisibility() != View.VISIBLE) {
                FluentMotion.animateFabVisibility(searchFab, true, animate);
            }
            searchFab.setContentDescription(activity.getString(searchDescriptionForTab(activeTab)));
        }
    }

    private static int searchDescriptionForTab(@NonNull Tab tab) {
        switch (tab) {
            case FAVORITE:
                return R.string.meta_search_fab_favorite;
            case DOWNLOADED:
                return R.string.meta_search_fab_downloaded;
            case SETTINGS:
                return R.string.meta_search_fab_settings;
            case HOME:
            default:
                return R.string.meta_search_fab_home;
        }
    }

    private void styleTab(
        @NonNull Tab tab,
        @NonNull Tab activeTab,
        int pillId,
        int iconId,
        int labelId,
        int accentColor,
        int inactiveColor,
        boolean animate
    ) {
        View pill = root.findViewById(pillId);
        ImageView icon = root.findViewById(iconId);
        TextView label = root.findViewById(labelId);
        if (icon == null || label == null) return;

        boolean selected = tab == activeTab;
        int tint = selected ? accentColor : inactiveColor;
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(tint));
        label.setTextColor(tint);
        label.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);

        if (tab == Tab.FAVORITE) {
            icon.setImageResource(selected ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
        }

        if (pill != null) {
            if (selected) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(ThemeHelper.dp(activity, 13));
                bg.setColor(ColorUtils.setAlphaComponent(accentColor,
                    ThemeHelper.isDarkThemeActive(activity) ? 46 : 32));
                pill.setBackground(bg);
                FluentMotion.animateTabSelected(pill, icon, animate);
            } else {
                pill.animate().cancel();
                pill.setBackground(null);
                pill.setAlpha(1f);
                pill.setScaleX(1f);
                pill.setScaleY(1f);
            }
        }
    }
}
