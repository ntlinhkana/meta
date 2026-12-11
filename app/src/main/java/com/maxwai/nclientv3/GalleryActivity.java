package com.maxwai.nclientv3;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;
import androidx.core.widget.ImageViewCompat;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.maxwai.nclientv3.adapters.GalleryAdapter;
import com.maxwai.nclientv3.adapters.GalleryCardBinder;
import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.RandomGalleryPool;
import com.maxwai.nclientv3.api.SimpleGallery;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.components.TagList;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.async.downloader.DownloadGalleryV2;
import com.maxwai.nclientv3.async.downloader.DownloadObserver;
import com.maxwai.nclientv3.async.downloader.DownloadQueue;
import com.maxwai.nclientv3.async.downloader.GalleryDownloaderV2;
import com.maxwai.nclientv3.components.activities.BaseActivity;
import com.maxwai.nclientv3.components.status.Status;
import com.maxwai.nclientv3.components.status.StatusManager;
import com.maxwai.nclientv3.components.views.RangeSelector;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.files.GalleryFolder;
import com.maxwai.nclientv3.settings.Favorites;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.utility.FluentDialogs;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.GalleryDownloadTileState;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ScrollFabVisibilityController;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;
import com.maxwai.nclientv3.utility.network.NetworkUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import yuku.ambilwarna.AmbilWarnaDialog;

public class GalleryActivity extends BaseActivity {
    public static final String EXTRA_RANDOM_MODE = "com.meta.reader.RANDOM_MODE";
    public static final String EXTRA_RANDOM_FAVORITE_MODE = "com.meta.reader.RANDOM_FAVORITE_MODE";
    private static final String STATE_RANDOM_MODE = "meta_state_random_mode";
    private static final String STATE_RANDOM_FAVORITE_MODE = "meta_state_random_favorite_mode";
    private static final String STATE_GALLERY = "meta_state_gallery";
    private static final int REQ_STORAGE_FULL_DOWNLOAD = 1;
    private static final int REQ_STORAGE_RANGE_DOWNLOAD = 2;
    private static final FastOutSlowInInterpolator FLUENT_EASE = new FastOutSlowInInterpolator();

    @NonNull
    public static Intent createRandomIntent(@NonNull Context context) {
        Intent intent = new Intent(context, GalleryActivity.class);
        intent.putExtra(EXTRA_RANDOM_MODE, true);
        return intent;
    }

    @NonNull
    public static Intent createRandomFavoriteIntent(@NonNull Context context) {
        Intent intent = new Intent(context, GalleryActivity.class);
        intent.putExtra(EXTRA_RANDOM_MODE, true);
        intent.putExtra(EXTRA_RANDOM_FAVORITE_MODE, true);
        return intent;
    }

    @NonNull
    private GenericGallery gallery = Gallery.emptyGallery();
    private boolean isLocal;
    private boolean isRandomMode;
    private boolean isRandomFavoriteMode;
    private GalleryAdapter adapter;
    private int zoom;
    private boolean isLocalFavorite;
    private Toolbar toolbar;
    private View randomStateContainer;
    private ProgressBar randomStateProgress;
    private TextView randomStateMessage;
    private View randomStateRetry;
    private View shuffleFab;
    private ImageView shuffleFabIcon;
    private ProgressBar shuffleFabSpinner;
    @Nullable
    private ScrollFabVisibilityController scrollFabController;
    private boolean liveRandomFetchInFlight = false;
    @Nullable
    private RandomGalleryPool.Callback activeRandomCallback;
    @Nullable
    private Snackbar randomErrorSnackbar;
    private String statusString;
    private int newStatusColor;
    private int currentResumePage = -1;
    @NonNull
    private GalleryDownloadTileState currentDownloadState = GalleryDownloadTileState.idle();
    private final AtomicInteger metadataGeneration = new AtomicInteger(0);
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final DownloadObserver downloadObserver = new DownloadObserver() {
        @Override
        public void triggerStartDownload(GalleryDownloaderV2 downloader) {
            if (downloader == null || downloader.getId() != gallery.getId()) return;
            GalleryDownloadTileState next = new GalleryDownloadTileState(
                GalleryDownloadTileState.Phase.DOWNLOADING,
                downloader.getPercentage(),
                downloader.getDownloadedCount(),
                downloader.getTotalPage()
            );
            postDownloadState(next, false);
        }

        @Override
        public void triggerUpdateProgress(GalleryDownloaderV2 downloader, int reach, int total) {
            if (downloader == null || downloader.getId() != gallery.getId()) return;
            int pct = GalleryDownloadTileState.computePercent(reach, total);
            GalleryDownloadTileState next = new GalleryDownloadTileState(
                GalleryDownloadTileState.Phase.DOWNLOADING,
                pct,
                reach,
                total
            );
            postDownloadState(next, false);
        }

        @Override
        public void triggerEndDownload(GalleryDownloaderV2 downloader) {
            if (downloader == null || downloader.getId() != gallery.getId()) return;
            postDownloadState(GalleryDownloadTileState.saved(downloader.getTotalPage()), true);
        }

        @Override
        public void triggerCancelDownload(GalleryDownloaderV2 downloader) {
            if (downloader == null || downloader.getId() != gallery.getId()) return;
            postDownloadState(GalleryDownloadTileState.idle(), true);
        }

        @Override
        public void triggerPauseDownload(GalleryDownloaderV2 downloader) {
            if (downloader == null || downloader.getId() != gallery.getId()) return;
            GalleryDownloadTileState next = new GalleryDownloadTileState(
                GalleryDownloadTileState.Phase.PAUSED,
                downloader.getPercentage(),
                downloader.getDownloadedCount(),
                downloader.getTotalPage()
            );
            postDownloadState(next, false);
        }
    };

    private void postDownloadState(@NonNull GalleryDownloadTileState state, boolean refreshDisk) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            currentDownloadState = state;
            if (adapter != null) {
                adapter.updateDownloadState(state);
            }
            if (refreshDisk) {
                refreshAsyncMetadata();
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gallery);
        if (Global.isLockScreen())
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setDisplayShowTitleEnabled(true);
        Global.setTint(this, toolbar.getNavigationIcon());
        recycler = findViewById(R.id.recycler);
        refresher = findViewById(R.id.refresher);
        masterLayout = findViewById(R.id.master_layout);
        randomStateContainer = findViewById(R.id.meta_gallery_random_state);
        randomStateProgress = findViewById(R.id.meta_gallery_random_progress);
        randomStateMessage = findViewById(R.id.meta_gallery_random_message);
        randomStateRetry = findViewById(R.id.meta_gallery_random_retry);
        shuffleFab = findViewById(R.id.meta_random_shuffle_fab);
        shuffleFabIcon = findViewById(R.id.meta_random_shuffle_icon);
        shuffleFabSpinner = findViewById(R.id.meta_random_shuffle_spinner);

        if (savedInstanceState != null) {
            isRandomMode = savedInstanceState.getBoolean(STATE_RANDOM_MODE, false);
            isRandomFavoriteMode = savedInstanceState.getBoolean(STATE_RANDOM_FAVORITE_MODE, false);
        } else {
            isRandomFavoriteMode = getIntent().getBooleanExtra(EXTRA_RANDOM_FAVORITE_MODE, false);
            isRandomMode = isRandomFavoriteMode || getIntent().getBooleanExtra(EXTRA_RANDOM_MODE, false);
        }

        if (Global.useRtl()) recycler.setRotationY(180);
        refresher.setEnabled(false);
        recycler.setLayoutManager(new CustomGridLayoutManager(this, Global.getColumnCount()));
        Global.applyFastScroller(recycler);
        DownloadQueue.addObserver(downloadObserver);

        if (isRandomMode) {
            setupRandomModeUi();
        } else if (shuffleFab != null) {
            shuffleFab.setVisibility(View.GONE);
        }

        GenericGallery gal = restoreGalleryFromState(savedInstanceState);
        if (gal == null) {
            gal = extractGallery(getIntent());
        }

        if (gal == null) {
            if (isRandomMode) {
                isLocal = false;
                zoom = 0;
                actionBar.setTitle(isRandomFavoriteMode ? R.string.random_favorite : R.string.random_manga);
                requestNextRandomGallery(true);
                return;
            }
            if (!tryLoadFromURL()) {
                finish();
            }
            return;
        }

        this.gallery = gal;
        if (gallery.getType() != GenericGallery.Type.LOCAL) {
            recordHistoryAsync((Gallery) gallery);
        }
        LogUtility.d("" + gallery);
        isLocal = !isRandomMode && getIntent().getBooleanExtra(getPackageName() + ".ISLOCAL", false);
        zoom = getIntent().getIntExtra(getPackageName() + ".ZOOM", 0);
        loadGallery(gallery, zoom);
        if (isRandomMode && !isRandomFavoriteMode) {
            RandomGalleryPool.getInstance().ensureBuffered(this);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_RANDOM_MODE, isRandomMode);
        outState.putBoolean(STATE_RANDOM_FAVORITE_MODE, isRandomFavoriteMode);
        if (gallery.isValid()) {
            outState.putParcelable(STATE_GALLERY, gallery);
        }
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private GenericGallery restoreGalleryFromState(@Nullable Bundle savedInstanceState) {
        if (savedInstanceState == null) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return savedInstanceState.getParcelable(STATE_GALLERY, GenericGallery.class);
        }
        return savedInstanceState.getParcelable(STATE_GALLERY);
    }

    private void recordHistoryAsync(@NonNull Gallery onlineGallery) {
        final SimpleGallery historyEntry = onlineGallery.toSimpleGallery();
        ioExecutor.execute(() -> Queries.HistoryTable.addGallery(historyEntry));
    }

    private void setupRandomModeUi() {
        if (shuffleFab == null) return;
        int onAccentColor = ThemeHelper.resolveColor(this,
            com.google.android.material.R.attr.colorOnPrimary, getColor(R.color.meta_on_primary));
        shuffleFab.setBackground(ThemeHelper.createMonetGradientDrawable(this, ThemeHelper.dp(this, 16), false));
        if (shuffleFabIcon != null) {
            ImageViewCompat.setImageTintList(shuffleFabIcon, ColorStateList.valueOf(onAccentColor));
        }
        if (shuffleFabSpinner != null) {
            shuffleFabSpinner.setIndeterminateTintList(ColorStateList.valueOf(onAccentColor));
        }
        FluentMotion.attachPressScale(shuffleFab, 0.93f);
        shuffleFab.setVisibility(View.VISIBLE);
        shuffleFab.setOnClickListener(v -> onShuffleClicked());

        if (randomStateRetry != null) {
            FluentMotion.attachPressScale(randomStateRetry, 0.95f);
            randomStateRetry.setOnClickListener(v -> requestNextRandomGallery(true));
        }

        int threshold = Math.max(ThemeHelper.dp(this, 12), ViewConfiguration.get(this).getScaledTouchSlop());
        scrollFabController = new ScrollFabVisibilityController(threshold);
    }

    private void onShuffleClicked() {
        if (liveRandomFetchInFlight) return;
        if (isRandomFavoriteMode) {
            requestNextRandomFavorite(!gallery.isValid());
            return;
        }
        Gallery instant = RandomGalleryPool.getInstance().pollImmediate(this);
        if (instant != null) {
            swapToGallery(instant);
            return;
        }
        requestNextRandomGallery(!gallery.isValid());
    }

    private void requestNextRandomGallery(boolean initialScreen) {
        if (isRandomFavoriteMode) {
            requestNextRandomFavorite(initialScreen);
            return;
        }
        if (liveRandomFetchInFlight) return;
        dismissRandomSnackbar();
        if (initialScreen) {
            Gallery instant = RandomGalleryPool.getInstance().pollImmediate(this);
            if (instant != null) {
                hideRandomStateOverlay();
                loadGallery(instant, 0);
                recordHistoryAsync(instant);
                supportInvalidateOptionsMenu();
                return;
            }
            showRandomLoadingOverlay();
        } else {
            setShuffleFabLoading(true);
        }

        liveRandomFetchInFlight = true;
        final RandomGalleryPool.Callback callback = new RandomGalleryPool.Callback() {
            @Override
            public void onGalleryReady(@NonNull Gallery next) {
                if (isFinishing() || isDestroyed()) return;
                liveRandomFetchInFlight = false;
                activeRandomCallback = null;
                setShuffleFabLoading(false);
                hideRandomStateOverlay();
                if (!gallery.isValid()) {
                    isLocal = false;
                    loadGallery(next, 0);
                    recordHistoryAsync(next);
                    supportInvalidateOptionsMenu();
                } else {
                    swapToGallery(next);
                }
            }

            @Override
            public void onFailure() {
                if (isFinishing() || isDestroyed()) return;
                liveRandomFetchInFlight = false;
                activeRandomCallback = null;
                setShuffleFabLoading(false);
                if (!gallery.isValid()) {
                    showRandomErrorOverlay();
                } else if (masterLayout != null) {
                    randomErrorSnackbar = Snackbar.make(masterLayout, R.string.meta_random_failed, Snackbar.LENGTH_LONG);
                    randomErrorSnackbar.setAction(R.string.retry, v -> requestNextRandomGallery(false));
                    randomErrorSnackbar.show();
                }
            }
        };
        activeRandomCallback = callback;
        RandomGalleryPool.getInstance().requestNext(this, callback);
    }

    private void requestNextRandomFavorite(boolean initialScreen) {
        if (liveRandomFetchInFlight) return;
        dismissRandomSnackbar();
        if (initialScreen) {
            showRandomLoadingOverlay();
        } else {
            setShuffleFabLoading(true);
        }
        liveRandomFetchInFlight = true;
        final int excludeId = gallery.isValid() ? gallery.getId() : -1;
        ioExecutor.execute(() -> {
            Gallery resolved = pickRandomFavoriteBlocking(excludeId);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                liveRandomFetchInFlight = false;
                setShuffleFabLoading(false);
                if (resolved != null && resolved.isValid()) {
                    hideRandomStateOverlay();
                    if (!gallery.isValid()) {
                        isLocal = false;
                        loadGallery(resolved, 0);
                        recordHistoryAsync(resolved);
                        supportInvalidateOptionsMenu();
                    } else {
                        swapToGallery(resolved);
                    }
                } else if (!gallery.isValid()) {
                    showRandomErrorOverlay();
                } else if (masterLayout != null) {
                    randomErrorSnackbar = Snackbar.make(masterLayout, R.string.meta_random_failed, Snackbar.LENGTH_LONG);
                    randomErrorSnackbar.setAction(R.string.retry, v -> requestNextRandomFavorite(false));
                    randomErrorSnackbar.show();
                }
            });
        });
    }

    @Nullable
    private Gallery pickRandomFavoriteBlocking(int excludeId) {
        int total = Queries.FavoriteTable.countFavorite();
        if (total < 1) return null;
        int randomIndex = Utility.RANDOM.nextInt(total);
        if (total > 1 && excludeId > 0) {
            for (int tries = 0; tries < 3; tries++) {
                try (android.database.Cursor probe = Queries.FavoriteTable.getAllFavoriteGalleriesCursor("", false, 1, randomIndex)) {
                    if (probe != null && probe.moveToFirst()) {
                        int idIdx = probe.getColumnIndex(Queries.GalleryTable.IDGALLERY);
                        if (idIdx >= 0 && probe.getInt(idIdx) != excludeId) break;
                    }
                }
                randomIndex = Utility.RANDOM.nextInt(total);
            }
        }
        try (android.database.Cursor c = Queries.FavoriteTable.getAllFavoriteGalleriesCursor("", false, 1, randomIndex)) {
            if (c == null || !c.moveToFirst()) return null;
            int idIdx = c.getColumnIndex(Queries.GalleryTable.IDGALLERY);
            int pagesIdx = c.getColumnIndex(Queries.GalleryTable.PAGES);
            if (idIdx < 0) return null;
            int galleryId = c.getInt(idIdx);
            String pagesStr = pagesIdx >= 0 ? c.getString(pagesIdx) : null;
            boolean isSummary = pagesStr != null && pagesStr.startsWith(Queries.GalleryTable.FAVORITE_SUMMARY_PREFIX);
            boolean isOldFormat = pagesStr != null && pagesStr.contains(";") && !pagesStr.contains("/");
            if (isSummary || isOldFormat) {
                InspectorV3 inspector = InspectorV3.galleryInspector(this, galleryId, null);
                try {
                    if (inspector.createDocument()) {
                        inspector.parseDocument();
                        List<GenericGallery> list = inspector.getGalleries();
                        if (list != null && !list.isEmpty() && list.get(0) instanceof Gallery) {
                            Gallery fresh = (Gallery) list.get(0);
                            Queries.FavoriteTable.addFavorite(fresh);
                            return fresh;
                        }
                    }
                } catch (Exception e) {
                    LogUtility.w("Random favorite online refresh failed for " + galleryId, e);
                }
                return null;
            }
            return Queries.GalleryTable.cursorToGallery(this, c);
        }
    }

    private void swapToGallery(@NonNull Gallery nextGallery) {
        metadataGeneration.incrementAndGet();
        dismissRandomSnackbar();
        hideRandomStateOverlay();
        currentResumePage = -1;
        isLocal = false;
        recordHistoryAsync(nextGallery);

        Runnable applyNext = () -> {
            if (isFinishing() || isDestroyed()) return;
            this.gallery = nextGallery;
            isLocalFavorite = Favorites.isFavorite(nextGallery);
            currentDownloadState = resolveImmediateQueueState(nextGallery);
            if (getSupportActionBar() != null) {
                applyTitle();
            }
            adapter = new GalleryAdapter(this, nextGallery, Global.getColumnCount());
            adapter.updateDownloadState(currentDownloadState);
            recycler.setAdapter(adapter);
            lookup();
            recycler.scrollToPosition(0);
            supportInvalidateOptionsMenu();
            refreshAsyncMetadata();
            if (scrollFabController != null) {
                scrollFabController.forceVisible();
            }
            animateShuffleFab(true);
            if (!isRandomFavoriteMode) {
                RandomGalleryPool.getInstance().ensureBuffered(this);
            }
        };

        if (recycler != null && FluentMotion.animatorsEnabled()) {
            recycler.animate().cancel();
            recycler.animate()
                .alpha(0.15f)
                .setDuration(110L)
                .setInterpolator(FLUENT_EASE)
                .withEndAction(() -> {
                    applyNext.run();
                    recycler.animate()
                        .alpha(1f)
                        .setDuration(160L)
                        .setInterpolator(FLUENT_EASE)
                        .start();
                })
                .start();
        } else {
            applyNext.run();
        }
    }

    private void setShuffleFabLoading(boolean loading) {
        if (shuffleFabIcon != null) {
            shuffleFabIcon.setVisibility(loading ? View.INVISIBLE : View.VISIBLE);
        }
        if (shuffleFabSpinner != null) {
            shuffleFabSpinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        }
    }

    private void showRandomLoadingOverlay() {
        if (randomStateContainer == null) return;
        randomStateContainer.animate().cancel();
        randomStateContainer.setAlpha(1f);
        randomStateContainer.setVisibility(View.VISIBLE);
        if (randomStateProgress != null) randomStateProgress.setVisibility(View.VISIBLE);
        if (randomStateMessage != null) randomStateMessage.setText(R.string.meta_random_loading);
        if (randomStateRetry != null) randomStateRetry.setVisibility(View.GONE);
    }

    private void showRandomErrorOverlay() {
        if (randomStateContainer == null) return;
        randomStateContainer.animate().cancel();
        randomStateContainer.setAlpha(1f);
        randomStateContainer.setVisibility(View.VISIBLE);
        if (randomStateProgress != null) randomStateProgress.setVisibility(View.GONE);
        if (randomStateMessage != null) randomStateMessage.setText(R.string.meta_random_failed);
        if (randomStateRetry != null) randomStateRetry.setVisibility(View.VISIBLE);
    }

    private void hideRandomStateOverlay() {
        if (randomStateContainer == null || randomStateContainer.getVisibility() != View.VISIBLE) return;
        randomStateContainer.animate().cancel();
        if (FluentMotion.animatorsEnabled()) {
            randomStateContainer.animate()
                .alpha(0f)
                .setDuration(160L)
                .setInterpolator(FLUENT_EASE)
                .withEndAction(() -> randomStateContainer.setVisibility(View.GONE))
                .start();
        } else {
            randomStateContainer.setVisibility(View.GONE);
        }
    }

    private void dismissRandomSnackbar() {
        if (randomErrorSnackbar != null && randomErrorSnackbar.isShown()) {
            randomErrorSnackbar.dismiss();
            randomErrorSnackbar = null;
        }
    }

    private void animateShuffleFab(boolean show) {
        if (!isRandomMode || shuffleFab == null) return;
        shuffleFab.animate().cancel();
        float hideOffset = (shuffleFab.getHeight() > 0 ? shuffleFab.getHeight() : ThemeHelper.dp(this, 52))
            + ThemeHelper.dp(this, 24);
        if (!FluentMotion.animatorsEnabled()) {
            shuffleFab.setTranslationY(show ? 0f : hideOffset);
            shuffleFab.setScaleX(show ? 1f : 0.85f);
            shuffleFab.setScaleY(show ? 1f : 0.85f);
            shuffleFab.setAlpha(show ? 1f : 0f);
            shuffleFab.setClickable(show);
            shuffleFab.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
            return;
        }
        if (show) {
            shuffleFab.setVisibility(View.VISIBLE);
            shuffleFab.setClickable(true);
            shuffleFab.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(FLUENT_EASE)
                .start();
        } else {
            shuffleFab.setClickable(false);
            shuffleFab.animate()
                .translationY(hideOffset)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .alpha(0f)
                .setDuration(160L)
                .setInterpolator(FLUENT_EASE)
                .start();
        }
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private GenericGallery extractGallery(@NonNull Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(getPackageName() + ".GALLERY", GenericGallery.class);
        }
        return intent.getParcelableExtra(getPackageName() + ".GALLERY");
    }

    @Override
    public void finish() {
        super.finish();
        FluentMotion.applyGalleryCloseTransition(this);
    }

    @Override
    protected void onDestroy() {
        DownloadQueue.removeObserver(downloadObserver);
        if (activeRandomCallback != null) {
            RandomGalleryPool.getInstance().cancelPending(activeRandomCallback);
            activeRandomCallback = null;
        }
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private boolean tryLoadFromURL() {
        Uri data = getIntent().getData();
        if (data != null && data.getPathSegments().size() >= 2) {
            List<String> params = data.getPathSegments();
            LogUtility.d(params.size() + ": " + params);
            int id;
            try {
                id = Integer.parseInt(params.get(1));
            } catch (NumberFormatException ignore) {
                return false;
            }
            if (params.size() > 2) {
                try {
                    zoom = Integer.parseInt(params.get(2));
                } catch (NumberFormatException e) {
                    LogUtility.e(e.getLocalizedMessage(), e);
                    zoom = 0;
                }
            }
            InspectorV3.galleryInspector(this, id, new InspectorV3.DefaultInspectorResponse() {
                @Override
                public void onSuccess(List<GenericGallery> galleries) {
                    if (!galleries.isEmpty()) {
                        Intent intent = new Intent(GalleryActivity.this, GalleryActivity.class);
                        intent.putExtra(getPackageName() + ".GALLERY", galleries.get(0));
                        intent.putExtra(getPackageName() + ".ZOOM", zoom);
                        startActivity(intent);
                    }
                    finish();
                }
            }).start();
            return true;
        }
        return false;
    }

    private void lookup() {
        CustomGridLayoutManager manager = (CustomGridLayoutManager) recycler.getLayoutManager();
        GalleryAdapter currentAdapter = (GalleryAdapter) recycler.getAdapter();
        Objects.requireNonNull(manager).setSpanSizeLookup(new CustomGridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return currentAdapter == null ? 0 : (currentAdapter.positionToType(position) == GalleryAdapter.Type.PAGE ? 1 : manager.getSpanCount());
            }
        });
    }

    private void loadGallery(GenericGallery gall, int zoom) {
        this.gallery = gall;
        currentDownloadState = resolveImmediateQueueState(gall);
        if (getSupportActionBar() != null) {
            applyTitle();
        }
        adapter = new GalleryAdapter(this, gallery, Global.getColumnCount());
        adapter.updateDownloadState(currentDownloadState);
        recycler.setAdapter(adapter);
        lookup();
        refreshAsyncMetadata();
        if (zoom > 0 && Global.getDownloadPolicy() != Global.DataUsageType.NONE) {
            startReaderAtPage(zoom);
        }
    }

    @NonNull
    private GalleryDownloadTileState resolveImmediateQueueState(@NonNull GenericGallery g) {
        GalleryDownloaderV2 active = DownloadQueue.findById(g.getId());
        if (active != null && active.getStatus() != GalleryDownloaderV2.Status.CANCELED) {
            return GalleryDownloadTileState.resolve(
                g.isLocal(),
                active.getStatus(),
                active.getDownloadedCount(),
                active.getTotalPage(),
                false,
                0,
                g.getPageCount()
            );
        }
        return g.isLocal()
            ? GalleryDownloadTileState.saved(g.getPageCount())
            : GalleryDownloadTileState.idle();
    }

    /**
     * Loads resume bookmark, reading status, and local folder/download completion off the UI thread.
     */
    private void refreshAsyncMetadata() {
        final int requestGen = metadataGeneration.incrementAndGet();
        final int galleryId = gallery.getId();
        final boolean localFlag = gallery instanceof LocalGallery;
        final int expectedPages = gallery.getPageCount();
        final String title = gallery.getTitle();
        ioExecutor.execute(() -> {
            if (requestGen != metadataGeneration.get()) return;
            int resumePage = galleryId > 0 ? Queries.ResumeTable.pageFromId(galleryId) : -1;
            Status status = galleryId > 0 ? Queries.StatusMangaTable.getStatus(galleryId) : StatusManager.getByName(StatusManager.DEFAULT_STATUS);
            GalleryFolder folder = null;
            try {
                if (localFlag) {
                    folder = gallery.getGalleryFolder();
                } else if (Global.hasStoragePermission(GalleryActivity.this)) {
                    if (galleryId > 0) {
                        File f = Global.findGalleryFolder(GalleryActivity.this, galleryId);
                        if (f != null) folder = new GalleryFolder(f);
                    } else if (title != null && !title.isEmpty()) {
                        folder = new GalleryFolder(title);
                    }
                }
            } catch (IllegalArgumentException ignore) {
                folder = null;
            }
            GalleryDownloaderV2 activeDownloader = DownloadQueue.findById(galleryId);
            boolean pendingDbDownload = galleryId > 0 && Queries.DownloadTable.isDownloading(galleryId);
            int onDiskPages = folder != null ? folder.getPageCount() : 0;
            GalleryDownloadTileState resolvedDownload = GalleryDownloadTileState.resolve(
                localFlag,
                activeDownloader != null ? activeDownloader.getStatus() : null,
                activeDownloader != null ? activeDownloader.getDownloadedCount() : 0,
                activeDownloader != null ? activeDownloader.getTotalPage() : 0,
                pendingDbDownload,
                onDiskPages,
                expectedPages
            );
            final GalleryFolder resolvedFolder = folder;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || requestGen != metadataGeneration.get()) return;
                currentResumePage = resumePage;
                currentDownloadState = resolvedDownload;
                if (adapter != null) {
                    adapter.updateAsyncMeta(resumePage, status, resolvedFolder, resolvedDownload);
                }
            });
        });
    }

    public void startReaderAtPage(int page) {
        if (!gallery.isLocal() && Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            Toast.makeText(this, R.string.enable_network_to_continue, Toast.LENGTH_SHORT).show();
            return;
        }
        int clamped = Math.max(1, Math.min(Math.max(1, gallery.getPageCount()), page));
        Intent intent = new Intent(this, ZoomActivity.class);
        intent.putExtra(getPackageName() + ".GALLERY", gallery);
        if (adapter != null) {
            intent.putExtra(getPackageName() + ".DIRECTORY", adapter.getDirectory());
        }
        intent.putExtra(getPackageName() + ".PAGE", clamped);
        startActivity(intent);
        FluentMotion.applyChildOpenTransition(this);
    }

    public void onDownloadTileClicked() {
        if (!gallery.isValid() || gallery.getId() <= 0) return;
        GalleryDownloaderV2 active = DownloadQueue.findById(gallery.getId());
        switch (currentDownloadState.phase) {
            case SAVED:
                Toast.makeText(this, R.string.meta_gallery_download_already_saved, Toast.LENGTH_SHORT).show();
                break;
            case QUEUED:
                showManageDownloadDialog(active, true);
                break;
            case DOWNLOADING:
                if (active != null) {
                    active.setStatus(GalleryDownloaderV2.Status.PAUSED);
                    postDownloadState(
                        new GalleryDownloadTileState(
                            GalleryDownloadTileState.Phase.PAUSED,
                            active.getPercentage(),
                            active.getDownloadedCount(),
                            active.getTotalPage()
                        ),
                        false
                    );
                }
                break;
            case PAUSED:
                resumeActiveOrPendingDownload(active);
                break;
            case IDLE:
            default:
                downloadFullGallery();
                break;
        }
    }

    public boolean onDownloadTileLongClicked() {
        if (!gallery.isValid() || gallery.getId() <= 0) return false;
        GalleryDownloaderV2 active = DownloadQueue.findById(gallery.getId());
        if (currentDownloadState.phase == GalleryDownloadTileState.Phase.QUEUED
            || currentDownloadState.phase == GalleryDownloadTileState.Phase.DOWNLOADING
            || currentDownloadState.phase == GalleryDownloadTileState.Phase.PAUSED) {
            showManageDownloadDialog(active, currentDownloadState.phase != GalleryDownloadTileState.Phase.PAUSED);
            return true;
        }
        if (!gallery.isLocal() && gallery instanceof Gallery) {
            openRangeDownload();
            return true;
        }
        return false;
    }

    private void resumeActiveOrPendingDownload(@Nullable GalleryDownloaderV2 active) {
        if (active != null) {
            active.setStatus(GalleryDownloaderV2.Status.NOT_STARTED);
            DownloadQueue.givePriority(active);
            DownloadGalleryV2.startWork(this);
            postDownloadState(GalleryDownloadTileState.queued(), false);
        } else if (!gallery.isLocal() && gallery instanceof Gallery) {
            downloadFullGallery();
        }
    }

    private void showManageDownloadDialog(@Nullable GalleryDownloaderV2 active, boolean canPause) {
        String primaryLabel = getString(canPause ? R.string.meta_gallery_download_pause : R.string.meta_gallery_download_resume);
        String cancelLabel = getString(R.string.meta_gallery_download_cancel);
        new MaterialAlertDialogBuilder(this)
            .setTitle(R.string.meta_gallery_download_manage_title)
            .setItems(new String[]{primaryLabel, cancelLabel}, (dialog, which) -> {
                if (which == 0) {
                    if (canPause) {
                        if (active != null) {
                            active.setStatus(GalleryDownloaderV2.Status.PAUSED);
                            postDownloadState(
                                new GalleryDownloadTileState(
                                    GalleryDownloadTileState.Phase.PAUSED,
                                    active.getPercentage(),
                                    active.getDownloadedCount(),
                                    active.getTotalPage()
                                ),
                                false
                            );
                        }
                    } else {
                        resumeActiveOrPendingDownload(active);
                    }
                } else if (which == 1) {
                    if (active != null) {
                        DownloadQueue.remove(active, true);
                    } else {
                        final int gid = gallery.getId();
                        ioExecutor.execute(() -> Queries.DownloadTable.removeGallery(gid));
                    }
                    postDownloadState(GalleryDownloadTileState.idle(), true);
                    Toast.makeText(this, R.string.meta_gallery_download_cancelled, Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton(R.string.cancel, null)
            .show();
    }

    public void downloadFullGallery() {
        if (gallery.isLocal() || !(gallery instanceof Gallery)) return;
        if (!Global.hasStoragePermission(this)) {
            requestStorage(REQ_STORAGE_FULL_DOWNLOAD);
            return;
        }
        if (DownloadQueue.findById(gallery.getId()) != null) {
            return;
        }
        DownloadGalleryV2.downloadGallery(this, (Gallery) gallery);
        postDownloadState(GalleryDownloadTileState.queued(), false);
    }

    public void openRangeDownload() {
        if (gallery.isLocal() || !(gallery instanceof Gallery)) return;
        if (!Global.hasStoragePermission(this)) {
            requestStorage(REQ_STORAGE_RANGE_DOWNLOAD);
            return;
        }
        new RangeSelector(this, (Gallery) gallery, () -> postDownloadState(GalleryDownloadTileState.queued(), false)).show();
    }

    public void shareCurrentGallery() {
        if (!gallery.isValid()) return;
        Global.shareGallery(this, gallery);
    }

    public void openRelatedGalleries() {
        if (!gallery.isValid() || gallery.getId() <= 0) return;
        if (!NetworkUtil.isOnline(this) || Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            Toast.makeText(this, R.string.meta_gallery_offline_related, Toast.LENGTH_SHORT).show();
            return;
        }
        List<SimpleGallery> seed = new ArrayList<>();
        if (!gallery.isLocal() && gallery instanceof Gallery) {
            Gallery online = (Gallery) gallery;
            if (online.isRelatedLoaded()) {
                seed.addAll(online.getRelated());
            }
        }
        TagList tagList = GalleryCardBinder.extractTags(gallery);
        List<Tag> sourceTags = tagList != null
            ? new ArrayList<>(tagList.getAllTagsList())
            : new ArrayList<>();
        Language sourceLanguage = GalleryCardBinder.extractLanguage(gallery, tagList);
        Intent intent = RelatedGalleriesActivity.createIntent(
            this,
            gallery.getId(),
            seed,
            gallery.getTitle(),
            sourceTags,
            sourceLanguage
        );
        startActivity(intent);
        FluentMotion.applyChildOpenTransition(this);
    }

    public void openComments() {
        if (!gallery.isValid() || gallery.getId() <= 0) return;
        if (!NetworkUtil.isOnline(this) || Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            Toast.makeText(this, R.string.meta_gallery_offline_comments, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, CommentActivity.class);
        i.putExtra(getPackageName() + ".GALLERYID", gallery.getId());
        startActivity(i);
        FluentMotion.applyChildOpenTransition(this);
    }

    public void toggleBookmark() {
        final int id = gallery.getId();
        if (id <= 0) return;
        final boolean clearing = currentResumePage > 0;
        ioExecutor.execute(() -> {
            if (clearing) {
                Queries.ResumeTable.remove(id);
            } else {
                Queries.ResumeTable.insert(id, 1);
            }
            int updated = clearing ? -1 : 1;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                currentResumePage = updated;
                if (adapter != null) adapter.updateResumePage(updated);
                Toast.makeText(
                    this,
                    clearing ? getString(R.string.meta_gallery_bookmark_cleared)
                        : getString(R.string.meta_gallery_bookmarked_at, 1),
                    Toast.LENGTH_SHORT
                ).show();
            });
        });
    }

    public void openStatusPicker() {
        updateStatus();
    }

    public void setColumnCount(int newColCount) {
        int clamped = Math.max(1, Math.min(4, newColCount));
        CustomGridLayoutManager manager = (CustomGridLayoutManager) recycler.getLayoutManager();
        if (manager == null) return;
        if (manager.getSpanCount() == clamped && Global.getColumnCount() == clamped) return;

        int pos = manager.findFirstVisibleItemPosition();
        Global.updateColumnCount(this, clamped);

        if (FluentMotion.animatorsEnabled()) {
            AutoTransition tr = new AutoTransition();
            tr.setDuration(190L);
            tr.setInterpolator(new FastOutSlowInInterpolator());
            TransitionManager.beginDelayedTransition(recycler, tr);
        }

        recycler.setLayoutManager(new CustomGridLayoutManager(this, clamped));
        if (adapter != null) {
            adapter.setColCount(clamped);
            recycler.setAdapter(adapter);
            lookup();
            if (pos > 0) recycler.scrollToPosition(pos);
        }
    }

    private void applyTitle() {
        ActionBar actionBar = getSupportActionBar();
        final String title = gallery.getTitle();
        if (actionBar == null) return;
        actionBar.setTitle("");
        toolbar.setOnLongClickListener(v -> {
            CopyToClipboardActivity.copyTextToClipboard(GalleryActivity.this, title);
            Toast.makeText(GalleryActivity.this, R.string.title_copied_to_clipboard, Toast.LENGTH_SHORT).show();
            return true;
        });
        recycler.clearOnScrollListeners();
        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            private int lastPrefetchedEnd = -1;

            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (isRandomMode && scrollFabController != null) {
                    ScrollFabVisibilityController.Action fabAction = scrollFabController.onScrolled(dy);
                    if (fabAction == ScrollFabVisibilityController.Action.HIDE) {
                        animateShuffleFab(false);
                    } else if (fabAction == ScrollFabVisibilityController.Action.SHOW) {
                        animateShuffleFab(true);
                    }
                }
                CustomGridLayoutManager lm = (CustomGridLayoutManager) recyclerView.getLayoutManager();
                if (lm == null) return;
                boolean scrolledPastHeader = lm.findFirstVisibleItemPosition() > 0;
                actionBar.setTitle(scrolledPastHeader ? title : "");
                if (adapter != null) {
                    int lastVisible = lm.findLastVisibleItemPosition();
                    if (lastVisible != RecyclerView.NO_POSITION && lastVisible + 10 > lastPrefetchedEnd) {
                        int start = Math.max(1, Math.max(lastVisible + 1, lastPrefetchedEnd + 1));
                        int end = Math.min(gallery.getPageCount(), lastVisible + 10);
                        adapter.prefetchPreviewRange(start, end);
                        lastPrefetchedEnd = end;
                    }
                }
            }
        });
    }

    @Override
    protected int getPortraitColumnCount() {
        return 0;
    }

    @Override
    protected int getLandscapeColumnCount() {
        return 0;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.gallery, menu);
        isLocalFavorite = Favorites.isFavorite(gallery);

        MenuItem favItem = menu.findItem(R.id.favorite_manager);
        if (favItem != null) {
            favItem.setIcon(isLocalFavorite ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
        }
        menuItemsVisible(menu);
        Utility.tintMenu(this, menu);
        return true;
    }

    private void menuItemsVisible(Menu menu) {
        boolean hasValidId = gallery.isValid() && gallery.getId() > 0;
        MenuItem fav = menu.findItem(R.id.favorite_manager);
        if (fav != null) fav.setVisible(hasValidId);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            int savedCols = Global.getColumnCount();
            CustomGridLayoutManager lm = (CustomGridLayoutManager) recycler.getLayoutManager();
            if (lm != null && lm.getSpanCount() != savedCols) {
                setColumnCount(savedCols);
            }
            refreshAsyncMetadata();
        }
        supportInvalidateOptionsMenu();
    }

    @Override
    public boolean onOptionsItemSelected(final MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.favorite_manager) {
            toggleFavoriteMenuItem(item);
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void toggleFavoriteMenuItem(@NonNull MenuItem item) {
        if (!gallery.isValid() || gallery.getId() <= 0) return;
        boolean targetFavorite = !isLocalFavorite;
        item.setEnabled(false);
        if (gallery instanceof Gallery) {
            Favorites.setFavorite(this, (Gallery) gallery, targetFavorite, (outcome, favorite) -> {
                item.setEnabled(true);
                Favorites.toastOutcome(this, outcome);
                if (!outcome.isSuccess()) return;
                applyFavoriteIconState(item, favorite);
            });
            return;
        }
        if (!targetFavorite) {
            Favorites.removeFavoriteOnlineOrLocal(this, gallery.getId(), (outcome, favorite) -> {
                item.setEnabled(true);
                Favorites.toastOutcome(this, outcome);
                if (!outcome.isSuccess()) return;
                applyFavoriteIconState(item, favorite);
            });
            return;
        }
        if (!NetworkUtil.isOnline(this) || Global.getDownloadPolicy() == Global.DataUsageType.NONE) {
            item.setEnabled(true);
            Toast.makeText(this, R.string.meta_gallery_offline_favorite, Toast.LENGTH_SHORT).show();
            return;
        }
        InspectorV3.galleryInspector(this, gallery.getId(), new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                if (galleries == null || galleries.isEmpty() || !(galleries.get(0) instanceof Gallery)) {
                    runOnUiThread(() -> {
                        item.setEnabled(true);
                        Toast.makeText(GalleryActivity.this, R.string.favorite_update_failed, Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                Gallery online = (Gallery) galleries.get(0);
                Favorites.setFavorite(GalleryActivity.this, online, true, (outcome, favorite) -> {
                    item.setEnabled(true);
                    Favorites.toastOutcome(GalleryActivity.this, outcome);
                    if (!outcome.isSuccess()) return;
                    applyFavoriteIconState(item, favorite);
                });
            }

            @Override
            public void onFailure(Exception e) {
                runOnUiThread(() -> {
                    item.setEnabled(true);
                    Toast.makeText(GalleryActivity.this, R.string.unable_to_connect_to_the_site, Toast.LENGTH_SHORT).show();
                });
            }
        }).start();
    }

    private void applyFavoriteIconState(@NonNull MenuItem item, boolean favorite) {
        isLocalFavorite = favorite;
        item.setIcon(isLocalFavorite ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
        Global.setTint(this, item.getIcon());
    }

    private void updateStatus() {
        ioExecutor.execute(() -> {
            List<String> statuses = StatusManager.getNames();
            String currentName = Queries.StatusMangaTable.getStatus(gallery.getId()).name;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                statusString = currentName;
                MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
                ArrayAdapter<String> listAdapter = new ArrayAdapter<>(this, android.R.layout.select_dialog_singlechoice, statuses) {
                    @NonNull
                    @Override
                    public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                        CheckedTextView textView = (CheckedTextView) super.getView(position, convertView, parent);
                        textView.setTextColor(StatusManager.getByName(statuses.get(position)).opaqueColor());
                        return textView;
                    }
                };
                builder.setSingleChoiceItems(listAdapter, statuses.indexOf(statusString), (dialog, which) -> statusString = statuses.get(which));
                builder
                    .setNeutralButton(R.string.add, (dialog, which) -> createNewStatusDialog())
                    .setNegativeButton(R.string.remove_status, (dialog, which) ->
                        ioExecutor.execute(() -> {
                            Queries.StatusMangaTable.remove(gallery.getId());
                            refreshAsyncMetadata();
                        }))
                    .setPositiveButton(R.string.ok, (dialog, which) -> {
                        final String chosen = statusString;
                        ioExecutor.execute(() -> {
                            Queries.StatusMangaTable.insert(gallery, chosen);
                            refreshAsyncMetadata();
                        });
                    })
                    .setTitle(R.string.change_status_title)
                    .show();
            });
        });
    }

    private void createNewStatusDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        LinearLayout layout = (LinearLayout) View.inflate(this, R.layout.dialog_add_status, null);
        EditText name = layout.findViewById(R.id.name);
        Button btnColor = layout.findViewById(R.id.color);
        LinearLayout swatchRow = layout.findViewById(R.id.status_swatch_row);
        newStatusColor = FluentDialogs.CURATED_STATUS_SWATCHES[0];
        btnColor.setBackgroundColor(newStatusColor);
        FluentDialogs.populateColorSwatches(this, swatchRow, newStatusColor, chosen -> {
            newStatusColor = chosen;
            btnColor.setBackgroundColor(chosen);
        });
        btnColor.setOnClickListener(v -> new AmbilWarnaDialog(GalleryActivity.this, newStatusColor, false, new AmbilWarnaDialog.OnAmbilWarnaListener() {
            @Override
            public void onCancel(AmbilWarnaDialog dialog) {
            }

            @Override
            public void onOk(AmbilWarnaDialog dialog, int color) {
                if (color == Color.WHITE || color == Color.BLACK) {
                    Toast.makeText(GalleryActivity.this, R.string.invalid_color_selected, Toast.LENGTH_SHORT).show();
                    return;
                }
                newStatusColor = color;
                btnColor.setBackgroundColor(color);
                FluentDialogs.populateColorSwatches(GalleryActivity.this, swatchRow, color, chosen -> {
                    newStatusColor = chosen;
                    btnColor.setBackgroundColor(chosen);
                });
            }
        }).show());
        builder.setView(layout);
        builder.setTitle(R.string.create_new_status);
        builder.setPositiveButton(R.string.ok, (dialog, which) -> {
            String newName = name.getText().toString();
            if (newName.length() < 2) {
                Toast.makeText(this, R.string.name_too_short, Toast.LENGTH_SHORT).show();
                return;
            }
            if (StatusManager.getByName(newName) != null) {
                Toast.makeText(this, R.string.duplicated_name, Toast.LENGTH_SHORT).show();
                return;
            }
            final int chosenColor = newStatusColor;
            ioExecutor.execute(() -> {
                Status status = StatusManager.add(newName, chosenColor);
                Queries.StatusMangaTable.insert(gallery, status);
                refreshAsyncMetadata();
            });
        });
        builder.setNegativeButton(R.string.cancel, (dialog, which) -> updateStatus());
        builder.setOnCancelListener(dialog -> updateStatus());
        builder.show();
    }

    public void openOnlineVersion() {
        if (!isLocal || !gallery.isValid()) return;
        toInternet();
    }

    private void toInternet() {
        refresher.setEnabled(true);
        refresher.setRefreshing(true);
        InspectorV3.galleryInspector(this, gallery.getId(), new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                runOnUiThread(() -> {
                    if (refresher != null) {
                        refresher.setRefreshing(false);
                        refresher.setEnabled(false);
                    }
                });
                if (galleries.isEmpty()) return;
                Intent intent = new Intent(GalleryActivity.this, GalleryActivity.class);
                LogUtility.d(galleries.get(0).toString());
                intent.putExtra(getPackageName() + ".GALLERY", galleries.get(0));
                runOnUiThread(() -> {
                    startActivity(intent);
                    FluentMotion.applyGalleryOpenTransition(GalleryActivity.this);
                });
            }

            @Override
            public void onFailure(Exception e) {
                runOnUiThread(() -> {
                    if (refresher != null) {
                        refresher.setRefreshing(false);
                        refresher.setEnabled(false);
                    }
                    Toast.makeText(GalleryActivity.this, R.string.unable_to_connect_to_the_site, Toast.LENGTH_SHORT).show();
                });
            }
        }).start();
    }

    private void requestStorage(int requestCode) {
        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}, requestCode);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Global.initStorage(this);
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (requestCode == REQ_STORAGE_FULL_DOWNLOAD) {
                downloadFullGallery();
            } else if (requestCode == REQ_STORAGE_RANGE_DOWNLOAD) {
                openRangeDownload();
            }
        }
    }
}
