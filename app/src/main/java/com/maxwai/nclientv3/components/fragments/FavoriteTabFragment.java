package com.maxwai.nclientv3.components.fragments;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.FavoriteActivity;
import com.maxwai.nclientv3.GalleryActivity;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.adapters.FavoriteAdapter;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.async.downloader.DownloadGalleryV2;
import com.maxwai.nclientv3.components.viewmodel.MainHostViewModel;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.components.views.PageSwitcher;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.settings.FavoriteSyncManager;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

/**
 * Unified Favorites Tab Fragment hosted inside MainActivity's Single-Activity shell.
 * Preserves 100% of FavoriteActivity's two-way nhentai sync, contextual inline filtering,
 * sort, download-all, random-favorite, and PageSwitcher behavior with instant zero-window tab switching.
 */
public class FavoriteTabFragment extends Fragment implements FavoriteAdapter.FavoriteHost {
    private MainHostViewModel viewModel;
    private AppBarLayout appBar;
    private Toolbar toolbar;
    private View inlineSearchBar;
    private EditText inlineSearchInput;
    private ImageButton inlineSearchClear;
    private SwipeRefreshLayout refresher;
    private RecyclerView recycler;
    private PageSwitcher pageSwitcher;
    private FluentEmptyStateView emptyStateView;
    private FavoriteAdapter adapter;
    private MenuItem syncItem;
    private boolean sortByTitle = false;
    private boolean syncRunning = false;
    private boolean inlineSearchOpen = false;

    private final FavoriteSyncManager.Listener syncListener = new FavoriteSyncManager.Listener() {
        @Override
        public void onProgress(boolean writing, int completed, int total) {
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded() || toolbar == null) return;
                toolbar.setSubtitle(FavoriteSyncManager.phaseText(requireContext(), writing, completed, total));
            });
        }

        @Override
        public void onComplete(FavoriteSyncManager.Result result) {
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (isAdded()) finishSync(result);
            });
        }

        @Override
        public void onFailure() {
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded()) return;
                resetSyncUi();
                Toast.makeText(requireContext(), R.string.favorite_sync_failed, Toast.LENGTH_LONG).show();
            });
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_list_tab, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(MainHostViewModel.class);
        sortByTitle = viewModel.isFavoriteSortByTitle();

        appBar = view.findViewById(R.id.appbar);
        toolbar = view.findViewById(R.id.toolbar);
        inlineSearchBar = view.findViewById(R.id.meta_inline_search_bar);
        inlineSearchInput = view.findViewById(R.id.meta_inline_search_input);
        inlineSearchClear = view.findViewById(R.id.meta_inline_search_clear);
        refresher = view.findViewById(R.id.refresher);
        recycler = view.findViewById(R.id.recycler);
        pageSwitcher = view.findViewById(R.id.page_switcher);
        emptyStateView = view.findViewById(R.id.meta_list_empty_state);
        if (emptyStateView != null) {
            emptyStateView.configure(
                R.drawable.ic_favorite_border,
                R.string.meta_empty_favorites_title,
                R.string.meta_empty_favorites_sub,
                R.string.favorite_sync_web,
                v -> confirmFavoriteSync()
            );
        }

        setupToolbar();
        setupInlineSearch(view);

        adapter = new FavoriteAdapter(this);
        adapter.setSortByTitle(sortByTitle);
        refresher.setOnRefreshListener(() -> adapter.forceReload());
        applyLayoutManager(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        recycler.setAdapter(adapter);
        Global.applyFastScroller(recycler);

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

        int savedPage = viewModel.getFavoritePage();
        String savedQuery = viewModel.getFavoriteQuery();
        pageSwitcher.syncPages(Math.max(1, calculatePages(savedQuery)), savedPage);
        pageSwitcher.setChanger(new PageSwitcher.DefaultPageChanger() {
            @Override
            public void pageChanged() {
                viewModel.setFavoritePage(pageSwitcher.getActualPage());
                if (adapter != null) {
                    adapter.changePage();
                    recycler.scrollToPosition(0);
                }
            }
        });

        if (savedQuery != null && !savedQuery.isEmpty()) {
            inlineSearchOpen = true;
            inlineSearchBar.setVisibility(View.VISIBLE);
            inlineSearchInput.setText(savedQuery);
            inlineSearchInput.setSelection(savedQuery.length());
            inlineSearchClear.setVisibility(View.VISIBLE);
        }

        FavoriteSyncManager.addListener(syncListener);
        if (FavoriteSyncManager.isRunning()) syncRunning = true;

        reloadFavorites();
    }

    private void setupToolbar() {
        toolbar.setTitle(R.string.favorites_title);
        toolbar.getMenu().clear();
        toolbar.inflateMenu(R.menu.main);
        Menu menu = toolbar.getMenu();
        menu.findItem(R.id.download_page).setVisible(true);
        MenuItem sortItem = menu.findItem(R.id.sort_by_name);
        sortItem.setVisible(true);
        sortItem.setTitle(sortByTitle ? R.string.sort_by_latest : R.string.sort_by_title);
        menu.findItem(R.id.by_popular).setVisible(false);
        menu.findItem(R.id.only_language).setVisible(false);
        menu.findItem(R.id.add_bookmark).setVisible(false);
        menu.findItem(R.id.open_browser).setVisible(false);
        menu.findItem(R.id.search).setVisible(false);

        syncItem = menu.findItem(R.id.sync_favorites);
        syncItem.setVisible(true);
        syncItem.setEnabled(!syncRunning && !FavoriteSyncManager.isRunning());
        MenuItem randomItem = menu.findItem(R.id.random_favorite);
        randomItem.setVisible(true);
        randomItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);

        Utility.tintMenu(requireContext(), menu);
        toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.sync_favorites) {
                confirmFavoriteSync();
                return true;
            } else if (id == R.id.download_page) {
                if (adapter != null) showDialogDownloadAll();
                return true;
            } else if (id == R.id.sort_by_name) {
                sortByTitle = !sortByTitle;
                viewModel.setFavoriteSortByTitle(sortByTitle);
                adapter.setSortByTitle(sortByTitle);
                item.setTitle(sortByTitle ? R.string.sort_by_latest : R.string.sort_by_title);
                return true;
            } else if (id == R.id.random_favorite) {
                startActivity(GalleryActivity.createRandomFavoriteIntent(requireContext()));
                FluentMotion.applyGalleryOpenTransition(requireActivity());
                return true;
            }
            return false;
        });
    }

    private void setupInlineSearch(@NonNull View root) {
        inlineSearchInput.setHint(R.string.meta_inline_search_favorites_hint);
        View closeBtn = root.findViewById(R.id.meta_inline_search_close);
        FluentMotion.attachPressScale(closeBtn, 0.94f);
        FluentMotion.attachPressScale(inlineSearchClear, 0.90f);

        inlineSearchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String text = s == null ? "" : s.toString();
                inlineSearchClear.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                viewModel.setFavoriteQuery(text);
                if (pageSwitcher != null) {
                    pageSwitcher.setTotalPage(calculatePages(text));
                }
                if (adapter != null) {
                    adapter.getFilter().filter(text);
                }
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

        inlineSearchClear.setOnClickListener(v -> {
            inlineSearchInput.setText("");
            inlineSearchInput.requestFocus();
        });

        closeBtn.setOnClickListener(v -> closeInlineSearch(true));
    }

    public void toggleInlineSearch() {
        if (!isAdded() || inlineSearchBar == null) return;
        if (inlineSearchOpen) {
            closeInlineSearch(true);
        } else {
            openInlineSearch();
        }
    }

    private void openInlineSearch() {
        if (!isAdded() || inlineSearchBar == null) return;
        inlineSearchOpen = true;
        animateSearchBarTransition();
        inlineSearchBar.setVisibility(View.VISIBLE);
        inlineSearchInput.requestFocus();
        inlineSearchInput.post(this::showKeyboard);
    }

    private void closeInlineSearch(boolean clearQuery) {
        if (!isAdded() || inlineSearchBar == null) return;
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
        if (!isAdded() || inlineSearchInput == null) return;
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(inlineSearchInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        if (!isAdded() || inlineSearchInput == null) return;
        inlineSearchInput.clearFocus();
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(inlineSearchInput.getWindowToken(), 0);
        }
    }

    public boolean handleBackPressed() {
        if (inlineSearchOpen) {
            closeInlineSearch(true);
            return true;
        }
        return false;
    }

    public void onTabHidden() {
        hideKeyboard();
    }

    public void onTabShown() {
        if (!isAdded()) return;
        reloadFavorites();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isHidden()) reloadFavorites();
    }

    private void reloadFavorites() {
        if (!isAdded() || adapter == null) return;
        String query = inlineSearchInput == null
            ? viewModel.getFavoriteQuery()
            : inlineSearchInput.getText().toString();
        pageSwitcher.setTotalPage(calculatePages(query));
        adapter.forceReload();
    }

    private int calculatePages(@Nullable String text) {
        int perPage = FavoriteActivity.getEntryPerPage();
        int totalEntries = Queries.FavoriteTable.countFavorite(text);
        int div = totalEntries / perPage;
        int mod = totalEntries % perPage;
        return Math.max(1, div + (mod == 0 ? 0 : 1));
    }

    private void confirmFavoriteSync() {
        FluentDialogs.showConfirmSheet(
            requireContext(),
            R.drawable.ic_sync,
            R.string.favorite_sync_web,
            getString(R.string.favorite_sync_web_message),
            null,
            R.string.favorite_sync_confirm,
            false,
            this::syncFavorites
        );
    }

    private void syncFavorites() {
        if (!Login.canAccessAuthenticatedApi(requireContext())) {
            Toast.makeText(requireContext(), R.string.favorite_sync_login_required, Toast.LENGTH_LONG).show();
            return;
        }
        if (syncRunning || FavoriteSyncManager.isRunning()) {
            showSyncProgressDialog();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            requireActivity().requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        syncRunning = true;
        if (syncItem != null) syncItem.setEnabled(false);
        refresher.setRefreshing(true);
        if (!FavoriteSyncManager.sync(requireContext())) showSyncProgressDialog();
    }

    private void finishSync(FavoriteSyncManager.Result result) {
        resetSyncUi();
        reloadFavorites();
        Toast.makeText(requireContext(), FavoriteSyncManager.describe(requireContext(), result), Toast.LENGTH_SHORT).show();
    }

    private void showSyncProgressDialog() {
        View content = getLayoutInflater().inflate(R.layout.dialog_sync_progress, null);
        TextView phase = content.findViewById(R.id.phase);
        ProgressBar bar = content.findViewById(R.id.progress);

        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.favorite_sync_notification_title)
            .setView(content)
            .setPositiveButton(R.string.hide, null)
            .show();

        Handler handler = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing() || !isAdded()) return;
                if (!FavoriteSyncManager.isRunning()) {
                    phase.setText(R.string.favorite_sync_finished);
                    bar.setIndeterminate(false);
                    bar.setProgress(bar.getMax());
                    return;
                }
                FavoriteSyncManager.Progress p = FavoriteSyncManager.getProgress();
                phase.setText(FavoriteSyncManager.describeProgress(requireContext()));
                if (p.total > 0) {
                    bar.setIndeterminate(false);
                    bar.setMax(p.total);
                    bar.setProgress(p.completed);
                } else {
                    bar.setIndeterminate(true);
                }
                handler.postDelayed(this, 500);
            }
        };
        dialog.setOnDismissListener(d -> handler.removeCallbacksAndMessages(null));
        tick.run();
    }

    private void resetSyncUi() {
        syncRunning = false;
        if (syncItem != null) syncItem.setEnabled(true);
        if (refresher != null) refresher.setRefreshing(false);
        if (toolbar != null) toolbar.setSubtitle(null);
    }

    private void showDialogDownloadAll() {
        FluentDialogs.showConfirmSheet(
            requireContext(),
            R.drawable.ic_meta_download,
            R.string.download_all_galleries_in_this_page,
            getString(R.string.are_you_sure),
            null,
            R.string.ok,
            false,
            () -> {
                for (Gallery g : adapter.getAllGalleries()) {
                    DownloadGalleryV2.downloadGallery(requireContext(), g);
                }
            }
        );
    }

    @Override
    public void onFavoriteCountUpdated(int visibleCount) {
        if (!isAdded()) return;
        int totalFav = Queries.FavoriteTable.countFavorite();
        if (toolbar != null && !FavoriteSyncManager.isRunning()) {
            toolbar.setSubtitle(totalFav > 0
                ? totalFav + " " + getString(R.string.meta_gallery_action_saved).toLowerCase(java.util.Locale.US)
                : null);
        }
        if (emptyStateView != null) {
            emptyStateView.setVisibleAnimated(visibleCount == 0);
        }
    }

    public void scrollToTop() {
        if (recycler != null) recycler.smoothScrollToPosition(0);
    }

    public void onOrientationChanged(boolean landscape) {
        if (!isAdded() || recycler == null) return;
        applyLayoutManager(landscape);
    }

    private void applyLayoutManager(boolean landscape) {
        int count = landscape ? Global.getColLandFavorite() : Global.getColPortFavorite();
        CustomGridLayoutManager lm = new CustomGridLayoutManager(requireContext(), count);
        recycler.setLayoutManager(lm);
        recycler.setAdapter(adapter);
    }

    @Override
    public void onDestroyView() {
        FavoriteSyncManager.removeListener(syncListener);
        super.onDestroyView();
    }

    @NonNull
    @Override
    public Activity getHostActivity() {
        return requireActivity();
    }

    @Nullable
    @Override
    public SwipeRefreshLayout getHostRefresher() {
        return refresher;
    }

    @Override
    public int getActualPage() {
        return pageSwitcher == null ? 1 : pageSwitcher.getActualPage();
    }
}
