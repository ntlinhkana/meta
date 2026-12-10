package com.maxwai.nclientv3.components.fragments;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.adapters.LocalAdapter;
import com.maxwai.nclientv3.api.local.FakeInspector;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.api.local.LocalSortType;
import com.maxwai.nclientv3.async.converters.CreatePdfOrZip;
import com.maxwai.nclientv3.async.downloader.GalleryDownloaderV2;
import com.maxwai.nclientv3.components.classes.MultichoiceAdapter;
import com.maxwai.nclientv3.components.viewmodel.MainHostViewModel;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.io.File;
import java.util.List;
import java.util.Objects;

/**
 * Downloaded Library & Active Download Queue Tab Fragment hosted inside MainActivity.
 * Preserves 100% legacy NClientV3/Download/ compatibility, multichoice delete/PDF/ZIP export,
 * pause/resume queue cards, local sorting, and folder switching without launching a new Activity.
 */
public class DownloadedTabFragment extends Fragment implements LocalAdapter.LocalHost {
    private MainHostViewModel viewModel;
    private Toolbar toolbar;
    private SwipeRefreshLayout refresher;
    private RecyclerView recycler;
    private LocalAdapter adapter;
    private SearchView searchView;
    private Menu optionMenu;
    private int colCount;
    private int idGalleryPosition = -1;
    private File folder;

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

        toolbar = view.findViewById(R.id.toolbar);
        refresher = view.findViewById(R.id.refresher);
        recycler = view.findViewById(R.id.recycler);
        View switcher = view.findViewById(R.id.page_switcher);
        switcher.setVisibility(View.GONE);
        ThemeHelper.updateFeedBottomPadding(recycler, switcher, true);

        setupToolbar();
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

        searchView = (SearchView) optionMenu.findItem(R.id.search).getActionView();
        Objects.requireNonNull(searchView).setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                return true;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                if (adapter != null) adapter.getFilter().filter(newText);
                return true;
            }
        });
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
        menu.findItem(R.id.search).setVisible(mode == MultichoiceAdapter.Mode.NORMAL);
        menu.findItem(R.id.sort_by_name).setVisible(mode == MultichoiceAdapter.Mode.NORMAL);
        menu.findItem(R.id.folder_choose).setVisible(mode == MultichoiceAdapter.Mode.NORMAL && Global.getUsableFolders(requireContext()).size() > 1);
        menu.findItem(R.id.random_favorite).setVisible(mode == MultichoiceAdapter.Mode.NORMAL);

        menu.findItem(R.id.delete_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING);
        menu.findItem(R.id.select_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING);
        menu.findItem(R.id.pause_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && !hasGallery && hasDownloads);
        menu.findItem(R.id.start_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && !hasGallery && hasDownloads);
        menu.findItem(R.id.pdf_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && hasGallery && !hasDownloads && CreatePdfOrZip.hasPDFCapabilities());
        menu.findItem(R.id.zip_all).setVisible(mode == MultichoiceAdapter.Mode.SELECTING && hasGallery && !hasDownloads);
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
        SwitchMaterial switchMaterial = view.findViewById(R.id.ascending);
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
                if (adapter != null) adapter.sortChanged();
            })
            .setNeutralButton(R.string.cancel, null)
            .show();
    }

    public boolean handleBackPressed() {
        if (adapter != null && adapter.getMode() == MultichoiceAdapter.Mode.SELECTING) {
            adapter.deselectAll();
            return true;
        }
        return false;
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
        if (searchView == null) return "";
        CharSequence q = searchView.getQuery();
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
            }
        });
    }

    @Override
    public void onLocalGalleriesLoaded(@NonNull List<LocalGallery> loaded, @NonNull File loadedFolder) {
        if (viewModel != null) {
            viewModel.setCachedLocalGalleries(loaded, loadedFolder);
        }
    }
}
