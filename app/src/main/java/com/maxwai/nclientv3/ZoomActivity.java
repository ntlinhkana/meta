package com.maxwai.nclientv3;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.bumptech.glide.Priority;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.adapters.GalleryCardBinder;
import com.maxwai.nclientv3.adapters.WebtoonAdapter;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.components.views.ZoomFragment;
import com.maxwai.nclientv3.components.widgets.CustomLinearLayoutManager;
import com.maxwai.nclientv3.files.GalleryFolder;
import com.maxwai.nclientv3.files.PageFile;
import com.maxwai.nclientv3.settings.DefaultDialogs;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.SavedImageConfig;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.GalleryTagClassifier;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.PageImageSaver;
import com.maxwai.nclientv3.utility.ReaderHudScrollStateMachine;
import com.maxwai.nclientv3.utility.ReaderPagePrefetcher;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ZoomActivity extends GeneralActivity {
    private static final String VOLUME_SIDE_KEY = "volumeSide";
    private static final String SCROLL_TYPE_KEY = "zoomScrollType";
    private static final long HUD_HIDE_DURATION_MS = 195L;
    private static final long HUD_SHOW_DURATION_MS = 210L;
    private static final long PROGRAMMATIC_SCROLL_GRACE_MS = 400L;
    private static final float TOP_OVERLAY_VISIBLE_ALPHA = 0.95f;
    private static final FastOutSlowInInterpolator FLUENT_EASE = new FastOutSlowInInterpolator();

    private GenericGallery gallery;
    private int actualPage = 0;
    private int bookmarkedPage = -1;
    private int measuredTopBarHeight = 0;
    private boolean initialWebtoonSpacerAligned = false;

    private final ReaderHudScrollStateMachine hudStateMachine = new ReaderHudScrollStateMachine();
    private boolean hudStateInitialized = false;
    private boolean renderedTopVisible = true;
    private boolean renderedBottomVisible = true;
    private boolean renderedPillVisible = false;
    private boolean renderedImmersive = false;
    private int topAnimGen = 0;
    private int bottomAnimGen = 0;
    private int pillAnimGen = 0;

    private boolean isHudScrubbing = false;
    private long suppressAutoHideUntilMs = 0L;
    private int webtoonScrollState = RecyclerView.SCROLL_STATE_IDLE;
    private int webtoonDragAccumulator = 0;
    private int touchSlop = 24;

    private ViewPager2 mViewPager;
    private RecyclerView mWebtoonRecyclerView;
    private WebtoonAdapter mWebtoonAdapter;
    private View topOverlay;
    private View bottomOverlay;
    private View cornerPillContainer;
    private View cornerBookmarkDot;
    private ImageButton bookmarkBtn;
    private ImageButton moreBtn;
    private TextView pageManagerLabel, cornerPageViewer;
    private SeekBar seekBar;
    private GalleryFolder directory;
    private ReaderPagePrefetcher pagePrefetcher;
    private boolean up = false, down = false, side;
    private RecyclerView.OnScrollListener webtoonScrollListener;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();

    /**
     * Pure guard deciding whether a Webtoon RecyclerView scroll event should auto-hide the HUD.
     */
    public static boolean shouldAutoHideOnWebtoonScroll(
        int scrollState,
        int accumulatedDy,
        int touchSlopPx,
        boolean hudAlreadyHidden,
        boolean hudScrubbing,
        boolean withinProgrammaticGrace
    ) {
        if (hudAlreadyHidden || hudScrubbing || withinProgrammaticGrace) return false;
        if (scrollState != RecyclerView.SCROLL_STATE_DRAGGING) return false;
        int threshold = Math.max(8, touchSlopPx);
        return Math.abs(accumulatedDy) >= threshold;
    }

    /**
     * Pure guard deciding whether a ViewPager2 scroll state change should auto-hide the HUD.
     */
    public static boolean shouldAutoHideOnPagerDrag(
        int pagerScrollState,
        boolean hudAlreadyHidden,
        boolean hudScrubbing,
        boolean withinProgrammaticGrace
    ) {
        return pagerScrollState == ViewPager2.SCROLL_STATE_DRAGGING
            && !hudAlreadyHidden
            && !hudScrubbing
            && !withinProgrammaticGrace;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences preferences = getSharedPreferences("Settings", 0);
        side = preferences.getBoolean(VOLUME_SIDE_KEY, true);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        setContentView(R.layout.activity_zoom);

        gallery = extractGallery(getIntent());
        if (gallery == null) {
            finish();
            return;
        }
        final int page = Objects.requireNonNull(getIntent().getExtras()).getInt(getPackageName() + ".PAGE", 1) - 1;
        directory = gallery.getGalleryFolder();
        pagePrefetcher = new ReaderPagePrefetcher(this, gallery, directory);

        topOverlay = findViewById(R.id.zoom_top_overlay);
        bottomOverlay = findViewById(R.id.master_layout);
        cornerPillContainer = findViewById(R.id.corner_pill_container);
        cornerBookmarkDot = findViewById(R.id.corner_bookmark_dot);

        setupFluentTopHeader();

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (Global.isLockScreen())
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        try {
            SectionsPagerAdapter mSectionsPagerAdapter = new SectionsPagerAdapter(this);
            mViewPager = findViewById(R.id.container);
            if (mViewPager == null) {
                throw new IllegalStateException("ViewPager not found in layout");
            }
            mViewPager.setAdapter(mSectionsPagerAdapter);
            int savedScrollType = Global.getZoomScrollType(this);

            if (savedScrollType == ScrollType.VERTICAL.ordinal()) {
                mViewPager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
            } else {
                mViewPager.setOrientation(ViewPager2.ORIENTATION_HORIZONTAL);
            }
            mViewPager.setOffscreenPageLimit(Global.getOffscreenLimit());

            mWebtoonRecyclerView = findViewById(R.id.webtoon_container);
            if (mWebtoonRecyclerView == null) {
                throw new IllegalStateException("Webtoon RecyclerView not found in layout");
            }

            mWebtoonAdapter = new WebtoonAdapter(this, gallery, directory);
            mWebtoonRecyclerView.setAdapter(mWebtoonAdapter);

            CustomLinearLayoutManager layoutManager = new CustomLinearLayoutManager(this);
            mWebtoonRecyclerView.setLayoutManager(layoutManager);
            layoutManager.setItemPrefetchEnabled(true);
            layoutManager.setInitialPrefetchItemCount(4);
            mWebtoonRecyclerView.setItemViewCacheSize(10);
            mWebtoonAdapter.setClickListener(v -> toggleHud());

            if (Global.useRtl()) {
                mWebtoonRecyclerView.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            }
            if (savedScrollType == ScrollType.WEBTOON.ordinal()) {
                switchToScrollType(ScrollType.WEBTOON.ordinal());
            }
        } catch (Exception e) {
            LogUtility.e("Error setting up reader: " + e.getMessage(), e);
            Toast.makeText(this, R.string.unable_to_connect_to_the_site, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        pageManagerLabel = findViewById(R.id.pages);
        cornerPageViewer = findViewById(R.id.page_text);
        seekBar = findViewById(R.id.seekBar);
        ImageButton prevBtn = findViewById(R.id.prev);
        ImageButton nextBtn = findViewById(R.id.next);
        ImageButton hideHudBtn = findViewById(R.id.btn_hide_hud);

        stylePageCounterPill();
        styleCornerBookmarkDot();
        setupOverlayInsetsAndSpacer();

        mViewPager.setKeepScreenOn(Global.isLockScreen());
        FluentMotion.attachPressScale(pageManagerLabel, 0.95f);
        FluentMotion.attachPressScale(prevBtn, 0.92f);
        FluentMotion.attachPressScale(nextBtn, 0.92f);
        FluentMotion.attachPressScale(hideHudBtn, 0.92f);
        FluentMotion.attachPressScale(cornerPillContainer, 0.95f);

        prevBtn.setOnClickListener(v -> {
            suppressAutoHideBriefly();
            changeClosePage(false);
        });
        nextBtn.setOnClickListener(v -> {
            suppressAutoHideBriefly();
            changeClosePage(true);
        });
        hideHudBtn.setOnClickListener(v -> applyHudState(hudStateMachine.onHideButtonClicked(), true));
        cornerPillContainer.setOnClickListener(v -> applyHudState(hudStateMachine.onCornerPillTapped(), true));

        seekBar.setMax(Math.max(0, gallery.getPageCount() - 1));
        if (Global.useRtl()) {
            seekBar.setRotationY(180);
            mViewPager.setLayoutDirection(ViewPager2.LAYOUT_DIRECTION_RTL);
        }

        mViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int newPage) {
                int oldPage = actualPage;
                actualPage = newPage;
                LogUtility.d("Page selected: " + newPage + " from page " + oldPage);
                setPageText(newPage + 1);
                if (!isHudScrubbing) seekBar.setProgress(newPage);
                updateBookmarkIndicators();
                clearFarRequests(oldPage, newPage);
                makeNearRequests(newPage);
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                if (shouldAutoHideOnPagerDrag(
                    state,
                    hudStateMachine.isFullyHidden(),
                    isHudScrubbing,
                    SystemClock.uptimeMillis() < suppressAutoHideUntilMs
                )) {
                    applyHudState(hudStateMachine.onPagerDragStarted(false), true);
                }
            }
        });

        pageManagerLabel.setOnClickListener(v -> {
            suppressAutoHideBriefly();
            DefaultDialogs.pageChangerDialog(
                new DefaultDialogs.Builder(this)
                    .setActual(actualPage + 1)
                    .setMin(1)
                    .setMax(gallery.getPageCount())
                    .setTitle(R.string.change_page)
                    .setDrawable(R.drawable.ic_find_in_page)
                    .setDialogs(new DefaultDialogs.CustomDialogResults() {
                        @Override
                        public void positive(int actual) {
                            suppressAutoHideBriefly();
                            goToPage(actual - 1);
                        }
                    })
            );
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) {
                    setPageText(progress + 1);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                isHudScrubbing = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                isHudScrubbing = false;
                suppressAutoHideBriefly();
                goToPage(sb.getProgress());
            }
        });

        final int galleryId = gallery.getId();
        if (galleryId > 0) {
            dbExecutor.execute(() -> {
                int savedBookmark = Queries.ResumeTable.pageFromId(galleryId);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    bookmarkedPage = savedBookmark;
                    updateBookmarkIndicators();
                });
            });
        }

        suppressAutoHideBriefly();
        int clampedStart = Math.max(0, Math.min(page, Math.max(0, gallery.getPageCount() - 1)));
        hudStateMachine.reset(isWebtoon(), isWebtoon() && clampedStart == 0);
        goToPage(clampedStart);
        setPageText(clampedStart + 1);
        seekBar.setProgress(clampedStart);
        applyHudState(hudStateMachine.getState(), false);
    }

    private void setupFluentTopHeader() {
        ImageButton backBtn = findViewById(R.id.zoom_btn_back);
        TextView titleView = findViewById(R.id.zoom_header_title);
        TextView creatorView = findViewById(R.id.zoom_header_creator);
        bookmarkBtn = findViewById(R.id.zoom_btn_bookmark);
        moreBtn = findViewById(R.id.zoom_btn_more);

        if (titleView != null) {
            titleView.setText(gallery.getTitle());
        }
        if (creatorView != null) {
            String creatorSubtitle = GalleryTagClassifier.resolveCreator(GalleryCardBinder.extractTags(gallery));
            creatorView.setText(creatorSubtitle);
        }
        if (backBtn != null) {
            FluentMotion.attachPressScale(backBtn, 0.90f);
            backBtn.setOnClickListener(v -> finish());
        }
        if (bookmarkBtn != null) {
            FluentMotion.attachPressScale(bookmarkBtn, 0.90f);
            bookmarkBtn.setOnClickListener(v -> toggleCurrentPageBookmark());
        }
        if (moreBtn != null) {
            FluentMotion.attachPressScale(moreBtn, 0.90f);
            moreBtn.setOnClickListener(v -> showMoreMenu());
        }
        updateBookmarkIndicators();
    }

    private void showMoreMenu() {
        if (moreBtn == null) return;
        suppressAutoHideBriefly();
        PopupMenu popup = new PopupMenu(this, moreBtn);
        popup.getMenuInflater().inflate(R.menu.menu_zoom, popup.getMenu());
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.save_page) {
                SavedImageConfig.Destination dest = SavedImageConfig.getDestination(this);
                if (!SavedImageConfig.requiresLegacyWritePermission(dest, Build.VERSION.SDK_INT)
                    || Global.hasStoragePermission(this)) {
                    downloadPage();
                } else {
                    requestStorage();
                }
                return true;
            } else if (id == R.id.share) {
                if (gallery.getId() <= 0) sendImage(false);
                else openSendImageDialog();
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void toggleCurrentPageBookmark() {
        final int galleryId = gallery.getId();
        final int currentPageOneBased = actualPage + 1;
        final boolean removing = (bookmarkedPage == currentPageOneBased);
        bookmarkedPage = removing ? -1 : currentPageOneBased;
        updateBookmarkIndicators();
        dbExecutor.execute(() -> {
            if (removing) Queries.ResumeTable.remove(galleryId);
            else Queries.ResumeTable.insert(galleryId, currentPageOneBased);
        });
        Toast.makeText(
            this,
            removing ? getString(R.string.meta_gallery_bookmark_cleared)
                : getString(R.string.meta_gallery_bookmarked_at, currentPageOneBased),
            Toast.LENGTH_SHORT
        ).show();
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private GenericGallery extractGallery(@NonNull android.content.Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(getPackageName() + ".GALLERY", GenericGallery.class);
        }
        return intent.getParcelableExtra(getPackageName() + ".GALLERY");
    }

    private void stylePageCounterPill() {
        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        boolean dark = ThemeHelper.isDarkThemeActive(this);
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(ThemeHelper.dp(this, 99));
        pill.setColor(ColorUtils.setAlphaComponent(accent, dark ? 44 : 28));
        pill.setStroke(Math.max(1, ThemeHelper.dp(this, 1)), ColorUtils.setAlphaComponent(accent, dark ? 130 : 100));
        pageManagerLabel.setBackground(pill);
        pageManagerLabel.setTextColor(accent);
    }

    private void styleCornerBookmarkDot() {
        if (cornerBookmarkDot == null) return;
        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(accent);
        cornerBookmarkDot.setBackground(dot);
    }

    private void updateBookmarkIndicators() {
        boolean isCurrentBookmarked = bookmarkedPage > 0 && bookmarkedPage == (actualPage + 1);
        if (cornerBookmarkDot != null) {
            cornerBookmarkDot.setVisibility(isCurrentBookmarked ? View.VISIBLE : View.GONE);
        }
        if (bookmarkBtn != null) {
            bookmarkBtn.setImageResource(isCurrentBookmarked ? R.drawable.ic_bookmark : R.drawable.ic_bookmark_border);
            int tint = isCurrentBookmarked
                ? ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary))
                : ThemeHelper.resolveColor(this, R.attr.metaIcon, getColor(R.color.meta_icon));
            ImageViewCompat.setImageTintList(bookmarkBtn, ColorStateList.valueOf(tint));
        }
    }

    private void suppressAutoHideBriefly() {
        suppressAutoHideUntilMs = SystemClock.uptimeMillis() + PROGRAMMATIC_SCROLL_GRACE_MS;
    }

    private void toggleHud() {
        applyHudState(hudStateMachine.onCenterImageTapped(), true);
    }

    private void applyHudState(@NonNull ReaderHudScrollStateMachine.HudState state, boolean animate) {
        boolean forceAll = !hudStateInitialized;
        hudStateInitialized = true;

        if (forceAll || state.immersiveSystemBars != renderedImmersive) {
            renderedImmersive = state.immersiveSystemBars;
            applySystemBarsVisibility(state.immersiveSystemBars);
        }
        if (forceAll || state.topBarVisible != renderedTopVisible) {
            renderedTopVisible = state.topBarVisible;
            animateTopBar(state.topBarVisible, animate && !forceAll);
        }
        if (forceAll || state.bottomBarVisible != renderedBottomVisible) {
            renderedBottomVisible = state.bottomBarVisible;
            animateBottomBar(state.bottomBarVisible, animate && !forceAll);
        }
        if (forceAll || state.cornerPillVisible != renderedPillVisible) {
            renderedPillVisible = state.cornerPillVisible;
            animateCornerPill(state.cornerPillVisible, animate && !forceAll);
        }
    }

    private void animateTopBar(boolean visible, boolean animate) {
        if (topOverlay == null) return;
        final int gen = ++topAnimGen;
        topOverlay.animate().cancel();
        if (!animate || !FluentMotion.animatorsEnabled()) {
            topOverlay.setVisibility(visible ? View.VISIBLE : View.GONE);
            topOverlay.setAlpha(visible ? TOP_OVERLAY_VISIBLE_ALPHA : 0f);
            topOverlay.setTranslationY(0f);
            return;
        }
        float hiddenY = topOverlay.getHeight() > 0 ? -topOverlay.getHeight() : -ThemeHelper.dp(this, 96);
        if (visible) {
            if (topOverlay.getVisibility() != View.VISIBLE) {
                topOverlay.setTranslationY(hiddenY);
                topOverlay.setAlpha(0f);
                topOverlay.setVisibility(View.VISIBLE);
            }
            topOverlay.animate()
                .translationY(0f)
                .alpha(TOP_OVERLAY_VISIBLE_ALPHA)
                .setDuration(HUD_SHOW_DURATION_MS)
                .setInterpolator(FLUENT_EASE)
                .start();
        } else if (topOverlay.getVisibility() == View.VISIBLE) {
            topOverlay.animate()
                .translationY(hiddenY)
                .alpha(0f)
                .setDuration(HUD_HIDE_DURATION_MS)
                .setInterpolator(FLUENT_EASE)
                .withEndAction(() -> {
                    if (gen == topAnimGen && !renderedTopVisible) {
                        topOverlay.setVisibility(View.GONE);
                    }
                })
                .start();
        }
    }

    private void animateBottomBar(boolean visible, boolean animate) {
        if (bottomOverlay == null) return;
        final int gen = ++bottomAnimGen;
        bottomOverlay.animate().cancel();
        if (!animate || !FluentMotion.animatorsEnabled()) {
            bottomOverlay.setVisibility(visible ? View.VISIBLE : View.GONE);
            bottomOverlay.setAlpha(visible ? 1f : 0f);
            bottomOverlay.setTranslationY(0f);
            return;
        }
        float hiddenY = bottomOverlay.getHeight() > 0 ? bottomOverlay.getHeight() : ThemeHelper.dp(this, 112);
        if (visible) {
            if (bottomOverlay.getVisibility() != View.VISIBLE) {
                bottomOverlay.setTranslationY(hiddenY);
                bottomOverlay.setAlpha(0f);
                bottomOverlay.setVisibility(View.VISIBLE);
            }
            bottomOverlay.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(HUD_SHOW_DURATION_MS)
                .setInterpolator(FLUENT_EASE)
                .start();
        } else if (bottomOverlay.getVisibility() == View.VISIBLE) {
            bottomOverlay.animate()
                .translationY(hiddenY)
                .alpha(0f)
                .setDuration(HUD_HIDE_DURATION_MS)
                .setInterpolator(FLUENT_EASE)
                .withEndAction(() -> {
                    if (gen == bottomAnimGen && !renderedBottomVisible) {
                        bottomOverlay.setVisibility(View.GONE);
                    }
                })
                .start();
        }
    }

    private void animateCornerPill(boolean visible, boolean animate) {
        if (cornerPillContainer == null) return;
        final int gen = ++pillAnimGen;
        cornerPillContainer.animate().cancel();
        if (!animate || !FluentMotion.animatorsEnabled()) {
            cornerPillContainer.setVisibility(visible ? View.VISIBLE : View.GONE);
            cornerPillContainer.setAlpha(visible ? 1f : 0f);
            cornerPillContainer.setScaleX(1f);
            cornerPillContainer.setScaleY(1f);
            return;
        }
        if (visible) {
            if (cornerPillContainer.getVisibility() != View.VISIBLE) {
                cornerPillContainer.setAlpha(0f);
                cornerPillContainer.setScaleX(0.92f);
                cornerPillContainer.setScaleY(0.92f);
                cornerPillContainer.setVisibility(View.VISIBLE);
            }
            cornerPillContainer.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(45L)
                .setDuration(180L)
                .setInterpolator(FLUENT_EASE)
                .start();
        } else if (cornerPillContainer.getVisibility() == View.VISIBLE) {
            cornerPillContainer.animate()
                .setStartDelay(0L)
                .alpha(0f)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .setDuration(130L)
                .setInterpolator(FLUENT_EASE)
                .withEndAction(() -> {
                    if (gen == pillAnimGen && !renderedPillVisible) {
                        cornerPillContainer.setVisibility(View.GONE);
                    }
                })
                .start();
        }
    }

    private void applySystemBarsVisibility(boolean hidden) {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (hidden) {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void setUserInput(boolean enabled) {
        mViewPager.setUserInputEnabled(enabled);
    }

    private void setPageText(int page) {
        String text = getString(R.string.page_format, page, gallery.getPageCount());
        pageManagerLabel.setText(text);
        cornerPageViewer.setText(text);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (Global.volumeOverride()) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_VOLUME_UP:
                    up = false;
                    return true;
                case KeyEvent.KEYCODE_VOLUME_DOWN:
                    down = false;
                    return true;
            }
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (Global.volumeOverride()) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_VOLUME_UP:
                    up = true;
                    suppressAutoHideBriefly();
                    changeClosePage(side);
                    if (up && down) changeSide();
                    return true;
                case KeyEvent.KEYCODE_VOLUME_DOWN:
                    down = true;
                    suppressAutoHideBriefly();
                    changeClosePage(!side);
                    if (up && down) changeSide();
                    return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private void changeSide() {
        getSharedPreferences("Settings", 0).edit().putBoolean(VOLUME_SIDE_KEY, side = !side).apply();
        Toast.makeText(this, side ? R.string.next_page_volume_up : R.string.next_page_volume_down, Toast.LENGTH_SHORT).show();
    }

    public void changeClosePage(boolean next) {
        if (Global.useRtl()) next = !next;

        if (isWebtoon()) {
            CustomLinearLayoutManager layoutManager = (CustomLinearLayoutManager) mWebtoonRecyclerView.getLayoutManager();
            if (layoutManager != null) {
                int currentPosition = layoutManager.findFirstCompletelyVisibleItemPosition();
                if (currentPosition == RecyclerView.NO_POSITION) {
                    currentPosition = layoutManager.findFirstVisibleItemPosition();
                }
                if (currentPosition == RecyclerView.NO_POSITION) {
                    currentPosition = 0;
                }
                int targetPosition = Math.max(0, Math.min(currentPosition + (next ? 1 : -1), gallery.getPageCount() - 1));
                if (targetPosition != currentPosition) {
                    mWebtoonRecyclerView.smoothScrollToPosition(targetPosition);
                    makeNearRequestsWebtoon(targetPosition);
                }
            }
        } else {
            if (next && mViewPager.getCurrentItem() < (Objects.requireNonNull(mViewPager.getAdapter()).getItemCount() - 1))
                changePage(mViewPager.getCurrentItem() + 1);
            if (!next && mViewPager.getCurrentItem() > 0) changePage(mViewPager.getCurrentItem() - 1);
        }
    }

    private void setupOverlayInsetsAndSpacer() {
        View root = findViewById(R.id.zoom_root);
        if (root == null) return;
        int dockSide = ThemeHelper.dp(this, 12);
        int dockBottom = ThemeHelper.dp(this, 12);
        int pillEnd = ThemeHelper.dp(this, 14);
        int pillBottom = ThemeHelper.dp(this, 16);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets topBars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.displayCutout()
            );
            Insets bottomBars = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.displayCutout()
            );
            if (topOverlay != null) {
                topOverlay.setPadding(topBars.left, topBars.top, topBars.right, 0);
            }
            if (bottomOverlay != null) {
                bottomOverlay.setPadding(
                    bottomBars.left + dockSide,
                    0,
                    bottomBars.right + dockSide,
                    bottomBars.bottom + dockBottom
                );
            }
            if (cornerPillContainer != null && cornerPillContainer.getLayoutParams() instanceof ConstraintLayout.LayoutParams) {
                ConstraintLayout.LayoutParams lp = (ConstraintLayout.LayoutParams) cornerPillContainer.getLayoutParams();
                lp.bottomMargin = bottomBars.bottom + pillBottom;
                lp.setMarginEnd(bottomBars.right + pillEnd);
                cornerPillContainer.setLayoutParams(lp);
            }
            return insets;
        });

        if (topOverlay != null) {
            topOverlay.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                int newHeight = bottom - top;
                if (newHeight > 0 && newHeight != measuredTopBarHeight) {
                    measuredTopBarHeight = newHeight;
                    applyStaticWebtoonTopSpacer(newHeight);
                }
            });
        }
        ViewCompat.requestApplyInsets(root);
    }

    private void applyStaticWebtoonTopSpacer(int topSpacerPx) {
        if (mWebtoonRecyclerView == null || topSpacerPx <= 0) return;
        if (mWebtoonRecyclerView.getPaddingTop() != topSpacerPx) {
            mWebtoonRecyclerView.setPadding(
                mWebtoonRecyclerView.getPaddingLeft(),
                topSpacerPx,
                mWebtoonRecyclerView.getPaddingRight(),
                mWebtoonRecyclerView.getPaddingBottom()
            );
        }
        if (isWebtoon() && !initialWebtoonSpacerAligned && actualPage == 0) {
            initialWebtoonSpacerAligned = true;
            CustomLinearLayoutManager lm = (CustomLinearLayoutManager) mWebtoonRecyclerView.getLayoutManager();
            if (lm != null) {
                lm.scrollToPositionWithOffset(0, 0);
            }
        }
    }

    private boolean computeWebtoonInTopSpacerZone(@NonNull CustomLinearLayoutManager layoutManager) {
        if (measuredTopBarHeight <= 0) return false;
        int firstPos = layoutManager.findFirstVisibleItemPosition();
        if (firstPos != 0) return false;
        View firstChild = layoutManager.findViewByPosition(0);
        if (firstChild == null) return false;
        return ReaderHudScrollStateMachine.isInTopSpacerZone(firstPos, firstChild.getTop(), measuredTopBarHeight);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        View root = findViewById(R.id.zoom_root);
        if (root != null) ViewCompat.requestApplyInsets(root);
    }

    private void changePage(int newPage) {
        mViewPager.setCurrentItem(newPage);
    }

    private boolean isWebtoon() {
        return getSharedPreferences("Settings", 0).getInt(SCROLL_TYPE_KEY, ScrollType.HORIZONTAL.ordinal())
            == ScrollType.WEBTOON.ordinal();
    }

    private void goToPage(int newPage) {
        final int target = Math.max(0, Math.min(newPage, gallery.getPageCount() - 1));
        if (isWebtoon()) {
            actualPage = target;
            setPageText(target + 1);
            seekBar.setProgress(target);
            updateBookmarkIndicators();
            CustomLinearLayoutManager lm = (CustomLinearLayoutManager) mWebtoonRecyclerView.getLayoutManager();
            if (lm != null && target == 0) {
                lm.scrollToPositionWithOffset(0, 0);
            } else {
                mWebtoonRecyclerView.scrollToPosition(target);
            }
            applyHudState(hudStateMachine.onSpacerZoneChanged(target == 0, false, true), true);
            makeNearRequestsWebtoon(target);
        } else {
            changePage(target);
        }
    }

    private void switchToScrollType(int scrollType) {
        if (mViewPager == null || mWebtoonRecyclerView == null || mWebtoonAdapter == null) {
            LogUtility.e("Critical view is null in switchToScrollType");
            return;
        }
        try {
            if (scrollType == ScrollType.WEBTOON.ordinal()) {
                mViewPager.setVisibility(View.GONE);
                mWebtoonRecyclerView.setVisibility(View.VISIBLE);

                if (webtoonScrollListener != null) {
                    mWebtoonRecyclerView.removeOnScrollListener(webtoonScrollListener);
                }

                webtoonScrollListener = new RecyclerView.OnScrollListener() {
                    private int lastVisiblePosition = -1;

                    @Override
                    public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                        webtoonScrollState = newState;
                        if (newState != RecyclerView.SCROLL_STATE_DRAGGING) {
                            webtoonDragAccumulator = 0;
                        }
                    }

                    @Override
                    public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                        super.onScrolled(recyclerView, dx, dy);
                        try {
                            CustomLinearLayoutManager layoutManager = (CustomLinearLayoutManager) recyclerView.getLayoutManager();
                            if (layoutManager == null) return;

                            boolean suppressed = isHudScrubbing || SystemClock.uptimeMillis() < suppressAutoHideUntilMs;
                            boolean dragging = webtoonScrollState == RecyclerView.SCROLL_STATE_DRAGGING;

                            boolean nowInSpacer = computeWebtoonInTopSpacerZone(layoutManager);
                            applyHudState(hudStateMachine.onSpacerZoneChanged(nowInSpacer, dragging, suppressed), true);

                            if (dragging) {
                                webtoonDragAccumulator += dy;
                                if (shouldAutoHideOnWebtoonScroll(
                                    webtoonScrollState,
                                    webtoonDragAccumulator,
                                    touchSlop,
                                    !hudStateMachine.isBottomBarVisible(),
                                    isHudScrubbing,
                                    SystemClock.uptimeMillis() < suppressAutoHideUntilMs
                                )) {
                                    applyHudState(hudStateMachine.onWebtoonDragPastThreshold(true, suppressed), true);
                                    webtoonDragAccumulator = 0;
                                }
                            }

                            int firstVisiblePosition = layoutManager.findFirstVisibleItemPosition();
                            if (firstVisiblePosition != RecyclerView.NO_POSITION) {
                                actualPage = firstVisiblePosition;
                                setPageText(firstVisiblePosition + 1);
                                if (!isHudScrubbing) seekBar.setProgress(firstVisiblePosition);
                                updateBookmarkIndicators();

                                if (lastVisiblePosition == -1 || Math.abs(firstVisiblePosition - lastVisiblePosition) >= 1) {
                                    makeNearRequestsWebtoon(firstVisiblePosition);
                                    lastVisiblePosition = firstVisiblePosition;
                                }
                            }
                        } catch (Exception e) {
                            LogUtility.e("Error in scroll listener: " + e.getMessage(), e);
                        }
                    }
                };

                mWebtoonRecyclerView.addOnScrollListener(webtoonScrollListener);

                mWebtoonRecyclerView.post(() -> {
                    CustomLinearLayoutManager layoutManager = (CustomLinearLayoutManager) mWebtoonRecyclerView.getLayoutManager();
                    if (layoutManager != null) {
                        int firstVisible = layoutManager.findFirstVisibleItemPosition();
                        if (firstVisible != RecyclerView.NO_POSITION && firstVisible >= 0 && firstVisible < gallery.getPageCount()) {
                            makeNearRequestsWebtoon(firstVisible);
                        }
                    }
                });
            } else {
                mWebtoonRecyclerView.setVisibility(View.GONE);
                mViewPager.setVisibility(View.VISIBLE);
                int orientation = (scrollType == ScrollType.VERTICAL.ordinal())
                    ? ViewPager2.ORIENTATION_VERTICAL
                    : ViewPager2.ORIENTATION_HORIZONTAL;
                mViewPager.setOrientation(orientation);
            }

            getSharedPreferences("Settings", 0).edit().putInt(SCROLL_TYPE_KEY, scrollType).apply();
        } catch (Exception e) {
            LogUtility.e("Error in switchToScrollType: " + e.getMessage(), e);
        }
    }

    private void openSendImageDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setPositiveButton(R.string.yes, (dialog, which) -> sendImage(true))
            .setNegativeButton(R.string.no, (dialog, which) -> sendImage(false))
            .setCancelable(true).setTitle(R.string.send_with_title)
            .setMessage(R.string.caption_send_with_title)
            .show();
    }

    private void requestStorage() {
        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Global.initStorage(this);
        if (requestCode == 1 && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED)
            downloadPage();
    }

    private ZoomFragment getActualFragment() {
        return getActualFragment(mViewPager.getCurrentItem());
    }

    private void makeNearRequests(int newPage) {
        if (pagePrefetcher != null) {
            pagePrefetcher.updateWindow(newPage, Global.getOffscreenLimit());
        }
        ZoomFragment fragment;
        int offScreenLimit = Global.getOffscreenLimit();
        for (int i = newPage - offScreenLimit; i <= newPage + offScreenLimit; i++) {
            fragment = getActualFragment(i);
            if (fragment == null) continue;
            if (i == newPage) fragment.loadImage(Priority.IMMEDIATE);
            else fragment.loadImage();
        }
    }

    private void makeNearRequestsWebtoon(int currentPage) {
        if (currentPage < 0 || currentPage >= gallery.getPageCount()) {
            return;
        }
        if (pagePrefetcher != null) {
            pagePrefetcher.updateWindow(currentPage, Global.getOffscreenLimit());
        }
    }

    private void clearFarRequests(int oldPage, int newPage) {
        ZoomFragment fragment;
        int offScreenLimit = Global.getOffscreenLimit();
        for (int i = oldPage - offScreenLimit; i <= oldPage + offScreenLimit; i++) {
            if (i >= newPage - offScreenLimit && i <= newPage + offScreenLimit) continue;
            fragment = getActualFragment(i);
            if (fragment == null) continue;
            fragment.cancelRequest();
        }
    }

    private ZoomFragment getActualFragment(int position) {
        return (ZoomFragment) getSupportFragmentManager().findFragmentByTag("f" + position);
    }

    private Drawable getCurrentImageDrawable() {
        if (isWebtoon()) {
            CustomLinearLayoutManager layoutManager = (CustomLinearLayoutManager) mWebtoonRecyclerView.getLayoutManager();
            if (layoutManager != null) {
                int position = layoutManager.findFirstVisibleItemPosition();
                if (position != RecyclerView.NO_POSITION && position >= 0 && position < gallery.getPageCount()) {
                    Drawable drawable = mWebtoonAdapter.getDrawableAtPosition(mWebtoonRecyclerView, position);
                    if (drawable != null) return drawable;
                }
            }
        } else {
            ZoomFragment fragment = getActualFragment();
            if (fragment != null) return fragment.getDrawable();
        }
        return null;
    }

    private int getCurrentPage() {
        if (isWebtoon()) {
            CustomLinearLayoutManager layoutManager = (CustomLinearLayoutManager) mWebtoonRecyclerView.getLayoutManager();
            if (layoutManager != null) {
                int position = layoutManager.findFirstVisibleItemPosition();
                return Math.max(0, Math.min(position, gallery.getPageCount() - 1));
            }
        } else {
            return mViewPager.getCurrentItem();
        }
        return 0;
    }

    private void sendImage(boolean withText) {
        int pageNum = getCurrentPage();
        Drawable drawable = getCurrentImageDrawable();
        Utility.sendImage(this, drawable, withText ? gallery.sharePageUrl(pageNum) : null);
    }

    private void downloadPage() {
        int pageIdx = getCurrentPage();
        String baseName = gallery.getId() + "-" + (pageIdx + 1);
        PageFile localPage = directory == null ? null : directory.getPage(pageIdx + 1);
        android.net.Uri pageUrl = (gallery instanceof Gallery) ? ((Gallery) gallery).getPageUrl(pageIdx) : null;
        PageImageSaver.savePageAsync(
            this,
            Global.SCREENFOLDER,
            baseName,
            localPage,
            pageUrl,
            getCurrentImageDrawable(),
            (success, label, safFallbackUsed) -> {
                String msg;
                if (!success) {
                    msg = getString(R.string.failed);
                } else if (safFallbackUsed && label != null) {
                    msg = getString(R.string.meta_saved_image_saf_fallback, label);
                } else if (label != null) {
                    msg = getString(R.string.meta_saved_image_toast, label);
                } else {
                    msg = getString(R.string.export_finished);
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            }
        );
    }

    private enum ScrollType {HORIZONTAL, VERTICAL, WEBTOON}

    @Override
    protected void onDestroy() {
        super.onDestroy();
        dbExecutor.shutdownNow();
        if (pagePrefetcher != null) {
            pagePrefetcher.clearAll();
        }
        if (mWebtoonRecyclerView != null && webtoonScrollListener != null) {
            mWebtoonRecyclerView.removeOnScrollListener(webtoonScrollListener);
            webtoonScrollListener = null;
        }
        if (mWebtoonAdapter != null) {
            mWebtoonAdapter.setClickListener(null);
        }
    }

    public class SectionsPagerAdapter extends FragmentStateAdapter {
        private boolean allowScroll = true;

        public SectionsPagerAdapter(ZoomActivity activity) {
            super(activity.getSupportFragmentManager(), activity.getLifecycle());
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            ZoomFragment f = ZoomFragment.newInstance(gallery, position, directory);

            f.setZoomChangeListener((v, zoomLevel) -> {
                try {
                    boolean _allowScroll = zoomLevel < 1.1f;
                    if (_allowScroll != allowScroll) {
                        setUserInput(!allowScroll);
                        allowScroll = _allowScroll;
                    }
                } catch (Exception ignored) {
                }
            });

            f.setClickListener(v -> toggleHud());
            return f;
        }

        @Override
        public int getItemCount() {
            return gallery.getPageCount();
        }
    }
}
