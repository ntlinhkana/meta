package com.maxwai.nclientv3;

import android.os.Bundle;
import android.view.MenuItem;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.maxwai.nclientv3.adapters.StatusManagerAdapter;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.components.widgets.CustomLinearLayoutManager;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentMotion;

import java.util.Objects;

public class StatusManagerActivity extends GeneralActivity {

    StatusManagerAdapter adapter;
    RecyclerView recycler;
    private FluentEmptyStateView emptyState;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_status_manager);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setTitle(R.string.manage_statuses);
        Global.setTint(this, toolbar.getNavigationIcon());

        recycler = findViewById(R.id.recycler);
        emptyState = findViewById(R.id.empty_state);
        MaterialButton addStatusButton = findViewById(R.id.add_status_button);

        adapter = new StatusManagerAdapter(this);
        adapter.setCountListener(this::updateEmptyState);
        recycler.setLayoutManager(new CustomLinearLayoutManager(this));
        recycler.setAdapter(adapter);
        Global.applyFastScroller(recycler);

        if (emptyState != null) {
            emptyState.configure(
                R.drawable.ic_bookmark_border,
                R.string.meta_empty_statuses_title,
                R.string.meta_empty_statuses_sub,
                R.string.create_new_status,
                v -> adapter.openCreateDialog()
            );
        }
        if (addStatusButton != null) {
            FluentMotion.attachPressScale(addStatusButton, 0.97f);
            addStatusButton.setOnClickListener(v -> adapter.openCreateDialog());
        }
        updateEmptyState(adapter.getItemCount());
    }

    private void updateEmptyState(int count) {
        if (emptyState != null) {
            emptyState.setVisibleAnimated(count == 0);
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
