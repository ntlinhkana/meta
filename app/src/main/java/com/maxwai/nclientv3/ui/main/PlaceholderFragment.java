package com.maxwai.nclientv3.ui.main;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.maxwai.nclientv3.R;
import com.maxwai.nclientv3.adapters.StatusViewerAdapter;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.settings.Global;

public class PlaceholderFragment extends Fragment {

    private StatusViewerAdapter adapter = null;
    private RecyclerView recycler;
    private SwipeRefreshLayout refresher;
    private FluentEmptyStateView emptyState;

    public static PlaceholderFragment newInstance(String statusName) {
        PlaceholderFragment fragment = new PlaceholderFragment();
        Bundle bundle = new Bundle();
        bundle.putString("STATUS_NAME", statusName);
        fragment.setArguments(bundle);
        return fragment;
    }

    private void updateColumnCount(boolean landscape) {
        recycler.setLayoutManager(new CustomGridLayoutManager(getContext(), getColumnCount(landscape)));
        recycler.setAdapter(adapter);
    }

    private int getColumnCount(boolean landscape) {
        return landscape ? Global.getColLandStatus() : Global.getColPortStatus();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            updateColumnCount(true);
        } else if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
            updateColumnCount(false);
        }
    }

    @Override
    public View onCreateView(
        @NonNull LayoutInflater inflater, ViewGroup container,
        Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_status_viewer, container, false);
        recycler = root.findViewById(R.id.recycler);
        refresher = root.findViewById(R.id.refresher);
        emptyState = root.findViewById(R.id.empty_state);
        if (emptyState != null) {
            emptyState.configure(
                R.drawable.ic_bookmark_border,
                R.string.meta_empty_status_title,
                R.string.meta_empty_status_sub,
                0,
                null
            );
        }
        adapter = new StatusViewerAdapter(getActivity(), requireArguments().getString("STATUS_NAME"));
        adapter.setCountListener(this::updateEmptyState);
        refresher.setOnRefreshListener(() -> {
            adapter.reloadGalleries();
            refresher.setRefreshing(false);
        });
        Global.applyFastScroller(recycler);
        updateColumnCount(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        updateEmptyState(adapter.getItemCount());
        return root;
    }

    @Override
    public void onDestroyView() {
        if (adapter != null) {
            adapter.close();
        }
        super.onDestroyView();
    }

    private void updateEmptyState(int count) {
        if (emptyState == null || !isAdded()) return;
        emptyState.setVisibleAnimated(count == 0);
    }

    public void changeQuery(String newQuery) {
        if (adapter != null) adapter.setQuery(newQuery);
    }

    public void changeSort(boolean byTitle) {
        if (adapter != null) adapter.updateSort(byTitle);
    }

    public void reload(String query, boolean sortByTitle) {
        if (adapter != null) adapter.update(query, sortByTitle);
    }
}
