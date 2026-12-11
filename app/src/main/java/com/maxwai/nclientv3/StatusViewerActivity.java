package com.maxwai.nclientv3;

import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.components.status.Status;
import com.maxwai.nclientv3.components.status.StatusManager;
import com.maxwai.nclientv3.components.views.FluentEmptyStateView;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.ui.main.PlaceholderFragment;
import com.maxwai.nclientv3.ui.main.SectionsPagerAdapter;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.util.Objects;

public class StatusViewerActivity extends GeneralActivity {
    private boolean sortByTitle = false;
    private String query;
    private ViewPager2 viewPager;
    private TabLayout tabs;
    private FluentEmptyStateView emptyStatusesState;
    private SectionsPagerAdapter sectionsPagerAdapter;
    private TabLayoutMediator tabMediator;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_status_viewer);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setTitle(R.string.view_statuses);
        Global.setTint(this, toolbar.getNavigationIcon());

        viewPager = findViewById(R.id.view_pager);
        tabs = findViewById(R.id.tabs);
        emptyStatusesState = findViewById(R.id.empty_statuses_state);
        if (emptyStatusesState != null) {
            emptyStatusesState.configure(
                R.drawable.ic_bookmark_border,
                R.string.meta_empty_statuses_title,
                R.string.meta_empty_statuses_sub,
                R.string.manage_statuses,
                v -> startActivity(new Intent(this, StatusManagerActivity.class))
            );
        }

        sectionsPagerAdapter = new SectionsPagerAdapter(this);
        viewPager.setAdapter(sectionsPagerAdapter);
        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                PlaceholderFragment fragment = getPositionFragment(position);
                if (fragment != null) fragment.reload(query, sortByTitle);
            }
        });

        tabMediator = new TabLayoutMediator(tabs, viewPager, true, this::bindTab);
        tabMediator.attach();
        updateEmptyStatusChrome();
    }

    private void bindTab(@NonNull TabLayout.Tab tab, int position) {
        tab.setText(sectionsPagerAdapter.getPageTitle(position));
        String statusName = sectionsPagerAdapter.getStatusName(position);
        Status status = statusName != null ? StatusManager.getByName(statusName) : null;
        if (status != null) {
            int dotSize = ThemeHelper.dp(this, 8);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setSize(dotSize, dotSize);
            dot.setColor(status.opaqueColor());
            tab.setIcon(dot);
        } else {
            tab.setIcon(null);
        }
    }

    private void updateEmptyStatusChrome() {
        boolean empty = sectionsPagerAdapter.getItemCount() == 0;
        if (tabs != null) tabs.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (viewPager != null) viewPager.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (emptyStatusesState != null) emptyStatusesState.setVisibleAnimated(empty);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean changed = sectionsPagerAdapter.refreshStatuses();
        if (changed) {
            if (tabMediator != null) tabMediator.detach();
            sectionsPagerAdapter = new SectionsPagerAdapter(this);
            viewPager.setAdapter(sectionsPagerAdapter);
            tabMediator = new TabLayoutMediator(tabs, viewPager, true, this::bindTab);
            tabMediator.attach();
        } else {
            for (int i = 0; i < tabs.getTabCount(); i++) {
                TabLayout.Tab tab = tabs.getTabAt(i);
                if (tab != null) bindTab(tab, i);
            }
        }
        updateEmptyStatusChrome();
        PlaceholderFragment fragment = getActualFragment();
        if (fragment != null) fragment.reload(query, sortByTitle);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        } else if (item.getItemId() == R.id.sort_by_name) {
            sortByTitle = !sortByTitle;
            PlaceholderFragment fragment = getActualFragment();
            if (fragment != null) fragment.changeSort(sortByTitle);
            item.setTitle(sortByTitle ? R.string.sort_by_latest : R.string.sort_by_title);
            item.setIcon(sortByTitle ? R.drawable.ic_sort_by_alpha : R.drawable.ic_access_time);
            Global.setTint(this, item.getIcon());
            return true;
        } else if (item.getItemId() == R.id.manage_statuses) {
            startActivity(new Intent(this, StatusManagerActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Nullable
    private PlaceholderFragment getActualFragment() {
        if (sectionsPagerAdapter.getItemCount() == 0) return null;
        return getPositionFragment(viewPager.getCurrentItem());
    }

    @Nullable
    private PlaceholderFragment getPositionFragment(int position) {
        PlaceholderFragment f = (PlaceholderFragment) getSupportFragmentManager().findFragmentByTag("f" + position);
        LogUtility.d(f);
        return f;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.status_viewer, menu);
        final SearchView searchView = (androidx.appcompat.widget.SearchView) menu.findItem(R.id.search).getActionView();
        Objects.requireNonNull(searchView).setOnQueryTextListener(new androidx.appcompat.widget.SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                query = newText;
                PlaceholderFragment fragment = getActualFragment();
                if (fragment != null) fragment.changeQuery(query);
                return true;
            }
        });
        Utility.tintMenu(this, menu);
        return super.onCreateOptionsMenu(menu);
    }
}
