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
import androidx.core.content.FileProvider;
import androidx.core.widget.ImageViewCompat;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.maxwai.nclientv3.adapters.GalleryAdapter;
import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.RandomGalleryPool;
import com.maxwai.nclientv3.api.SimpleGallery;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.local.LocalGallery;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.async.downloader.DownloadGalleryV2;
import com.maxwai.nclientv3.components.activities.BaseActivity;
import com.maxwai.nclientv3.components.status.Status;
import com.maxwai.nclientv3.components.status.StatusManager;
import com.maxwai.nclientv3.components.views.RangeSelector;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.files.GalleryFolder;
import com.maxwai.nclientv3.settings.AuthRequest;
import com.maxwai.nclientv3.settings.Favorites;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ScrollFabVisibilityController;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;
import yuku.ambilwarna.AmbilWarnaDialog;

public class GalleryActivity extends BaseActivity {
    public static final String EXTRA_RANDOM_MODE = "com.meta.reader.RANDOM_MODE";
    private static final String STATE_RANDOM_MODE = "meta_state_random_mode";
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
    private GenericGallery gallery = Gallery.emptyGallery();
    private boolean isLocal;
    private boolean isRandomMode;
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
    private final AtomicInteger metadataGeneration = new AtomicInteger(0);
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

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
        } else {
            isRandomMode = getIntent().getBooleanExtra(EXTRA_RANDOM_MODE, false);
        }

        if (Global.useRtl()) recycler.setRotationY(180);
        refresher.setEnabled(false);
        recycler.setLayoutManager(new CustomGridLayoutManager(this, Global.getColumnCount()));
        Global.applyFastScroller(recycler);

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
                actionBar.setTitle(R.string.random_manga);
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
        if (isRandomMode) {
            RandomGalleryPool.getInstance().ensureBuffered(this);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_RANDOM_MODE, isRandomMode);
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
        Gallery instant = RandomGalleryPool.getInstance().pollImmediate(this);
        if (instant != null) {
            swapToGallery(instant);
            return;
        }
        requestNextRandomGallery(!gallery.isValid());
    }

    private void requestNextRandomGallery(boolean initialScreen) {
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
            if (getSupportActionBar() != null) {
                applyTitle();
            }
            adapter = new GalleryAdapter(this, nextGallery, Global.getColumnCount());
            recycler.setAdapter(adapter);
            lookup();
            recycler.scrollToPosition(0);
            supportInvalidateOptionsMenu();
            refreshAsyncMetadata();
            if (scrollFabController != null) {
                scrollFabController.forceVisible();
            }
            animateShuffleFab(true);
            RandomGalleryPool.getInstance().ensureBuffered(this);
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
        if (getSupportActionBar() != null) {
            applyTitle();
        }
        adapter = new GalleryAdapter(this, gallery, Global.getColumnCount());
        recycler.setAdapter(adapter);
        lookup();
        refreshAsyncMetadata();
        if (zoom > 0 && Global.getDownloadPolicy() != Global.DataUsageType.NONE) {
            startReaderAtPage(zoom);
        }
    }

    /**
     * Loads resume bookmark, reading status, and local folder availability off the UI thread.
     */
    private void refreshAsyncMetadata() {
        final int requestGen = metadataGeneration.incrementAndGet();
        final int galleryId = gallery.getId();
        final boolean localFlag = gallery instanceof LocalGallery;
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
            final GalleryFolder resolvedFolder = folder;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || requestGen != metadataGeneration.get()) return;
                currentResumePage = resumePage;
                if (adapter != null) {
                    adapter.updateAsyncMeta(resumePage, status, resolvedFolder);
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

    public void downloadFullGallery() {
        if (gallery.isLocal() || !(gallery instanceof Gallery)) return;
        if (!Global.hasStoragePermission(this)) {
            requestStorage(REQ_STORAGE_FULL_DOWNLOAD);
            return;
        }
        DownloadGalleryV2.downloadGallery(this, (Gallery) gallery);
        Toast.makeText(this, R.string.meta_gallery_download_queued, Toast.LENGTH_SHORT).show();
    }

    public void openRangeDownload() {
        if (gallery.isLocal() || !(gallery instanceof Gallery)) return;
        if (!Global.hasStoragePermission(this)) {
            requestStorage(REQ_STORAGE_RANGE_DOWNLOAD);
            return;
        }
        new RangeSelector(this, (Gallery) gallery).show();
    }

    public void openRelatedGalleries() {
        if (gallery.isLocal() || !(gallery instanceof Gallery)) return;
        Gallery online = (Gallery) gallery;
        List<com.maxwai.nclientv3.api.SimpleGallery> seed = online.isRelatedLoaded()
            ? new ArrayList<>(online.getRelated())
            : new ArrayList<>();
        List<com.maxwai.nclientv3.api.components.Tag> sourceTags = online.hasGalleryData()
            ? new ArrayList<>(online.getGalleryData().getTags().getAllTagsList())
            : new ArrayList<>();
        if (seed.isEmpty() && sourceTags.isEmpty()) return;
        Intent intent = RelatedGalleriesActivity.createIntent(
            this,
            online.getId(),
            seed,
            gallery.getTitle(),
            sourceTags,
            online.getLanguage()
        );
        startActivity(intent);
        FluentMotion.applyChildOpenTransition(this);
    }

    public void openComments() {
        if (!gallery.isValid() || gallery.getId() <= 0) return;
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
        boolean isLogged = Login.isLogged();
        boolean isValidOnline = gallery.isValid() && !isLocal;
        MenuItem fav = menu.findItem(R.id.favorite_manager);
        if (fav != null) fav.setVisible(isValidOnline);
        MenuItem torrent = menu.findItem(R.id.download_torrent);
        if (torrent != null) torrent.setVisible(isLogged && isValidOnline);
        MenuItem share = menu.findItem(R.id.share);
        if (share != null) share.setVisible(gallery.isValid());
        MenuItem online = menu.findItem(R.id.load_internet);
        if (online != null) online.setVisible(isLocal && gallery.isValid());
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
        if (id == R.id.download_torrent) downloadTorrent();
        else if (id == R.id.load_internet) toInternet();
        else if (id == R.id.manage_status) updateStatus();
        else if (id == R.id.share) Global.shareGallery(this, gallery);
        else if (id == R.id.favorite_manager) {
            boolean targetFavorite = !isLocalFavorite;
            item.setEnabled(false);
            Favorites.setFavorite(this, (Gallery) gallery, targetFavorite, (outcome, favorite) -> {
                item.setEnabled(true);
                Favorites.toastOutcome(this, outcome);
                if (!outcome.isSuccess()) return;
                isLocalFavorite = favorite;
                item.setIcon(isLocalFavorite ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
                Global.setTint(this, item.getIcon());
            });
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void downloadTorrent() {
        if (!Global.hasStoragePermission(this)) return;

        String url = String.format(Locale.US, Utility.getBaseUrl() + "g/%d/download", gallery.getId());
        String referer = String.format(Locale.US, Utility.getBaseUrl() + "g/%d/", gallery.getId());

        new AuthRequest(referer, url, new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                GalleryActivity.this.runOnUiThread(() ->
                    Toast.makeText(GalleryActivity.this, R.string.failed, Toast.LENGTH_SHORT).show());
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                File file = new File(Global.TORRENTFOLDER, gallery.getId() + ".torrent");
                Utility.writeStreamToFile(response.body().byteStream(), file);
                Intent intent = new Intent(Intent.ACTION_VIEW);
                Uri torrentUri = FileProvider.getUriForFile(GalleryActivity.this,
                    GalleryActivity.this.getPackageName() + ".provider", file);
                intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.setDataAndType(torrentUri, "application/x-bittorrent");
                try {
                    GalleryActivity.this.startActivity(intent);
                } catch (RuntimeException ignore) {
                    runOnUiThread(() -> Toast.makeText(GalleryActivity.this, R.string.failed, Toast.LENGTH_SHORT).show());
                }
                file.deleteOnExit();
            }
        }).setMethod("GET", null).start();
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
        do {
            newStatusColor = Utility.RANDOM.nextInt() | 0xff000000;
        } while (newStatusColor == Color.BLACK || newStatusColor == Color.WHITE);
        btnColor.setBackgroundColor(newStatusColor);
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

    private void toInternet() {
        refresher.setEnabled(true);
        InspectorV3.galleryInspector(this, gallery.getId(), new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                if (galleries.isEmpty()) return;
                Intent intent = new Intent(GalleryActivity.this, GalleryActivity.class);
                LogUtility.d(galleries.get(0).toString());
                intent.putExtra(getPackageName() + ".GALLERY", galleries.get(0));
                runOnUiThread(() -> {
                    startActivity(intent);
                    FluentMotion.applyChildOpenTransition(GalleryActivity.this);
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
