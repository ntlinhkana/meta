package com.maxwai.nclientv3;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.maxwai.nclientv3.adapters.TagsAdapter;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.components.widgets.TagTypePage;
import com.maxwai.nclientv3.settings.DefaultDialogs;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.settings.TagV2;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ScrollFabVisibilityController;
import com.maxwai.nclientv3.utility.TagFilterPolicy;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.List;

public class TagFilterActivity extends GeneralActivity {
    static {
        AppCompatDelegate.setCompatVectorFromResourcesEnabled(true);
    }

    private AppBarLayout appBar;
    private TextView subtitleView;
    private View sortButton;
    private ImageView sortIcon;
    private TextView sortLabel;
    private TextView minCountButton;
    private ImageButton resetButton;
    private View inlineSearchBar;
    private EditText inlineSearchInput;
    private ImageButton inlineSearchClear;
    private View searchFab;
    private ViewPager2 mViewPager;
    private ScrollFabVisibilityController fabController;

    private String currentQuery = "";
    private int dataRevision = 0;
    private int acceptedCount = 0;
    private int avoidedCount = 0;
    private boolean countsLoaded = false;
    private boolean inlineSearchOpen = false;
    private boolean tabTapRequested = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tag_filter);

        appBar = findViewById(R.id.appbar);
        subtitleView = findViewById(R.id.meta_tag_subtitle);
        sortButton = findViewById(R.id.meta_tag_sort_btn);
        sortIcon = findViewById(R.id.meta_tag_sort_icon);
        sortLabel = findViewById(R.id.meta_tag_sort_label);
        minCountButton = findViewById(R.id.meta_tag_min_count_btn);
        resetButton = findViewById(R.id.meta_tag_reset_btn);
        inlineSearchBar = findViewById(R.id.meta_tag_search_bar);
        inlineSearchInput = findViewById(R.id.meta_tag_search_input);
        inlineSearchClear = findViewById(R.id.meta_tag_search_clear);
        searchFab = findViewById(R.id.meta_tag_search_fab);

        setupHeaderControls();
        setupInlineSearch();
        setupFloatingSearchFab();
        setupTabsAndPager();
        setupBackNavigation();
        refreshFilterCountsAsync();
    }

    private void setupHeaderControls() {
        ImageButton backBtn = findViewById(R.id.meta_tag_back);
        if (backBtn != null) {
            FluentMotion.attachPressScale(backBtn, 0.90f);
            backBtn.setOnClickListener(v -> finish());
        }
        if (sortButton != null) {
            FluentMotion.attachPressScale(sortButton, 0.94f);
            sortButton.setOnClickListener(v -> {
                TagV2.updateSortByName(this);
                updateSortPill();
                syncActivePage(false);
            });
        }
        if (minCountButton != null) {
            FluentMotion.attachPressScale(minCountButton, 0.94f);
            minCountButton.setOnClickListener(v -> minCountBuild());
        }
        if (resetButton != null) {
            FluentMotion.attachPressScale(resetButton, 0.90f);
            resetButton.setOnClickListener(v -> confirmResetForCurrentTab());
        }
        updateSortPill();
        updateMinCountPill();
    }

    private void setupInlineSearch() {
        View closeBtn = findViewById(R.id.meta_tag_search_close);
        if (closeBtn != null) {
            FluentMotion.attachPressScale(closeBtn, 0.94f);
            closeBtn.setOnClickListener(v -> closeInlineSearch(true));
        }
        if (inlineSearchClear != null) {
            FluentMotion.attachPressScale(inlineSearchClear, 0.90f);
            inlineSearchClear.setOnClickListener(v -> {
                if (inlineSearchInput != null) {
                    inlineSearchInput.setText("");
                    inlineSearchInput.requestFocus();
                }
            });
        }
        if (inlineSearchInput != null) {
            inlineSearchInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    String text = s == null ? "" : s.toString();
                    currentQuery = text;
                    if (inlineSearchClear != null) {
                        inlineSearchClear.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    syncActivePage(true);
                }

                @Override
                public void afterTextChanged(Editable s) {
                }
            });
            inlineSearchInput.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    hideKeyboard();
                    return true;
                }
                return false;
            });
        }
    }

    private void setupFloatingSearchFab() {
        if (searchFab == null) return;
        int onAccent = ThemeHelper.resolveColor(
            this,
            com.google.android.material.R.attr.colorOnPrimary,
            getColor(R.color.meta_on_primary)
        );
        searchFab.setBackground(ThemeHelper.createMonetGradientDrawable(this, ThemeHelper.dp(this, 16), false));
        ImageView fabIcon = findViewById(R.id.meta_tag_search_fab_icon);
        if (fabIcon != null) {
            ImageViewCompat.setImageTintList(fabIcon, ColorStateList.valueOf(onAccent));
        }
        FluentMotion.attachPressScale(searchFab, 0.93f);
        searchFab.setOnClickListener(v -> toggleInlineSearch());
        int threshold = Math.max(ThemeHelper.dp(this, 12), ViewConfiguration.get(this).getScaledTouchSlop());
        fabController = new ScrollFabVisibilityController(threshold);
    }

    private void setupTabsAndPager() {
        TagTypePageAdapter adapter = new TagTypePageAdapter(this);
        mViewPager = findViewById(R.id.container);
        mViewPager.setAdapter(adapter);
        mViewPager.setOffscreenPageLimit(1);

        TabLayout tabLayout = findViewById(R.id.tabs);
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                tabTapRequested = true;
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
                TagTypePage page = getFragment(tab.getPosition());
                if (page != null && page.getRecyclerView() != null) {
                    page.getRecyclerView().smoothScrollToPosition(0);
                }
            }
        });

        mViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                boolean fromTabTap = tabTapRequested;
                tabTapRequested = false;
                updateResetButton(position);
                if (fabController != null) {
                    fabController.forceVisible();
                    animateSearchFab(true);
                }
                TagTypePage page = getFragment(position);
                if (page != null) {
                    page.syncQuery(currentQuery, dataRevision, false);
                    if (fromTabTap) {
                        animatePageReveal(page.getView());
                    }
                }
            }
        });

        boolean smoothScroll = TagFilterPolicy.shouldUseSmoothTabScroll(0, 1);
        new TabLayoutMediator(tabLayout, mViewPager, true, smoothScroll, (tab, position) -> {
            int id = 0;
            switch (position) {
                case 0:
                    id = R.string.applied_filters;
                    break;
                case 1:
                    id = R.string.tags;
                    break;
                case 2:
                    id = R.string.artists;
                    break;
                case 3:
                    id = R.string.characters;
                    break;
                case 4:
                    id = R.string.parodies;
                    break;
                case 5:
                    id = R.string.groups;
                    break;
                case 6:
                    id = R.string.online_tags;
                    break;
            }
            tab.setText(id);
        }).attach();

        int initialPage = getPage();
        mViewPager.setCurrentItem(initialPage, false);
        updateResetButton(initialPage);
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (inlineSearchOpen) {
                    closeInlineSearch(true);
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
    }

    private void animatePageReveal(@Nullable View pageView) {
        if (pageView == null || !FluentMotion.animatorsEnabled()) return;
        pageView.animate().cancel();
        pageView.setAlpha(0.86f);
        pageView.animate()
            .alpha(1f)
            .setDuration(130L)
            .setInterpolator(new FastOutSlowInInterpolator())
            .start();
    }

    public void onActiveListScrolled(int dy) {
        if (fabController == null) return;
        ScrollFabVisibilityController.Action action = fabController.onScrolled(dy);
        if (action == ScrollFabVisibilityController.Action.HIDE) {
            animateSearchFab(false);
        } else if (action == ScrollFabVisibilityController.Action.SHOW) {
            animateSearchFab(true);
        }
    }

    private void animateSearchFab(boolean show) {
        if (searchFab == null) return;
        searchFab.animate().cancel();
        float hideOffset = (searchFab.getHeight() > 0 ? searchFab.getHeight() : ThemeHelper.dp(this, 52))
            + ThemeHelper.dp(this, 24);
        if (!FluentMotion.animatorsEnabled()) {
            searchFab.setTranslationY(show ? 0f : hideOffset);
            searchFab.setScaleX(show ? 1f : 0.85f);
            searchFab.setScaleY(show ? 1f : 0.85f);
            searchFab.setAlpha(show ? 1f : 0f);
            searchFab.setClickable(show);
            searchFab.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
            return;
        }
        FastOutSlowInInterpolator ease = new FastOutSlowInInterpolator();
        if (show) {
            searchFab.setVisibility(View.VISIBLE);
            searchFab.setClickable(true);
            searchFab.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(ease)
                .start();
        } else {
            searchFab.setClickable(false);
            searchFab.animate()
                .translationY(hideOffset)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .alpha(0f)
                .setDuration(160L)
                .setInterpolator(ease)
                .start();
        }
    }

    private void toggleInlineSearch() {
        if (inlineSearchOpen) {
            closeInlineSearch(true);
        } else {
            openInlineSearch();
        }
    }

    private void openInlineSearch() {
        if (inlineSearchBar == null || inlineSearchInput == null) return;
        inlineSearchOpen = true;
        animateSearchBarTransition();
        inlineSearchBar.setVisibility(View.VISIBLE);
        inlineSearchInput.requestFocus();
        inlineSearchInput.post(this::showKeyboard);
    }

    private void closeInlineSearch(boolean clearQuery) {
        if (inlineSearchBar == null) return;
        inlineSearchOpen = false;
        hideKeyboard();
        if (clearQuery && inlineSearchInput != null && inlineSearchInput.getText().length() > 0) {
            inlineSearchInput.setText("");
        }
        animateSearchBarTransition();
        inlineSearchBar.setVisibility(View.GONE);
    }

    private void animateSearchBarTransition() {
        if (appBar == null || !FluentMotion.animatorsEnabled()) return;
        AutoTransition transition = new AutoTransition();
        transition.setDuration(180L);
        transition.setInterpolator(new FastOutSlowInInterpolator());
        TransitionManager.beginDelayedTransition(appBar, transition);
    }

    private void showKeyboard() {
        if (inlineSearchInput == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(inlineSearchInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        if (inlineSearchInput == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(inlineSearchInput.getWindowToken(), 0);
        }
    }

    private void updateSortPill() {
        if (sortButton == null || sortIcon == null || sortLabel == null) return;
        boolean byName = TagV2.isSortedByName();
        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int textPrimary = ThemeHelper.resolveColor(this, R.attr.metaTextPrimary, getColor(R.color.meta_text_primary));
        boolean dark = ThemeHelper.isDarkThemeActive(this);

        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(ThemeHelper.dp(this, 17));
        int strokePx = Math.max(1, ThemeHelper.dp(this, 1));
        if (byName) {
            pill.setColor(ColorUtils.setAlphaComponent(accent, dark ? 40 : 26));
            pill.setStroke(strokePx, ColorUtils.setAlphaComponent(accent, dark ? 118 : 92));
            sortIcon.setImageResource(R.drawable.ic_sort_by_alpha);
            ImageViewCompat.setImageTintList(sortIcon, ColorStateList.valueOf(accent));
            sortLabel.setText(R.string.meta_tag_sort_az);
            sortLabel.setTextColor(accent);
            sortButton.setContentDescription(getString(R.string.sort_by_title));
        } else {
            pill.setColor(surface);
            pill.setStroke(strokePx, border);
            sortIcon.setImageResource(R.drawable.ic_sort);
            ImageViewCompat.setImageTintList(sortIcon, ColorStateList.valueOf(textPrimary));
            sortLabel.setText(R.string.meta_tag_sort_popular);
            sortLabel.setTextColor(textPrimary);
            sortButton.setContentDescription(getString(R.string.sort_by_popular));
        }
        sortButton.setBackground(pill);
    }

    private void updateMinCountPill() {
        if (minCountButton == null) return;
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(ThemeHelper.dp(this, 17));
        pill.setColor(surface);
        pill.setStroke(Math.max(1, ThemeHelper.dp(this, 1)), border);
        minCountButton.setBackground(pill);
        minCountButton.setText(getString(R.string.meta_tag_min_count_chip, TagV2.getMinCount()));
    }

    private void updateResetButton(int position) {
        if (resetButton == null) return;
        if (position == 6) {
            resetButton.setVisibility(View.GONE);
            return;
        }
        resetButton.setVisibility(View.VISIBLE);
        if (position == 0) {
            resetButton.setImageResource(R.drawable.ic_delete);
            resetButton.setContentDescription(getString(R.string.clear_tag_preferences));
        } else {
            resetButton.setImageResource(R.drawable.ic_refresh);
            resetButton.setContentDescription(getString(R.string.meta_tag_refresh_db_title));
        }
    }

    private void refreshFilterCountsAsync() {
        TagsAdapter.submitBackgroundTask(() -> {
            int[] counts = Queries.TagTable.getFilteredStatusCounts();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                acceptedCount = counts[0];
                avoidedCount = counts[1];
                countsLoaded = true;
                updateHeaderSubtitle();
            });
        });
    }

    private void updateHeaderSubtitle() {
        if (subtitleView == null) return;
        if (acceptedCount > 0 || avoidedCount > 0) {
            subtitleView.setText(getString(R.string.meta_onboard_tags_summary, acceptedCount, avoidedCount));
        } else {
            subtitleView.setText(R.string.meta_hub_manage_tags_sub);
        }
    }

    public int onTagStatusMutated(@NonNull TagStatus previousStatus, @NonNull TagStatus nextStatus) {
        if (previousStatus == TagStatus.ACCEPTED && acceptedCount > 0) acceptedCount--;
        else if (previousStatus == TagStatus.AVOIDED && avoidedCount > 0) avoidedCount--;
        if (nextStatus == TagStatus.ACCEPTED) acceptedCount++;
        else if (nextStatus == TagStatus.AVOIDED) avoidedCount++;
        dataRevision++;
        updateHeaderSubtitle();
        return dataRevision;
    }

    public void onOnlineBlacklistMutated() {
        dataRevision++;
        TagTypePage page = getActualFragment();
        if (page != null) {
            page.forceReload(currentQuery, dataRevision);
        }
    }

    public boolean isMaxTagLimitReached() {
        if (!countsLoaded) return false;
        int active = Global.removeAvoidedGalleries() ? (acceptedCount + avoidedCount) : acceptedCount;
        return active >= TagV2.MAXTAGS;
    }

    @NonNull
    public String getCurrentQuery() {
        return currentQuery;
    }

    public int getDataRevision() {
        return dataRevision;
    }

    private void syncActivePage(boolean userTyping) {
        TagTypePage page = getActualFragment();
        if (page != null) {
            page.syncQuery(currentQuery, dataRevision, userTyping);
        }
    }

    @Nullable
    private TagTypePage getActualFragment() {
        return mViewPager == null ? null : getFragment(mViewPager.getCurrentItem());
    }

    @Nullable
    private TagTypePage getFragment(int position) {
        return (TagTypePage) getSupportFragmentManager().findFragmentByTag("f" + position);
    }

    private int getPage() {
        Uri data = getIntent().getData();
        if (data != null) {
            List<String> params = data.getPathSegments();
            for (String x : params) LogUtility.i(x);
            if (!params.isEmpty()) {
                switch (params.get(0)) {
                    case "tags":
                        return 1;
                    case "artists":
                        return 2;
                    case "characters":
                        return 3;
                    case "parodies":
                        return 4;
                    case "groups":
                        return 5;
                }
            }
        }
        return 0;
    }

    private void confirmResetForCurrentTab() {
        int currentPos = mViewPager != null ? mViewPager.getCurrentItem() : 0;
        if (currentPos == 6) return;
        boolean appliedTab = currentPos == 0;
        FluentDialogs.showConfirmSheet(
            this,
            appliedTab ? R.drawable.ic_delete : R.drawable.ic_refresh,
            appliedTab ? R.string.meta_tag_reset_applied_title : R.string.meta_tag_refresh_db_title,
            getString(appliedTab ? R.string.meta_tag_reset_applied_msg : R.string.meta_tag_refresh_db_msg),
            null,
            R.string.yes,
            appliedTab,
            () -> {
                TagTypePage page = getActualFragment();
                if (page != null) {
                    page.reset(currentQuery, () -> {
                        if (appliedTab) {
                            acceptedCount = 0;
                            avoidedCount = 0;
                            dataRevision++;
                            updateHeaderSubtitle();
                        }
                        page.forceReload(currentQuery, dataRevision);
                    });
                }
            }
        );
    }

    private void minCountBuild() {
        int min = TagV2.getMinCount();
        DefaultDialogs.Builder builder = new DefaultDialogs.Builder(this);
        builder.setActual(min).setMax(100).setMin(2);
        builder.setYesbtn(R.string.ok).setNobtn(R.string.cancel);
        builder.setTitle(R.string.set_minimum_count).setDialogs(new DefaultDialogs.CustomDialogResults() {
            @Override
            public void positive(int actual) {
                LogUtility.d("ACTUAL: " + actual);
                TagV2.updateMinCount(TagFilterActivity.this, actual);
                updateMinCountPill();
                syncActivePage(false);
            }
        });
        DefaultDialogs.pageChangerDialog(builder);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            changeLayout(true);
        } else if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
            changeLayout(false);
        }
    }

    private void changeLayout(boolean landscape) {
        final int count = landscape ? 4 : 2;
        int totalTabs = Login.isLogged() ? 7 : 6;
        for (int i = 0; i < totalTabs; i++) {
            TagTypePage page = getFragment(i);
            if (page == null) continue;
            RecyclerView recycler = page.getRecyclerView();
            if (recycler != null) {
                recycler.setLayoutManager(new CustomGridLayoutManager(this, count));
            }
        }
    }

    static class TagTypePageAdapter extends FragmentStateAdapter {

        TagTypePageAdapter(TagFilterActivity activity) {
            super(activity.getSupportFragmentManager(), activity.getLifecycle());
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            return TagTypePage.newInstance(position);
        }

        @Override
        public int getItemCount() {
            return Login.isLogged() ? 7 : 6;
        }
    }
}
