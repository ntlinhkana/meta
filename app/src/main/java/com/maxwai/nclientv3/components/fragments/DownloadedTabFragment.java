package com.maxwai.nclientv3.components.fragments;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.ColorUtils;
import androidx.fragment.app.Fragment;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.adapters.LocalAdapter;
import com.maxwai.nclientv3.api.local.FakeInspector;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.api.local.LocalSortType;
import com.maxwai.nclientv3.async.converters.CreatePdfOrZip;
import com.maxwai.nclientv3.async.downloader.GalleryDownloaderV2;
import com.maxwai.nclientv3.components.classes.MultichoiceAdapter;
import com.maxwai.nclientv3.components.viewmodel.MainHostViewModel;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/**
 * Downloaded Library & Active Download Queue Tab Fragment hosted inside MainActivity.
 * Preserves 100% legacy NClientV3/Download/ compatibility, multichoice delete/PDF/ZIP export,
 * pause/resume queue cards, local sorting, contextual inline search, and folder switching.
 */
public class DownloadedTabFragment extends Fragment implements LocalAdapter.LocalHost {
    private MainHostViewModel viewModel;
    private AppBarLayout appBar;
    private Toolbar toolbar;
    private View inlineSearchBar;
    private EditText inlineSearchInput;
    private ImageButton inlineSearchClear;
    private SwipeRefreshLayout refresher;
    private RecyclerView recycler;
    private View pillStrip;
    private LinearLayout pillContainer;
    private FluentEmptyStateView emptyStateView;
    private LocalAdapter adapter;
    private Menu optionMenu;
    private int colCount;
    private int idGalleryPosition = -1;
    private int totalSavedCount = 0;
    private File folder;
    private boolean inlineSearchOpen = false;

    private final MultichoiceAdapter.MultichoiceListener multichoiceListener = new MultichoiceAdapter.DefaultMultichoiceListener() {
        @Override
        public void choiceChanged() {
            setMenuVisibility(optionMenu);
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
        folder = Global.MAINFOLDER;

        appBar = view.findViewById(R.id.appbar);
        toolbar = view.findViewById(R.id.toolbar);
        inlineSearchBar = view.findViewById(R.id.meta_inline_search_bar);
        inlineSearchInput = view.findViewById(R.id.meta_inline_search_input);
        inlineSearchClear = view.findViewById(R.id.meta_inline_search_clear);
        refresher = view.findViewById(R.id.refresher);
        recycler = view.findViewById(R.id.recycler);
        pillStrip = view.findViewById(R.id.meta_list_pill_strip);
        pillContainer = view.findViewById(R.id.meta_list_pill_container);
        emptyStateView = view.findViewById(R.id.meta_list_empty_state);
        if (emptyStateView != null) {
            emptyStateView.configure(
                R.drawable.ic_meta_download,
                R.string.meta_empty_downloaded_title,
                R.string.meta_empty_downloaded_sub,
                0,
                null
            );
        }
        View switcher = view.findViewById(R.id.page_switcher);
        switcher.setVisibility(View.GONE);
        ThemeHelper.updateFeedBottomPadding(recycler, switcher, true);

        setupToolbar();
        setupQuickPills();
        setupInlineSearch(view);
        applyLayoutManager(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        Global.applyFastScroller(recycler);

        refresher.setOnRefreshListener(() -> {
            viewModel.invalidateLocalCache();
            scanFolder();
        });

        if (viewModel.isLocalLoaded(folder)) {
            LocalAdapter cachedAdapter = new LocalAdapter(this, viewModel.getCachedLocalGalleries());
            setAdapter(cachedAdapter);
            refresher.setRefreshing(false);
        } else {
            scanFolder();
        }
    }

    private void setupToolbar() {
        toolbar.setTitle(R.string.downloaded_manga);
        toolbar.getMenu().clear();
        toolbar.inflateMenu(R.menu.download);
        toolbar.inflateMenu(R.menu.local_multichoice);
        optionMenu = toolbar.getMenu();
        setMenuVisibility(optionMenu);

        Utility.tintMenu(requireContext(), optionMenu);

        toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.pause_all && adapter != null) {
                adapter.pauseSelected();
                return true;
            } else if (id == R.id.start_all && adapter != null) {
                adapter.startSelected();
                return true;
            } else if (id == R.id.delete_all && adapter != null) {
                adapter.deleteSelected();
                viewModel.invalidateLocalCache();
                return true;
            } else if (id == R.id.pdf_all && adapter != null) {
                adapter.pdfSelected();
                return true;
            } else if (id == R.id.zip_all && adapter != null) {
                adapter.zipSelected();
                return true;
            } else if (id == R.id.select_all && adapter != null) {
                adapter.selectAll();
                return true;
            } else if (id == R.id.folder_choose) {
                showDialogFolderChoose();
                return true;
            } else if (id == R.id.random_favorite && adapter != null) {
                adapter.viewRandom();
                return true;
            } else if (id == R.id.sort_by_name) {
                dialogSortType();
                return true;
            }
            return false;
        });
    }

    private void setupInlineSearch(@NonNull View root) {
        inlineSearchInput.setHint(R.string.meta_inline_search_downloaded_hint);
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

    private void scanFolder() {
        if (!isAdded() || folder == null) return;
        new FakeInspector(this, folder).execute(this);
    }

    private void setMenuVisibility(@Nullable Menu menu) {
        if (menu == null || !isAdded()) return;
        MultichoiceAdapter.Mode mode = adapter == null ? MultichoiceAdapter.Mode.NORMAL : adapter.getMode();
        boolean hasGallery = false;
        boolean hasDownloads = false;
        if (mode == MultichoiceAdapter.Mode.SELECTING) {
            hasGallery = adapter.hasSelectedClass(LocalGallery.class);
            hasDownloads = adapter.hasSelectedClass(GalleryDownloaderV2.class);
        }
        menu.findItem(R.id.search).setVisible(false);
        menu.findItem(R.id.sort_by_name).setVisible(mode == MultichoiceAdapter.Mode.NORMAL);
        menu.findItem(R.id.folder_choose).setVisible(mode == MultichoiceAdapter.Mode.NORMAL && Global.getUsableFolders(requireContext()).size() > 1);
        menu.findItem(R.id.random_favorite).setVisible(mode == MultichoiceAdapter.Mode.NORMAL);

        menu.findItem(R.id.delete_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING);
        menu.findItem(R.id.select_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING);
        menu.findItem(R.id.pause_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && !hasGallery && hasDownloads);
        menu.findItem(R.id.start_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && !hasGallery && hasDownloads);
        menu.findItem(R.id.pdf_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && hasGallery && !hasDownloads && CreatePdfOrZip.hasPDFCapabilities());
        menu.findItem(R.id.zip_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && hasGallery && !hasDownloads);
        updateSelectionChrome(mode);
    }

    private void updateSelectionChrome(@NonNull MultichoiceAdapter.Mode mode) {
        if (!isAdded() || toolbar == null) return;
        if (mode == MultichoiceAdapter.Mode.SELECTING && adapter != null) {
            int selectedCount = adapter.getSelected().size();
            int accent = ThemeHelper.resolveColor(requireContext(),
                androidx.appcompat.R.attr.colorPrimary, requireContext().getColor(R.color.colorPrimary));
            boolean dark = ThemeHelper.isDarkThemeActive(requireContext());
            toolbar.setBackgroundColor(ColorUtils.setAlphaComponent(accent, dark ? 56 : 32));
            toolbar.setTitle(String.valueOf(selectedCount));
            toolbar.setSubtitle(null);
            toolbar.setNavigationIcon(R.drawable.ic_close);
            Global.setTint(requireContext(), toolbar.getNavigationIcon());
            toolbar.setNavigationOnClickListener(v -> {
                if (adapter != null) adapter.deselectAll();
            });
            if (pillStrip != null) pillStrip.setVisibility(View.GONE);
        } else {
            int chrome = ThemeHelper.resolveColor(requireContext(),
                R.attr.metaChrome, requireContext().getColor(R.color.meta_chrome));
            toolbar.setBackgroundColor(chrome);
            toolbar.setTitle(R.string.downloaded_manga);
            toolbar.setSubtitle(totalSavedCount > 0 ? totalSavedCount + " " + getString(R.string.meta_gallery_action_saved).toLowerCase(java.util.Locale.US) : null);
            toolbar.setNavigationIcon(null);
            toolbar.setNavigationOnClickListener(null);
            if (pillStrip != null) pillStrip.setVisibility(View.VISIBLE);
        }
    }

    private void setupQuickPills() {
        if (!isAdded() || pillStrip == null || pillContainer == null) return;
        pillStrip.setVisibility(View.VISIBLE);
        pillContainer.removeAllViews();

        LocalSortType currentSort = Global.getLocalSortType();
        String sortLabel = getString(getSortTypeNameRes(currentSort.type)) + (currentSort.descending ? " ↓" : " ↑");
        pillContainer.addView(createQuickPill(sortLabel, true, v -> dialogSortType()));

        if (Global.getUsableFolders(requireContext()).size() > 1) {
            String folderName = folder != null && folder.getParentFile() != null
                ? folder.getParentFile().getName()
                : getString(R.string.choose_directory);
            pillContainer.addView(createQuickPill(folderName, false, v -> showDialogFolderChoose()));
        }

        pillContainer.addView(createQuickPill(getString(R.string.random), false, v -> {
            if (adapter != null) adapter.viewRandom();
        }));
    }

    private int getSortTypeNameRes(@NonNull LocalSortType.Type type) {
        switch (type) {
            case DATE:
                return R.string.download_date;
            case PAGE_COUNT:
                return R.string.page_count;
            case ARTIST:
                return R.string.artist;
            case GROUP:
                return R.string.group;
            case RANDOM:
                return R.string.random;
            case TITLE:
            default:
                return R.string.title;
        }
    }

    @NonNull
    private TextView createQuickPill(@NonNull String text, boolean active, @NonNull View.OnClickListener click) {
        Context ctx = requireContext();
        int accent = ThemeHelper.resolveColor(ctx, androidx.appcompat.R.attr.colorPrimary, ctx.getColor(R.color.colorPrimary));
        int surface = ThemeHelper.resolveColor(ctx, R.attr.metaSurface, ctx.getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(ctx, R.attr.metaBorderStrong, ctx.getColor(R.color.meta_border_strong));
        int textSec = ThemeHelper.resolveColor(ctx, R.attr.metaTextSecondary, ctx.getColor(R.color.meta_text_secondary));
        boolean dark = ThemeHelper.isDarkThemeActive(ctx);

        TextView pill = new TextView(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, ThemeHelper.dp(ctx, 30));
        lp.setMarginEnd(ThemeHelper.dp(ctx, 7));
        pill.setLayoutParams(lp);
        pill.setPadding(ThemeHelper.dp(ctx, 12), 0, ThemeHelper.dp(ctx, 12), 0);
        pill.setGravity(Gravity.CENTER);
        pill.setSingleLine(true);
        pill.setText(text);
        pill.setTextSize(12f);
        pill.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        pill.setTextColor(active ? accent : textSec);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(ThemeHelper.dp(ctx, 15));
        bg.setColor(active ? ColorUtils.setAlphaComponent(accent, dark ? 44 : 28) : surface);
        bg.setStroke(Math.max(1, ThemeHelper.dp(ctx, 1)),
            active ? ColorUtils.setAlphaComponent(accent, dark ? 120 : 90) : border);
        pill.setBackground(bg);
        pill.setClickable(true);
        pill.setFocusable(true);
        FluentMotion.attachPressScale(pill, 0.95f);
        pill.setOnClickListener(click);
        return pill;
    }

    private void showDialogFolderChoose() {
        List<File> folders = Global.getUsableFolders(requireContext());
        ArrayAdapter<File> dirAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.select_dialog_singlechoice, folders);
        new MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.choose_directory)
            .setIcon(R.drawable.ic_folder)
            .setAdapter(dirAdapter, (dialog, which) -> {
                folder = new File(folders.get(which), "NClientV3");
                viewModel.invalidateLocalCache();
                scanFolder();
            })
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    private void dialogSortType() {
        LocalSortType sortType = Global.getLocalSortType();
        LinearLayout view = (LinearLayout) LayoutInflater.from(requireContext()).inflate(R.layout.local_sort_type, toolbar, false);
        ChipGroup group = view.findViewById(R.id.chip_group);
        CompoundButton switchMaterial = view.findViewById(R.id.ascending);
        group.check(group.getChildAt(sortType.type.ordinal()).getId());
        switchMaterial.setChecked(sortType.descending);
        new MaterialAlertDialogBuilder(requireContext())
            .setView(view)
            .setTitle(R.string.sort_select_type)
            .setPositiveButton(R.string.ok, (dialog, which) -> {
                int idx = group.indexOfChild(group.findViewById(group.getCheckedChipId()));
                if (idx < 0 || idx >= LocalSortType.Type.values().length) return;
                LocalSortType newSort = new LocalSortType(LocalSortType.Type.values()[idx], switchMaterial.isChecked());
                if (sortType.equals(newSort)) return;
                Global.setLocalSortType(requireContext(), newSort);
                setupQuickPills();
                if (adapter != null) adapter.sortChanged();
            })
            .setNeutralButton(R.string.cancel, null)
            .show();
    }

    public boolean handleBackPressed() {
        if (inlineSearchOpen) {
            closeInlineSearch(true);
            return true;
        }
        if (adapter != null && adapter.getMode() == MultichoiceAdapter.Mode.SELECTING) {
            adapter.deselectAll();
            return true;
        }
        return false;
    }

    public void onTabHidden() {
        hideKeyboard();
    }

    public void onTabShown() {
        if (!isAdded()) return;
        if (Global.MAINFOLDER != null && !Global.MAINFOLDER.equals(folder)) {
            folder = Global.MAINFOLDER;
            viewModel.invalidateLocalCache();
            scanFolder();
        } else if (idGalleryPosition != -1 && adapter != null) {
            adapter.updateColor(idGalleryPosition);
            idGalleryPosition = -1;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isHidden()) onTabShown();
    }

    public void scrollToTop() {
        if (recycler != null) recycler.smoothScrollToPosition(0);
    }

    public void onOrientationChanged(boolean landscape) {
        if (!isAdded() || recycler == null) return;
        applyLayoutManager(landscape);
    }

    private void applyLayoutManager(boolean landscape) {
        colCount = landscape ? Global.getColLandDownload() : Global.getColPortDownload();
        if (adapter != null) adapter.setColCount(colCount);
        CustomGridLayoutManager lm = new CustomGridLayoutManager(requireContext(), colCount);
        lm.setSpanSizeLookup(new CustomGridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                if (adapter != null && position >= 0 && position < adapter.getItemCount()
                    && adapter.getItemViewType(position) == 1) {
                    return lm.getSpanCount();
                }
                return 1;
            }
        });
        recycler.setLayoutManager(lm);
        if (adapter != null) recycler.setAdapter(adapter);
    }

    @Override
    public void onDestroyView() {
        if (adapter != null) {
            adapter.removeObserver();
            adapter = null;
        }
        super.onDestroyView();
    }

    @NonNull
    @Override
    public AppCompatActivity getHostActivity() {
        return (AppCompatActivity) requireActivity();
    }

    @Nullable
    @Override
    public SwipeRefreshLayout getHostRefresher() {
        return refresher;
    }

    @Override
    public int getColCount() {
        return colCount;
    }

    @NonNull
    @Override
    public String getQuery() {
        if (inlineSearchInput == null) return "";
        CharSequence q = inlineSearchInput.getText();
        return q == null ? "" : q.toString();
    }

    @Override
    public void setIdGalleryPosition(int id) {
        this.idGalleryPosition = id;
    }

    @Override
    public void setAdapter(LocalAdapter adapter) {
        if (!isAdded()) return;
        if (this.adapter != null && this.adapter != adapter) {
            this.adapter.removeObserver();
        }
        this.adapter = adapter;
        this.adapter.addListener(multichoiceListener);
        requireActivity().runOnUiThread(() -> {
            if (isAdded() && recycler != null) {
                recycler.setAdapter(adapter);
                setMenuVisibility(optionMenu);
                String currentQuery = getQuery();
                if (!currentQuery.isEmpty()) {
                    adapter.getFilter().filter(currentQuery);
                }
            }
        });
    }

    @Override
    public void onLocalGalleriesLoaded(@NonNull List<LocalGallery> loaded, @NonNull File loadedFolder) {
        if (viewModel != null) {
            viewModel.setCachedLocalGalleries(loaded, loadedFolder);
        }
    }

    @Override
    public void onLocalCountUpdated(int visibleCount, int totalLocalCount, int activeDownloadCount) {
        if (!isAdded()) return;
        totalSavedCount = totalLocalCount;
        if (adapter == null || adapter.getMode() == MultichoiceAdapter.Mode.NORMAL) {
            updateSelectionChrome(MultichoiceAdapter.Mode.NORMAL);
        }
        if (emptyStateView != null) {
            emptyStateView.setVisibleAnimated(visibleCount == 0);
        }
    }
}
