package com.maxwai.nclientv3;

import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.maxwai.nclientv3.adapters.TagsAdapter;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.components.widgets.TagTypePage;
import com.maxwai.nclientv3.settings.DefaultDialogs;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.settings.TagV2;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.Utility;

import java.util.List;
import java.util.Objects;

public class TagFilterActivity extends GeneralActivity {
    static {
        AppCompatDelegate.setCompatVectorFromResourcesEnabled(true);
    }

    private SearchView searchView;
    private ViewPager2 mViewPager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tag_filter);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setTitle(R.string.meta_hub_manage_tags);
        Global.setTint(this, toolbar.getNavigationIcon());

        TagTypePageAdapter mTagTypePageAdapter = new TagTypePageAdapter(this);
        mViewPager = findViewById(R.id.container);
        mViewPager.setAdapter(mTagTypePageAdapter);
        mViewPager.setOffscreenPageLimit(1);

        TabLayout tabLayout = findViewById(R.id.tabs);

        mViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                TagTypePage page = getFragment(position);
                if (page != null && page.getRecyclerView() != null) {
                    RecyclerView.Adapter<?> raw = page.getRecyclerView().getAdapter();
                    if (raw instanceof TagsAdapter) {
                        ((TagsAdapter) raw).addItem();
                    }
                }
            }
        });

        new TabLayoutMediator(tabLayout, mViewPager, (tab, position) -> {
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
        mViewPager.setCurrentItem(getPage(), false);
    }

    @Nullable
    private TagTypePage getActualFragment() {
        return getFragment(mViewPager.getCurrentItem());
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

    private void updateSortItem(MenuItem item) {
        item.setIcon(TagV2.isSortedByName() ? R.drawable.ic_sort_by_alpha : R.drawable.ic_sort);
        item.setTitle(TagV2.isSortedByName() ? R.string.sort_by_title : R.string.sort_by_popular);
        Global.setTint(this, item.getIcon());
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_tag_filter, menu);
        Utility.tintMenu(this, menu);
        updateSortItem(menu.findItem(R.id.sort_by_name));
        searchView = (androidx.appcompat.widget.SearchView) menu.findItem(R.id.search).getActionView();
        Objects.requireNonNull(searchView).setOnQueryTextListener(new androidx.appcompat.widget.SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                return true;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                TagTypePage page = getActualFragment();
                if (page != null) {
                    page.refilter(newText);
                }
                return true;
            }
        });
        return true;
    }

    private void createDialog() {
        FluentDialogs.showConfirmSheet(
            this,
            R.drawable.ic_help,
            R.string.are_you_sure,
            getString(R.string.clear_this_list),
            null,
            R.string.yes,
            true,
            () -> {
                TagTypePage page = getActualFragment();
                if (page != null) {
                    page.reset();
                }
            }
        );
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            finish();
            return true;
        }
        TagTypePage page = getActualFragment();
        if (id == R.id.reset_tags) {
            createDialog();
            return true;
        } else if (id == R.id.set_min_count) {
            minCountBuild();
            return true;
        } else if (id == R.id.sort_by_name) {
            TagV2.updateSortByName(this);
            updateSortItem(item);
            if (page != null) {
                String currentQuery = searchView != null ? searchView.getQuery().toString() : "";
                page.refilter(currentQuery);
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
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
                TagTypePage page = getActualFragment();
                if (page != null) {
                    page.changeSize();
                }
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
        TagTypePage page = getActualFragment();
        if (page != null) {
            RecyclerView recycler = page.getRecyclerView();
            if (recycler != null) {
                RecyclerView.Adapter<?> adapter = recycler.getAdapter();
                CustomGridLayoutManager gridLayoutManager = new CustomGridLayoutManager(this, count);
                recycler.setLayoutManager(gridLayoutManager);
                recycler.setAdapter(adapter);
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
