package com.maxwai.nclientv3.components.fragments;

import android.annotation.SuppressLint;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.ColorUtils;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.snackbar.Snackbar;
import com.maxwai.nclientv3.MainActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.adapters.ListAdapter;
import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.enums.SortType;
import com.maxwai.nclientv3.components.activities.BaseActivity;
import com.maxwai.nclientv3.components.viewmodel.MainHostViewModel;
import com.maxwai.nclientv3.components.views.PageSwitcher;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Primary Home Feed Tab Fragment hosted inside MainActivity's Single-Activity shell.
 *
 * Preserves loaded feed galleries, active sort, pagination, and scroll position in
 * MainHostViewModel so Dark/Light/OLED toggles and tab switches NEVER re-fetch from network.
 */
public class HomeTabFragment extends Fragment {
    private MainHostViewModel viewModel;
    private Toolbar toolbar;
    private HorizontalScrollView sortStrip;
    private LinearLayout sortChipContainer;
    private final Map<SortType, TextView> sortChipViews = new EnumMap<>(SortType.class);
    private SwipeRefreshLayout refresher;
    private RecyclerView recycler;
    private PageSwitcher pageSwitcher;
    private View masterLayout;
    private ListAdapter adapter;
    private InspectorV3 inspector;
    private Snackbar snackbar;
    private boolean inspecting = false;
    private SortType activeSort = SortType.RECENT_ALL_TIME;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_home_tab, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(MainHostViewModel.class);

        toolbar = view.findViewById(R.id.toolbar);
        sortStrip = view.findViewById(R.id.meta_sort_strip);
        sortChipContainer = view.findViewById(R.id.meta_sort_chip_container);
        refresher = view.findViewById(R.id.refresher);
        recycler = view.findViewById(R.id.recycler);
        pageSwitcher = view.findViewById(R.id.page_switcher);
        masterLayout = view.findViewById(R.id.master_layout);

        setupToolbar();
        setupRecycler();
        setupPageSwitcher();

        refresher.setOnRefreshListener(() -> loadFromNetwork(1, true));

        if (viewModel.getHomeSortType() != null) {
            activeSort = viewModel.getHomeSortType();
        } else {
            activeSort = Global.getDefaultSortType();
            viewModel.setHomeSortType(activeSort);
        }
        Global.updateSortType(requireContext(), activeSort);

        buildSortChips();

        boolean dirty = Global.consumeHomeSettingsDirty();
        boolean defaultSortChanged = Global.consumeDefaultSortChanged();
        if (dirty && defaultSortChanged) {
            activeSort = Global.getDefaultSortType();
            viewModel.setHomeSortType(activeSort);
            Global.updateSortType(requireContext(), activeSort);
            updateSortChipStyles(false);
        }

        if (viewModel.isHomeLoaded() && !dirty) {
            restoreFeedFromMemory();
        } else {
            loadFromNetwork(1, true);
        }
    }

    private void setupToolbar() {
        toolbar.setTitle(R.string.app_name);
        toolbar.getMenu().clear();
        toolbar.inflateMenu(R.menu.meta_home);

        Menu menu = toolbar.getMenu();
        MenuItem tagItem = menu.findItem(R.id.tag_manager);
        if (tagItem != null) tagItem.setVisible(false);

        MenuItem themeItem = menu.findItem(R.id.meta_action_theme);
        if (themeItem != null) {
            themeItem.setIcon(ThemeHelper.isDarkThemeActive(requireContext())
                ? R.drawable.ic_meta_sun
                : R.drawable.ic_meta_moon);
        }
        Utility.tintMenu(requireContext(), menu);

        toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.meta_action_theme) {
                saveScrollPosition();
                if (inspector != null) {
                    inspector.cancel();
                }
                viewModel.invalidateHomeRequests();
                ThemeHelper.toggleDarkLightMode(requireActivity());
                return true;
            } else if (id == R.id.meta_action_refresh) {
                loadFromNetwork(1, true);
                return true;
            }
            return false;
        });
    }

    private void setupRecycler() {
        BaseActivity hostActivity = (BaseActivity) requireActivity();
        adapter = new ListAdapter(hostActivity);
        recycler.setAdapter(adapter);
        applyLayoutManager(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        Global.applyFastScroller(recycler);

        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (inspecting || !Global.isInfiniteScrollMain() || refresher.isRefreshing()) return;
                if (inspector == null) return;
                CustomGridLayoutManager manager = (CustomGridLayoutManager) recycler.getLayoutManager();
                if (manager == null) return;
                if (!pageSwitcher.lastPageReached() && lastGalleryReached(manager)) {
                    inspecting = true;
                    int nextPage = viewModel.getHomePage() + 1;
                    int gen = viewModel.nextHomeRequestGeneration();
                    inspector = InspectorV3.basicInspector(
                        requireContext(), nextPage, createInspectorResponse(gen, false, nextPage));
                    inspector.start();
                }
            }
        });
    }

    private void setupPageSwitcher() {
        if (pageSwitcher.getLayoutParams() instanceof androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) {
            androidx.constraintlayout.widget.ConstraintLayout.LayoutParams lp =
                (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) pageSwitcher.getLayoutParams();
            lp.bottomMargin = ThemeHelper.dp(requireContext(), 72);
            lp.setMarginStart(ThemeHelper.dp(requireContext(), 10));
            lp.setMarginEnd(ThemeHelper.dp(requireContext(), 74));
            pageSwitcher.setLayoutParams(lp);
        }
        pageSwitcher.setOnVisibilityChangedListener(() ->
            ThemeHelper.updateFeedBottomPadding(recycler, pageSwitcher, true));
        ThemeHelper.updateFeedBottomPadding(recycler, pageSwitcher, true);
        pageSwitcher.setChanger(new PageSwitcher.DefaultPageChanger() {
            @Override
            public void pageChanged() {
                loadFromNetwork(pageSwitcher.getActualPage(), true);
            }
        });
    }

    private void buildSortChips() {
        sortChipContainer.removeAllViews();
        sortChipViews.clear();
        int padH = ThemeHelper.dp(requireContext(), 13);
        int height = ThemeHelper.dp(requireContext(), 32);
        int gap = ThemeHelper.dp(requireContext(), 7);

        SortType[] ordered = SortType.values();
        for (int i = 0; i < ordered.length; i++) {
            final SortType sort = ordered[i];
            TextView chip = new TextView(requireContext());
            chip.setText(getString(sort.getNameId()));
            chip.setTextSize(12.2f);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(padH, 0, padH, 0);
            chip.setSingleLine(true);
            chip.setClickable(true);
            chip.setFocusable(true);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, height);
            if (i < ordered.length - 1) lp.setMarginEnd(gap);
            chip.setLayoutParams(lp);

            FluentMotion.attachPressScale(chip, 0.95f);
            chip.setOnClickListener(v -> onSortChipSelected(sort));
            sortChipContainer.addView(chip);
            sortChipViews.put(sort, chip);
        }
        updateSortChipStyles(false);
    }

    private void onSortChipSelected(@NonNull SortType sort) {
        if (sort == activeSort) {
            scrollToTop();
            return;
        }
        activeSort = sort;
        viewModel.setHomeSortType(sort);
        Global.updateSortType(requireContext(), sort);
        updateSortChipStyles(true);
        loadFromNetwork(1, true);
    }

    private void updateSortChipStyles(boolean scrollSelected) {
        if (!isAdded()) return;
        int accent = ThemeHelper.resolveColor(requireContext(),
            androidx.appcompat.R.attr.colorPrimary, requireContext().getColor(R.color.colorPrimary));
        int surface = ThemeHelper.resolveColor(requireContext(), R.attr.metaSurface, requireContext().getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(requireContext(), R.attr.metaBorder, requireContext().getColor(R.color.meta_border));
        int textSec = ThemeHelper.resolveColor(requireContext(), R.attr.metaTextSecondary, requireContext().getColor(R.color.meta_text_secondary));
        int strokePx = Math.max(1, ThemeHelper.dp(requireContext(), 1));
        float radius = ThemeHelper.dp(requireContext(), 16);
        boolean dark = ThemeHelper.isDarkThemeActive(requireContext());

        for (Map.Entry<SortType, TextView> entry : sortChipViews.entrySet()) {
            boolean selected = entry.getKey() == activeSort;
            TextView tv = entry.getValue();
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(radius);
            if (selected) {
                bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 44 : 30));
                bg.setStroke(strokePx, ColorUtils.setAlphaComponent(accent, dark ? 120 : 96));
                tv.setTextColor(accent);
                tv.setTypeface(null, Typeface.BOLD);
                if (scrollSelected) {
                    FluentMotion.scrollChipIntoCenter(sortStrip, tv);
                }
            } else {
                bg.setColor(surface);
                bg.setStroke(strokePx, border);
                tv.setTextColor(textSec);
                tv.setTypeface(null, Typeface.NORMAL);
            }
            tv.setBackground(bg);
        }
    }

    /**
     * Rebinds cached feed state immediately from MainHostViewModel with ZERO network calls.
     */
    private void restoreFeedFromMemory() {
        List<GenericGallery> cached = viewModel.getHomeGalleries();
        adapter.restartDataset(cached);
        showPageSwitcher(viewModel.getHomePage(), viewModel.getHomePageCount());
        inspector = InspectorV3.basicInspector(requireContext(), viewModel.getHomePage(), null);
        refresher.setRefreshing(false);
        inspecting = false;

        int savedPos = viewModel.getHomeScrollPosition();
        int savedOffset = viewModel.getHomeScrollOffset();
        if (savedPos > 0) {
            recycler.post(() -> {
                CustomGridLayoutManager lm = (CustomGridLayoutManager) recycler.getLayoutManager();
                if (lm != null) lm.scrollToPositionWithOffset(savedPos, savedOffset);
            });
        }
        TextView activeChip = sortChipViews.get(activeSort);
        if (activeChip != null) FluentMotion.scrollChipIntoCenter(sortStrip, activeChip);
    }

    private void loadFromNetwork(int page, boolean reset) {
        if (!isAdded()) return;
        if (inspector != null) {
            inspector.cancel();
        }
        Global.updateSortType(requireContext(), activeSort);
        final int requestGen = viewModel.nextHomeRequestGeneration();
        inspector = InspectorV3.basicInspector(
            requireContext(),
            page,
            createInspectorResponse(requestGen, reset, page)
        );
        inspector.start();
    }

    private InspectorV3.InspectorResponse createInspectorResponse(int requestGen, boolean reset, int requestedPage) {
        return new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onStart() {
                if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                    refresher.setRefreshing(true);
                    hideError();
                });
            }

            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                super.onSuccess(galleries);
                if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                int totalPages = inspector != null ? inspector.getPageCount() : 1;
                if (reset) {
                    viewModel.setHomeFeed(galleries, activeSort, requestedPage, totalPages);
                } else {
                    viewModel.appendHomeGalleries(galleries, requestedPage, totalPages);
                }
                requireActivity().runOnUiThread(() -> {
                    if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                    if (adapter != null) adapter.resetStatuses();
                    if (reset) {
                        adapter.restartDataset(galleries);
                        showPageSwitcher(requestedPage, totalPages);
                        recycler.smoothScrollToPosition(0);
                    } else {
                        adapter.addGalleries(galleries);
                    }
                    if (galleries.isEmpty()) {
                        showError(R.string.no_entry_found, null);
                    }
                });
            }

            @Override
            public void onFailure(Exception e) {
                super.onFailure(e);
                if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                if (ThemeHelper.isThemeRecreationWindowActive()) return;
                requireActivity().runOnUiThread(() -> {
                    if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                    if (requireActivity().isChangingConfigurations() || requireActivity().isFinishing()) return;
                    showError(R.string.unable_to_connect_to_the_site, v -> loadFromNetwork(requestedPage, reset));
                });
            }

            @Override
            public void onEnd() {
                if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (requestGen != viewModel.getHomeRequestGeneration() || !isAdded()) return;
                    refresher.setRefreshing(false);
                    inspecting = false;
                });
            }
        };
    }

    @SuppressLint("NotifyDataSetChanged")
    public void onTabShown() {
        if (!isAdded() || viewModel == null) return;
        if (Global.consumeHomeSettingsDirty()) {
            boolean defaultSortChanged = Global.consumeDefaultSortChanged();
            Global.initFromShared(requireContext());
            if (defaultSortChanged) {
                activeSort = Global.getDefaultSortType();
                viewModel.setHomeSortType(activeSort);
                Global.updateSortType(requireContext(), activeSort);
                updateSortChipStyles(true);
            }
            applyLayoutManager(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
            loadFromNetwork(1, true);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isHidden()) {
            onTabShown();
        }
    }

    @Override
    public void onPause() {
        saveScrollPosition();
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        saveScrollPosition();
        if (inspector != null) {
            inspector.cancel();
        }
        if (viewModel != null) {
            viewModel.invalidateHomeRequests();
        }
        hideError();
        super.onDestroyView();
    }

    public void updateOpenedGalleryStatus(int id) {
        if (adapter != null && id != -1) {
            adapter.updateColor(id);
        }
    }

    public void scrollToTop() {
        if (recycler != null) {
            recycler.smoothScrollToPosition(0);
        }
    }

    public void onOrientationChanged(boolean landscape) {
        if (!isAdded() || recycler == null) return;
        applyLayoutManager(landscape);
    }

    private void applyLayoutManager(boolean landscape) {
        int count = landscape ? Global.getColLandMain() : Global.getColPortMain();
        int pos = 0;
        if (recycler.getLayoutManager() instanceof CustomGridLayoutManager) {
            pos = ((CustomGridLayoutManager) recycler.getLayoutManager()).findFirstVisibleItemPosition();
        }
        CustomGridLayoutManager lm = new CustomGridLayoutManager(requireContext(), count);
        recycler.setLayoutManager(lm);
        recycler.setAdapter(adapter);
        if (pos > 0) recycler.scrollToPosition(pos);
    }

    private void saveScrollPosition() {
        if (recycler == null || viewModel == null) return;
        if (recycler.getLayoutManager() instanceof CustomGridLayoutManager) {
            CustomGridLayoutManager lm = (CustomGridLayoutManager) recycler.getLayoutManager();
            int pos = lm.findFirstVisibleItemPosition();
            View first = lm.findViewByPosition(pos);
            int offset = first == null ? 0 : first.getTop();
            if (pos != RecyclerView.NO_POSITION) {
                viewModel.saveHomeScroll(pos, offset);
            }
        }
    }

    private boolean lastGalleryReached(CustomGridLayoutManager manager) {
        return recycler.getAdapter() != null
            && manager.findLastVisibleItemPosition() >= (recycler.getAdapter().getItemCount() - 1 - manager.getSpanCount());
    }

    private void showPageSwitcher(int actualPage, int totalPage) {
        pageSwitcher.syncPages(totalPage, actualPage);
        if (!PageSwitcher.shouldShow(totalPage, Global.isInfiniteScrollMain())) {
            pageSwitcher.setVisibility(View.GONE);
        }
        ThemeHelper.updateFeedBottomPadding(recycler, pageSwitcher, true);
    }

    private void hideError() {
        if (snackbar != null && snackbar.isShown()) {
            snackbar.dismiss();
            snackbar = null;
        }
    }

    private void showError(@StringRes int textRes, @Nullable View.OnClickListener listener) {
        if (masterLayout == null || !isAdded()) return;
        if (listener == null) {
            snackbar = Snackbar.make(masterLayout, textRes, Snackbar.LENGTH_SHORT);
        } else {
            snackbar = Snackbar.make(masterLayout, textRes, Snackbar.LENGTH_INDEFINITE);
            snackbar.setAction(R.string.retry, listener);
        }
        snackbar.show();
    }
}
