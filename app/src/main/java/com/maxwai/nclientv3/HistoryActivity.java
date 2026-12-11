package com.maxwai.nclientv3;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;

import com.maxwai.nclientv3.adapters.ListAdapter;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.activities.BaseActivity;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.Utility;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class HistoryActivity extends BaseActivity {
    ListAdapter adapter;
    private Toolbar toolbar;
    private FluentEmptyStateView emptyState;
    private MenuItem clearHistoryItem;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_history);
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setTitle(R.string.history);
        Global.setTint(this, toolbar.getNavigationIcon());

        recycler = findViewById(R.id.recycler);
        masterLayout = findViewById(R.id.master_layout);
        emptyState = findViewById(R.id.empty_state);
        if (emptyState != null) {
            emptyState.configure(
                R.drawable.ic_access_time,
                R.string.meta_empty_history_title,
                R.string.meta_empty_history_sub,
                0,
                null
            );
        }

        adapter = new ListAdapter(this);
        List<GenericGallery> history = new ArrayList<>(Queries.HistoryTable.getHistory());
        adapter.addGalleries(history);
        changeLayout(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        recycler.setAdapter(adapter);
        Global.applyFastScroller(recycler);
        updateHistoryChrome(history.size());
    }

    private void updateHistoryChrome(int count) {
        if (toolbar != null) {
            toolbar.setSubtitle(count > 0 ? getString(R.string.meta_history_count_items, count) : null);
        }
        if (emptyState != null) {
            emptyState.setVisibleAnimated(count == 0);
        }
        if (clearHistoryItem != null) {
            clearHistoryItem.setVisible(count > 0);
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        } else if (item.getItemId() == R.id.cancelAll) {
            FluentDialogs.showConfirmSheet(
                this,
                R.drawable.ic_delete,
                R.string.meta_history_clear_title,
                getString(R.string.meta_history_clear_msg),
                null,
                R.string.clear_history,
                true,
                () -> {
                    Queries.HistoryTable.emptyHistory();
                    adapter.restartDataset(new ArrayList<>(1));
                    updateHistoryChrome(0);
                }
            );
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected int getPortraitColumnCount() {
        return Global.getColPortHistory();
    }

    @Override
    protected int getLandscapeColumnCount() {
        return Global.getColLandHistory();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);
        getMenuInflater().inflate(R.menu.history, menu);
        Utility.tintMenu(this, menu);
        clearHistoryItem = menu.findItem(R.id.cancelAll);
        if (clearHistoryItem != null && adapter != null) {
            clearHistoryItem.setVisible(adapter.getItemCount() > 0);
        }
        return true;
    }
}
