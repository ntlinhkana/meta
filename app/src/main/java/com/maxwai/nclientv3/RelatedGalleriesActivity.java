package com.maxwai.nclientv3;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.snackbar.Snackbar;
import com.maxwai.nclientv3.adapters.ListAdapter;
import com.maxwai.nclientv3.api.RelatedGalleryPager;
import com.maxwai.nclientv3.api.SimpleGallery;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.components.activities.BaseActivity;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentMotion;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dedicated Fluent UI screen for browsing Related Galleries (no bottom nav bar).
 * Seeds official related entries first and lazily paginates through multi-tier tag-weighted
 * search recommendations across 4+ pages (~100+ unique galleries) via infinite scroll.
 */
public class RelatedGalleriesActivity extends BaseActivity {
    public static final String EXTRA_RELATED = "com.meta.reader.RELATED_GALLERIES";
    public static final String EXTRA_SOURCE_TITLE = "com.meta.reader.RELATED_SOURCE_TITLE";
    public static final String EXTRA_SOURCE_ID = "com.meta.reader.RELATED_SOURCE_ID";
    public static final String EXTRA_SOURCE_TAGS = "com.meta.reader.RELATED_SOURCE_TAGS";
    public static final String EXTRA_SOURCE_LANGUAGE = "com.meta.reader.RELATED_SOURCE_LANGUAGE";

    private final ExecutorService pagerExecutor = Executors.newSingleThreadExecutor();
    private ListAdapter adapter;
    private RelatedGalleryPager pager;
    private TextView emptyView;
    private View loadingPill;
    private ActionBar actionBar;
    private Snackbar activeSnackbar;
    private String sourceTitle;
    private int sourceId;
    private ArrayList<SimpleGallery> officialSeed;
    private ArrayList<Tag> sourceTags;
    private Language sourceLanguage = Language.UNKNOWN;
    private boolean loadingPage = false;
    private int loadedCount = 0;

    @NonNull
    public static Intent createIntent(
        @NonNull Context context,
        @NonNull List<SimpleGallery> related,
        @Nullable String sourceTitle
    ) {
        return createIntent(context, 0, related, sourceTitle, null, Language.UNKNOWN);
    }

    @NonNull
    public static Intent createIntent(
        @NonNull Context context,
        int sourceId,
        @NonNull List<SimpleGallery> related,
        @Nullable String sourceTitle,
        @Nullable List<Tag> sourceTags,
        @Nullable Language sourceLanguage
    ) {
        Intent intent = new Intent(context, RelatedGalleriesActivity.class);
        intent.putParcelableArrayListExtra(EXTRA_RELATED, new ArrayList<>(related));
        intent.putExtra(EXTRA_SOURCE_ID, sourceId);
        if (sourceTitle != null && !sourceTitle.trim().isEmpty()) {
            intent.putExtra(EXTRA_SOURCE_TITLE, sourceTitle.trim());
        }
        if (sourceTags != null && !sourceTags.isEmpty()) {
            intent.putParcelableArrayListExtra(EXTRA_SOURCE_TAGS, new ArrayList<>(sourceTags));
        }
        if (sourceLanguage != null) {
            intent.putExtra(EXTRA_SOURCE_LANGUAGE, sourceLanguage.ordinal());
        }
        return intent;
    }

    @NonNull
    public static ArrayList<SimpleGallery> extractRelated(@Nullable Intent intent) {
        if (intent == null) return new ArrayList<>();
        ArrayList<SimpleGallery> list;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list = intent.getParcelableArrayListExtra(EXTRA_RELATED, SimpleGallery.class);
        } else {
            list = getLegacyParcelableList(intent, EXTRA_RELATED);
        }
        return list != null ? list : new ArrayList<>();
    }

    @NonNull
    private static ArrayList<Tag> extractSourceTags(@Nullable Intent intent) {
        if (intent == null) return new ArrayList<>();
        ArrayList<Tag> list;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list = intent.getParcelableArrayListExtra(EXTRA_SOURCE_TAGS, Tag.class);
        } else {
            list = getLegacyParcelableList(intent, EXTRA_SOURCE_TAGS);
        }
        return list != null ? list : new ArrayList<>();
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static <T extends android.os.Parcelable> ArrayList<T> getLegacyParcelableList(
        @NonNull Intent intent,
        @NonNull String key
    ) {
        return intent.getParcelableArrayListExtra(key);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_related_galleries);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setTitle(R.string.related);

        Intent launch = getIntent();
        sourceTitle = launch.getStringExtra(EXTRA_SOURCE_TITLE);
        sourceId = launch.getIntExtra(EXTRA_SOURCE_ID, 0);
        officialSeed = extractRelated(launch);
        sourceTags = extractSourceTags(launch);
        int langOrd = launch.getIntExtra(EXTRA_SOURCE_LANGUAGE, Language.UNKNOWN.ordinal());
        Language[] langs = Language.values();
        sourceLanguage = (langOrd >= 0 && langOrd < langs.length) ? langs[langOrd] : Language.UNKNOWN;

        if (sourceTitle != null && !sourceTitle.isEmpty()) {
            actionBar.setSubtitle(sourceTitle);
        }
        Global.setTint(this, toolbar.getNavigationIcon());

        masterLayout = findViewById(R.id.master_layout);
        refresher = findViewById(R.id.refresher);
        recycler = findViewById(R.id.recycler);
        emptyView = findViewById(R.id.empty_state);
        loadingPill = findViewById(R.id.meta_related_loading_pill);

        adapter = new ListAdapter(this);
        recycler.setAdapter(adapter);
        changeLayout(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        Global.applyFastScroller(recycler);

        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || loadingPage || pager == null || pager.isExhausted()) return;
                CustomGridLayoutManager lm = (CustomGridLayoutManager) recyclerView.getLayoutManager();
                if (lm == null || adapter == null) return;
                int total = adapter.getItemCount();
                int lastVisible = lm.findLastVisibleItemPosition();
                if (lastVisible != RecyclerView.NO_POSITION && lastVisible >= total - 1 - (lm.getSpanCount() * 2)) {
                    requestNextPage(false);
                }
            }
        });

        refresher.setOnRefreshListener(this::restartPagination);

        restartPagination();
    }

    private void restartPagination() {
        if (pager != null) {
            pager.cancel();
        }
        dismissSnackbar();
        loadedCount = 0;
        adapter.restartDataset(new ArrayList<>());
        pager = new RelatedGalleryPager(this, sourceId, officialSeed, sourceTags, sourceLanguage);
        updateSubtitle();
        requestNextPage(true);
    }

    private void requestNextPage(boolean initialLoad) {
        if (loadingPage || pager == null || pager.isExhausted()) {
            if (refresher != null) refresher.setRefreshing(false);
            return;
        }
        loadingPage = true;
        dismissSnackbar();
        if (initialLoad) {
            if (refresher != null) refresher.setRefreshing(true);
        } else {
            animateLoadingPill(true);
        }

        final RelatedGalleryPager currentPager = pager;
        pagerExecutor.execute(() -> {
            RelatedGalleryPager.PageResult result = currentPager.loadNextPage();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || pager != currentPager) return;
                loadingPage = false;
                if (refresher != null) refresher.setRefreshing(false);
                animateLoadingPill(false);

                if (!result.items.isEmpty()) {
                    adapter.addGalleries(new ArrayList<>(result.items));
                    loadedCount += result.items.size();
                    updateSubtitle();
                }

                if (emptyView != null) {
                    emptyView.setVisibility(loadedCount == 0 ? View.VISIBLE : View.GONE);
                }

                if (result.rateLimited) {
                    showRetrySnackbar(R.string.meta_related_rate_limited);
                } else if (result.failed && result.items.isEmpty()) {
                    showRetrySnackbar(R.string.meta_related_load_error);
                }
            });
        });
    }

    private void updateSubtitle() {
        if (actionBar == null) return;
        if (loadedCount > 0) {
            if (sourceTitle != null && !sourceTitle.isEmpty()) {
                actionBar.setSubtitle(getString(R.string.meta_related_subtitle_count, loadedCount, sourceTitle));
            } else {
                actionBar.setSubtitle(getString(R.string.meta_related_count_only, loadedCount));
            }
        } else if (sourceTitle != null && !sourceTitle.isEmpty()) {
            actionBar.setSubtitle(sourceTitle);
        }
    }

    private void animateLoadingPill(boolean visible) {
        if (loadingPill == null) return;
        loadingPill.animate().cancel();
        if (!FluentMotion.animatorsEnabled()) {
            loadingPill.setVisibility(visible ? View.VISIBLE : View.GONE);
            loadingPill.setAlpha(visible ? 1f : 0f);
            loadingPill.setTranslationY(0f);
            return;
        }
        if (visible) {
            if (loadingPill.getVisibility() != View.VISIBLE) {
                loadingPill.setAlpha(0f);
                loadingPill.setTranslationY(24f);
                loadingPill.setVisibility(View.VISIBLE);
            }
            loadingPill.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .setInterpolator(new FastOutSlowInInterpolator())
                .start();
        } else {
            if (loadingPill.getVisibility() != View.VISIBLE) return;
            loadingPill.animate()
                .alpha(0f)
                .translationY(24f)
                .setDuration(150L)
                .setInterpolator(new FastOutSlowInInterpolator())
                .withEndAction(() -> loadingPill.setVisibility(View.GONE))
                .start();
        }
    }

    private void showRetrySnackbar(int messageRes) {
        if (masterLayout == null) return;
        activeSnackbar = Snackbar.make(masterLayout, messageRes, Snackbar.LENGTH_INDEFINITE);
        activeSnackbar.setAction(R.string.retry, v -> requestNextPage(loadedCount == 0));
        activeSnackbar.show();
    }

    private void dismissSnackbar() {
        if (activeSnackbar != null && activeSnackbar.isShown()) {
            activeSnackbar.dismiss();
            activeSnackbar = null;
        }
    }

    @Override
    protected void onDestroy() {
        if (pager != null) {
            pager.cancel();
        }
        pagerExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected int getPortraitColumnCount() {
        return Global.getColPortMain();
    }

    @Override
    protected int getLandscapeColumnCount() {
        return Global.getColLandMain();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
