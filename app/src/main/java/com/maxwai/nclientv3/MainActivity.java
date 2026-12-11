package com.maxwai.nclientv3;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.ColorUtils;
import androidx.core.os.LocaleListCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.snackbar.Snackbar;
import com.maxwai.nclientv3.adapters.ListAdapter;
import com.maxwai.nclientv3.api.InspectorV3;
import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.api.components.Ranges;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.ApiRequestType;
import com.maxwai.nclientv3.api.enums.SortType;
import com.maxwai.nclientv3.api.enums.SpecialTagIds;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.async.ScrapeTags;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.activities.BaseActivity;
import com.maxwai.nclientv3.components.fragments.DownloadedTabFragment;
import com.maxwai.nclientv3.components.fragments.FavoriteTabFragment;
import com.maxwai.nclientv3.components.fragments.HomeTabFragment;
import com.maxwai.nclientv3.components.fragments.SettingsTabFragment;
import com.maxwai.nclientv3.components.viewmodel.MainHostViewModel;
import com.maxwai.nclientv3.components.viewmodel.MainSubScreenViewModel;
import com.maxwai.nclientv3.components.views.MetaBottomNavController;
import com.maxwai.nclientv3.components.views.PageSwitcher;
import com.maxwai.nclientv3.components.widgets.CustomGridLayoutManager;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.settings.TagV2;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ScrollFabVisibilityController;
import com.maxwai.nclientv3.utility.ThemeHelper;
import com.maxwai.nclientv3.utility.Utility;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class MainActivity extends BaseActivity {
    public static final String EXTRA_INITIAL_TAB = "com.meta.reader.INITIAL_TAB";

    private static final String TAG_HOME = "meta_tab_home";
    private static final String TAG_FAVORITE = "meta_tab_favorite";
    private static final String TAG_DOWNLOADED = "meta_tab_downloaded";
    private static final String TAG_SETTINGS = "meta_tab_settings";

    private static boolean firstTime = true;

    private boolean isHostMode = false;
    private boolean recreatedForTheme = false;
    private MainHostViewModel hostViewModel;
    private MainSubScreenViewModel subScreenViewModel;
    private MetaBottomNavController bottomNavController;
    private int idOpenedGallery = -1;

    public ListAdapter adapter;
    private InspectorV3 inspector = null;
    private ModeType modeType = ModeType.UNKNOWN;
    private boolean inspecting = false;
    private Snackbar snackbar = null;
    private PageSwitcher pageSwitcher;
    private Toolbar toolbar;
    private HorizontalScrollView sortStrip;
    private LinearLayout sortChipContainer;
    private final Map<SortType, TextView> sortChipViews = new EnumMap<>(SortType.class);
    private SortType activeSort = SortType.RECENT_ALL_TIME;
    private String currentSearchQuery = "";
    private final ArrayList<Tag> currentSearchTags = new ArrayList<>();
    @Nullable
    private Ranges currentSearchRanges = null;
    @Nullable
    private View subSearchPill;
    @Nullable
    private TextView subSearchPillText;
    @Nullable
    private TextView subSearchPillBadge;
    @Nullable
    private View subSearchFab;
    @Nullable
    private ScrollFabVisibilityController subSearchFabController;

    private final InspectorV3.InspectorResponse startGallery = new MainInspectorResponse() {
        @Override
        public void onSuccess(List<GenericGallery> galleries) {
            Gallery g = galleries.size() == 1 ? (Gallery) galleries.get(0) : Gallery.emptyGallery();
            Intent intent = new Intent(MainActivity.this, GalleryActivity.class);
            intent.putExtra(getPackageName() + ".GALLERY", g);
            runOnUiThread(() -> {
                startActivity(intent);
                FluentMotion.applyChildOpenTransition(MainActivity.this);
                finish();
            });
        }
    };

    private final InspectorV3.InspectorResponse addDataset = new MainInspectorResponse() {
        @Override
        public void onSuccess(List<GenericGallery> galleries) {
            adapter.addGalleries(galleries);
        }
    };

    private final InspectorV3.InspectorResponse resetDataset = new MainInspectorResponse() {
        @Override
        public void onSuccess(List<GenericGallery> galleries) {
            super.onSuccess(galleries);
            adapter.restartDataset(galleries);
            showPageSwitcher(inspector.getPage(), inspector.getPageCount());
            runOnUiThread(() -> recycler.smoothScrollToPosition(0));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent launchIntent = getIntent();
        boolean opensFavDeepLink = opensUnifiedFavorites(launchIntent);
        isHostMode = opensFavDeepLink || isNormalLaunchIntent(launchIntent, getPackageName());

        if (firstTime) {
            ScrapeTags.startWork(this);
            firstTime = false;
        }

        recreatedForTheme = savedInstanceState != null && ThemeHelper.isThemeRecreationWindowActive();

        if (isHostMode) {
            setupSingleActivityHost(launchIntent, opensFavDeepLink, savedInstanceState == null);
        } else {
            setupSubScreenMode(launchIntent);
        }
    }

    private boolean isNormalLaunchIntent(@NonNull Intent intent, @NonNull String pkg) {
        if (intent.getBooleanExtra(pkg + ".ISBYTAG", false)) return false;
        if (intent.getBooleanExtra(pkg + ".SEARCHMODE", false)) return false;
        if (intent.getBooleanExtra(pkg + ".BYBOOKMARK", false)) return false;
        Uri data = intent.getData();
        return data == null || data.getPathSegments().isEmpty();
    }


    private void setupSingleActivityHost(@NonNull Intent intent, boolean openFavoriteTab, boolean freshLaunch) {
        setContentView(R.layout.activity_main_host);
        masterLayout = findViewById(R.id.meta_host_root);
        hostViewModel = new ViewModelProvider(this).get(MainHostViewModel.class);

        if (freshLaunch) {
            if (openFavoriteTab) {
                hostViewModel.setActiveTab(MetaBottomNavController.Tab.FAVORITE);
            } else if (intent.hasExtra(EXTRA_INITIAL_TAB)) {
                int ord = intent.getIntExtra(EXTRA_INITIAL_TAB, 0);
                MetaBottomNavController.Tab[] tabs = MetaBottomNavController.Tab.values();
                if (ord >= 0 && ord < tabs.length) {
                    hostViewModel.setActiveTab(tabs[ord]);
                }
            }
        }

        MetaBottomNavController.Tab initialTab = hostViewModel.getActiveTab();
        bottomNavController = MetaBottomNavController.attachHost(
            this,
            initialTab,
            new MetaBottomNavController.OnTabSelectListener() {
                @Override
                public void onTabSelected(@NonNull MetaBottomNavController.Tab tab) {
                    switchTab(tab, true, false);
                }

                @Override
                public void onTabReselected(@NonNull MetaBottomNavController.Tab tab) {
                    scrollTabToTop(tab);
                }

                @Override
                public void onSearchClicked(@NonNull MetaBottomNavController.Tab activeTab) {
                    handleContextualSearch(activeTab);
                }
            }
        );

        switchTab(initialTab, false, true);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                MetaBottomNavController.Tab current = hostViewModel.getActiveTab();
                if (current == MetaBottomNavController.Tab.FAVORITE) {
                    Fragment f = getSupportFragmentManager().findFragmentByTag(TAG_FAVORITE);
                    if (f instanceof FavoriteTabFragment && ((FavoriteTabFragment) f).handleBackPressed()) {
                        return;
                    }
                } else if (current == MetaBottomNavController.Tab.DOWNLOADED) {
                    Fragment f = getSupportFragmentManager().findFragmentByTag(TAG_DOWNLOADED);
                    if (f instanceof DownloadedTabFragment && ((DownloadedTabFragment) f).handleBackPressed()) {
                        return;
                    }
                } else if (current == MetaBottomNavController.Tab.SETTINGS) {
                    Fragment f = getSupportFragmentManager().findFragmentByTag(TAG_SETTINGS);
                    if (f instanceof SettingsTabFragment && ((SettingsTabFragment) f).handleBackPressed()) {
                        return;
                    }
                }
                if (current != MetaBottomNavController.Tab.HOME) {
                    switchTab(MetaBottomNavController.Tab.HOME, true, false);
                    if (bottomNavController != null) {
                        bottomNavController.setActiveTab(MetaBottomNavController.Tab.HOME, true);
                    }
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });
    }

    private void handleContextualSearch(@NonNull MetaBottomNavController.Tab activeTab) {
        FragmentManager fm = getSupportFragmentManager();
        switch (activeTab) {
            case FAVORITE: {
                Fragment f = fm.findFragmentByTag(TAG_FAVORITE);
                if (f instanceof FavoriteTabFragment) {
                    ((FavoriteTabFragment) f).toggleInlineSearch();
                }
                break;
            }
            case DOWNLOADED: {
                Fragment f = fm.findFragmentByTag(TAG_DOWNLOADED);
                if (f instanceof DownloadedTabFragment) {
                    ((DownloadedTabFragment) f).toggleInlineSearch();
                }
                break;
            }
            case SETTINGS: {
                Fragment f = fm.findFragmentByTag(TAG_SETTINGS);
                if (f instanceof SettingsTabFragment) {
                    ((SettingsTabFragment) f).toggleInlineSearch();
                }
                break;
            }
            case HOME:
            default:
                startActivity(new Intent(this, SearchActivity.class));
                FluentMotion.applyChildOpenTransition(this);
                break;
        }
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!isHostMode || hostViewModel == null) return;
        if (opensUnifiedFavorites(intent)) {
            switchTab(MetaBottomNavController.Tab.FAVORITE, true, false);
            if (bottomNavController != null) {
                bottomNavController.setActiveTab(MetaBottomNavController.Tab.FAVORITE, true);
            }
        } else if (intent.hasExtra(EXTRA_INITIAL_TAB)) {
            int ord = intent.getIntExtra(EXTRA_INITIAL_TAB, 0);
            MetaBottomNavController.Tab[] tabs = MetaBottomNavController.Tab.values();
            if (ord >= 0 && ord < tabs.length) {
                switchTab(tabs[ord], true, false);
                if (bottomNavController != null) {
                    bottomNavController.setActiveTab(tabs[ord], true);
                }
            }
        }
    }

    private void switchTab(@NonNull MetaBottomNavController.Tab target, boolean animate, boolean synchronous) {
        hostViewModel.setActiveTab(target);
        FragmentManager fm = getSupportFragmentManager();
        FragmentTransaction tx = fm.beginTransaction();
        if (animate && !synchronous && FluentMotion.animatorsEnabled()) {
            tx.setCustomAnimations(R.anim.meta_tab_fade_in, R.anim.meta_tab_fade_out);
        }

        String targetTag = tagForTab(target);
        for (Fragment existing : fm.getFragments()) {
            if (existing == null || targetTag.equals(existing.getTag())) continue;
            if (!existing.isHidden()) {
                if (!synchronous) {
                    if (existing instanceof FavoriteTabFragment) {
                        ((FavoriteTabFragment) existing).onTabHidden();
                    } else if (existing instanceof DownloadedTabFragment) {
                        ((DownloadedTabFragment) existing).onTabHidden();
                    } else if (existing instanceof SettingsTabFragment) {
                        ((SettingsTabFragment) existing).onTabHidden();
                    }
                }
                tx.hide(existing);
            }
        }

        Fragment targetFrag = fm.findFragmentByTag(targetTag);
        if (targetFrag == null) {
            targetFrag = createFragmentForTab(target);
            tx.add(R.id.meta_tab_container, targetFrag, targetTag);
        } else {
            tx.show(targetFrag);
        }
        if (synchronous) {
            tx.commitNowAllowingStateLoss();
        } else {
            tx.commitAllowingStateLoss();
        }

        if (!synchronous) {
            if (targetFrag instanceof HomeTabFragment) {
                ((HomeTabFragment) targetFrag).onTabShown();
            } else if (targetFrag instanceof FavoriteTabFragment) {
                ((FavoriteTabFragment) targetFrag).onTabShown();
            } else if (targetFrag instanceof DownloadedTabFragment) {
                ((DownloadedTabFragment) targetFrag).onTabShown();
            } else if (targetFrag instanceof SettingsTabFragment) {
                ((SettingsTabFragment) targetFrag).onTabShown();
            }
        }
    }

    private void scrollTabToTop(@NonNull MetaBottomNavController.Tab tab) {
        Fragment f = getSupportFragmentManager().findFragmentByTag(tagForTab(tab));
        if (f instanceof HomeTabFragment) {
            ((HomeTabFragment) f).scrollToTop();
        } else if (f instanceof FavoriteTabFragment) {
            ((FavoriteTabFragment) f).scrollToTop();
        } else if (f instanceof DownloadedTabFragment) {
            ((DownloadedTabFragment) f).scrollToTop();
        }
    }

    @NonNull
    private static String tagForTab(@NonNull MetaBottomNavController.Tab tab) {
        switch (tab) {
            case FAVORITE:
                return TAG_FAVORITE;
            case DOWNLOADED:
                return TAG_DOWNLOADED;
            case SETTINGS:
                return TAG_SETTINGS;
            case HOME:
            default:
                return TAG_HOME;
        }
    }

    @NonNull
    private static Fragment createFragmentForTab(@NonNull MetaBottomNavController.Tab tab) {
        switch (tab) {
            case FAVORITE:
                return new FavoriteTabFragment();
            case DOWNLOADED:
                return new DownloadedTabFragment();
            case SETTINGS:
                return new SettingsTabFragment();
            case HOME:
            default:
                return new HomeTabFragment();
        }
    }


    private void setupSubScreenMode(@NonNull Intent intent) {
        setContentView(R.layout.activity_main);
        subScreenViewModel = new ViewModelProvider(this).get(MainSubScreenViewModel.class);
        activeSort = Global.getSortType();
        selectStartMode(intent, getPackageName());
        LogUtility.d("Main sub-screen started with mode " + modeType);

        boolean restoringCached = modeType != ModeType.ID && subScreenViewModel.isLoaded();
        if (restoringCached) {
            if (subScreenViewModel.getSortType() != null) {
                activeSort = subScreenViewModel.getSortType();
            }
            currentSearchQuery = subScreenViewModel.getSearchQuery();
            currentSearchTags.clear();
            currentSearchTags.addAll(subScreenViewModel.getSearchTags());
            currentSearchRanges = subScreenViewModel.getSearchRanges();
            if (inspector != null) {
                if (modeType == ModeType.SEARCH || modeType == ModeType.TAG) {
                    inspector.setSortType(activeSort);
                }
                inspector.setPage(subScreenViewModel.getPage());
            }
        } else {
            if (inspector != null && inspector.getSortType() != null) {
                activeSort = inspector.getSortType();
            }
            subScreenViewModel.setSortType(activeSort);
            subScreenViewModel.setSearchContext(
                currentSearchQuery,
                currentSearchTags,
                currentSearchRanges,
                inspector != null ? inspector.getTag() : null
            );
        }

        masterLayout = findViewById(R.id.master_layout);
        toolbar = findViewById(R.id.toolbar);
        recycler = findViewById(R.id.recycler);
        refresher = findViewById(R.id.refresher);
        pageSwitcher = findViewById(R.id.page_switcher);
        sortStrip = findViewById(R.id.meta_sort_strip);
        sortChipContainer = findViewById(R.id.meta_sort_chip_container);
        subSearchPill = findViewById(R.id.meta_sub_search_pill);
        subSearchPillText = findViewById(R.id.meta_sub_search_pill_text);
        subSearchPillBadge = findViewById(R.id.meta_sub_search_pill_badge);
        subSearchFab = findViewById(R.id.meta_sub_search_fab);

        setSupportActionBar(toolbar);
        ActionBar bar = Objects.requireNonNull(getSupportActionBar());
        bar.setDisplayShowTitleEnabled(true);
        bar.setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationIcon(R.drawable.ic_arrow_back);
        Global.setTint(this, toolbar.getNavigationIcon());
        toolbar.setNavigationOnClickListener(v -> finish());

        boolean enableRefineSearch = (modeType == ModeType.SEARCH || modeType == ModeType.TAG || modeType == ModeType.BOOKMARK);
        if (recycler != null) {
            int side = ThemeHelper.dp(this, 6);
            recycler.setPadding(side, ThemeHelper.dp(this, 4), side, ThemeHelper.dp(this, enableRefineSearch ? 78 : 20));
        }
        if (pageSwitcher != null) {
            if (pageSwitcher.getLayoutParams() instanceof androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) {
                androidx.constraintlayout.widget.ConstraintLayout.LayoutParams lp =
                    (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) pageSwitcher.getLayoutParams();
                lp.bottomMargin = ThemeHelper.dp(this, 14);
                lp.setMarginStart(ThemeHelper.dp(this, 10));
                lp.setMarginEnd(ThemeHelper.dp(this, enableRefineSearch ? 74 : 12));
                pageSwitcher.setLayoutParams(lp);
            }
            pageSwitcher.setOnVisibilityChangedListener(() -> updateSubFeedBottomPadding(enableRefineSearch));
            updateSubFeedBottomPadding(enableRefineSearch);
        }

        setupSubRefineSearchUi(enableRefineSearch);
        initializeSubSortChips();
        initializeSubRecyclerView();
        initializeSubPageSwitcher();
        refresher.setOnRefreshListener(this::refreshSubFeed);
        setSubActivityTitle();

        if (restoringCached) {
            restoreSubFeedFromMemory();
        } else if (inspector != null) {
            if (modeType == ModeType.ID) {
                inspector.start();
            } else {
                startSubRequest(inspector, true, Math.max(1, inspector.getPage()));
            }
        }
    }

    private void restoreSubFeedFromMemory() {
        List<GenericGallery> cached = subScreenViewModel.getGalleries();
        adapter.restartDataset(cached);
        showPageSwitcher(subScreenViewModel.getPage(), subScreenViewModel.getPageCount());
        if (refresher != null) refresher.setRefreshing(false);
        inspecting = false;
        int savedPos = subScreenViewModel.getScrollPosition();
        int savedOffset = subScreenViewModel.getScrollOffset();
        if (savedPos > 0) {
            recycler.post(() -> {
                if (recycler != null && recycler.getLayoutManager() instanceof CustomGridLayoutManager) {
                    ((CustomGridLayoutManager) recycler.getLayoutManager()).scrollToPositionWithOffset(savedPos, savedOffset);
                }
            });
        }
        TextView activeChip = sortChipViews.get(activeSort);
        if (activeChip != null) FluentMotion.scrollChipIntoCenter(sortStrip, activeChip);
    }

    private void saveSubScrollPosition() {
        if (isHostMode || recycler == null || subScreenViewModel == null) return;
        if (recycler.getLayoutManager() instanceof CustomGridLayoutManager) {
            CustomGridLayoutManager lm = (CustomGridLayoutManager) recycler.getLayoutManager();
            int pos = lm.findFirstVisibleItemPosition();
            View first = lm.findViewByPosition(pos);
            int offset = first == null ? 0 : first.getTop();
            if (pos != RecyclerView.NO_POSITION) {
                subScreenViewModel.saveScroll(pos, offset);
            }
        }
    }

    private void updateSubFeedBottomPadding(boolean hasFloatingSearchFab) {
        if (recycler == null) return;
        boolean switcherVisible = pageSwitcher != null && pageSwitcher.getVisibility() == View.VISIBLE;
        int bottomDp = (switcherVisible || hasFloatingSearchFab) ? 78 : 20;
        recycler.setPadding(
            recycler.getPaddingLeft(),
            recycler.getPaddingTop(),
            recycler.getPaddingRight(),
            ThemeHelper.dp(this, bottomDp)
        );
    }

    private void startSubRequest(@NonNull InspectorV3 source, boolean reset, int targetPage) {
        if (inspector != null) {
            inspector.cancel();
        }
        final int requestGen = subScreenViewModel.nextRequestGeneration();
        final InspectorV3[] ref = new InspectorV3[1];
        InspectorV3 next = source.cloneInspector(this, createSubInspectorResponse(requestGen, reset, targetPage, ref));
        if (modeType == ModeType.SEARCH || modeType == ModeType.TAG) {
            next.setSortType(activeSort);
        }
        next.setPage(Math.max(1, targetPage));
        ref[0] = next;
        inspector = next;
        inspector.start();
    }

    private InspectorV3.InspectorResponse createSubInspectorResponse(
        int requestGen,
        boolean reset,
        int requestedPage,
        @NonNull InspectorV3[] inspectorRef
    ) {
        return new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onStart() {
                if (subScreenViewModel == null || requestGen != subScreenViewModel.getRequestGeneration()) return;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || requestGen != subScreenViewModel.getRequestGeneration()) return;
                    if (refresher != null) refresher.setRefreshing(true);
                    hideError();
                });
            }

            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                super.onSuccess(galleries);
                if (subScreenViewModel == null || requestGen != subScreenViewModel.getRequestGeneration()) return;
                InspectorV3 completed = inspectorRef[0] != null ? inspectorRef[0] : inspector;
                int totalPages = completed != null ? Math.max(1, completed.getPageCount()) : Math.max(1, requestedPage);
                if (reset) {
                    subScreenViewModel.setFeed(galleries, activeSort, requestedPage, totalPages);
                } else {
                    subScreenViewModel.appendGalleries(galleries, requestedPage, totalPages);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || requestGen != subScreenViewModel.getRequestGeneration()) return;
                    if (adapter != null) adapter.resetStatuses();
                    if (reset) {
                        adapter.restartDataset(galleries);
                        showPageSwitcher(requestedPage, totalPages);
                        if (recycler != null) recycler.smoothScrollToPosition(0);
                    } else {
                        adapter.addGalleries(galleries);
                        showPageSwitcher(requestedPage, totalPages);
                    }
                    if (galleries.isEmpty()) {
                        showError(R.string.no_entry_found, null);
                    }
                });
            }

            @Override
            public void onFailure(Exception e) {
                super.onFailure(e);
                if (subScreenViewModel == null || requestGen != subScreenViewModel.getRequestGeneration()) return;
                if (ThemeHelper.isThemeRecreationWindowActive()) return;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || isChangingConfigurations()) return;
                    if (requestGen != subScreenViewModel.getRequestGeneration()) return;
                    showError(R.string.unable_to_connect_to_the_site, v -> {
                        if (inspector != null) {
                            startSubRequest(inspector, reset, requestedPage);
                        }
                    });
                });
            }

            @Override
            public void onEnd() {
                if (subScreenViewModel == null || requestGen != subScreenViewModel.getRequestGeneration()) return;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || requestGen != subScreenViewModel.getRequestGeneration()) return;
                    if (refresher != null) refresher.setRefreshing(false);
                    inspecting = false;
                });
            }
        };
    }

    private void setupSubRefineSearchUi(boolean enabled) {
        if (!enabled) {
            if (subSearchPill != null) subSearchPill.setVisibility(View.GONE);
            if (subSearchFab != null) subSearchFab.setVisibility(View.GONE);
            return;
        }
        if (subSearchPill != null) {
            subSearchPill.setVisibility(View.VISIBLE);
            FluentMotion.attachPressScale(subSearchPill, 0.98f);
            subSearchPill.setOnClickListener(v -> openRefineSearch());
        }
        if (subSearchFab != null) {
            int onAccent = ThemeHelper.resolveColor(this,
                com.google.android.material.R.attr.colorOnPrimary, getColor(R.color.meta_on_primary));
            subSearchFab.setBackground(ThemeHelper.createMonetGradientDrawable(this, ThemeHelper.dp(this, 16), false));
            ImageView fabIcon = findViewById(R.id.meta_sub_search_fab_icon);
            if (fabIcon != null) {
                ImageViewCompat.setImageTintList(fabIcon, ColorStateList.valueOf(onAccent));
            }
            FluentMotion.attachPressScale(subSearchFab, 0.93f);
            subSearchFab.setVisibility(View.VISIBLE);
            subSearchFab.setOnClickListener(v -> openRefineSearch());
            int threshold = Math.max(ThemeHelper.dp(this, 12), ViewConfiguration.get(this).getScaledTouchSlop());
            subSearchFabController = new ScrollFabVisibilityController(threshold);
        }
    }

    private void openRefineSearch() {
        Intent intent = SearchActivity.createRefineIntent(
            this,
            currentSearchQuery,
            currentSearchTags,
            currentSearchRanges
        );
        startActivity(intent);
        FluentMotion.applyChildOpenTransition(this);
    }

    private void animateSubSearchFab(boolean show) {
        if (subSearchFab == null) return;
        subSearchFab.animate().cancel();
        float hideOffset = (subSearchFab.getHeight() > 0 ? subSearchFab.getHeight() : ThemeHelper.dp(this, 52))
            + ThemeHelper.dp(this, 24);
        if (!FluentMotion.animatorsEnabled()) {
            subSearchFab.setTranslationY(show ? 0f : hideOffset);
            subSearchFab.setScaleX(show ? 1f : 0.85f);
            subSearchFab.setScaleY(show ? 1f : 0.85f);
            subSearchFab.setAlpha(show ? 1f : 0f);
            subSearchFab.setClickable(show);
            subSearchFab.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
            return;
        }
        FastOutSlowInInterpolator ease = new FastOutSlowInInterpolator();
        if (show) {
            subSearchFab.setVisibility(View.VISIBLE);
            subSearchFab.setClickable(true);
            subSearchFab.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(ease)
                .start();
        } else {
            subSearchFab.setClickable(false);
            subSearchFab.animate()
                .translationY(hideOffset)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .alpha(0f)
                .setDuration(160L)
                .setInterpolator(ease)
                .start();
        }
    }

    private void initializeSubSortChips() {
        if (sortStrip == null || sortChipContainer == null) return;
        boolean showSortStrip = (modeType == ModeType.SEARCH || modeType == ModeType.TAG);
        sortStrip.setVisibility(showSortStrip ? View.VISIBLE : View.GONE);
        if (!showSortStrip) return;

        if (inspector != null && inspector.getSortType() != null) {
            activeSort = inspector.getSortType();
        }
        sortChipContainer.removeAllViews();
        sortChipViews.clear();
        int padH = ThemeHelper.dp(this, 13);
        int height = ThemeHelper.dp(this, 32);
        int gap = ThemeHelper.dp(this, 7);

        SortType[] ordered = SortType.values();
        for (int i = 0; i < ordered.length; i++) {
            final SortType sort = ordered[i];
            TextView chip = new TextView(this);
            chip.setText(getString(sort.getNameId()));
            chip.setTextSize(12.2f);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(padH, 0, padH, 0);
            chip.setSingleLine(true);
            chip.setClickable(true);
            chip.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, height);
            if (i < ordered.length - 1) lp.setMarginEnd(gap);
            chip.setLayoutParams(lp);
            FluentMotion.attachPressScale(chip, 0.95f);
            chip.setOnClickListener(v -> {
                if (sort == activeSort || inspector == null) return;
                activeSort = sort;
                if (subScreenViewModel != null) {
                    subScreenViewModel.setSortType(sort);
                }
                updateSubSortChipStyles(true);
                startSubRequest(inspector, true, 1);
            });
            sortChipContainer.addView(chip);
            sortChipViews.put(sort, chip);
        }
        updateSubSortChipStyles(false);
    }

    private void updateSubSortChipStyles(boolean scroll) {
        int accent = ThemeHelper.resolveColor(this,
            androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int textSec = ThemeHelper.resolveColor(this, R.attr.metaTextSecondary, getColor(R.color.meta_text_secondary));
        int strokePx = Math.max(1, ThemeHelper.dp(this, 1));
        float radius = ThemeHelper.dp(this, 16);
        boolean dark = ThemeHelper.isDarkThemeActive(this);

        for (Map.Entry<SortType, TextView> entry : sortChipViews.entrySet()) {
            boolean selected = entry.getKey() == activeSort;
            TextView tv = entry.getValue();
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(radius);
            if (selected) {
                bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 44 : 30));
                bg.setStroke(strokePx, ColorUtils.setAlphaComponent(accent, dark ? 120 : 96));
                tv.setTextColor(accent);
                tv.setTypeface(null, Typeface.BOLD);
                if (scroll) FluentMotion.scrollChipIntoCenter(sortStrip, tv);
            } else {
                bg.setColor(surface);
                bg.setStroke(strokePx, border);
                tv.setTextColor(textSec);
                tv.setTypeface(null, Typeface.NORMAL);
            }
            tv.setBackground(bg);
        }
    }

    private void initializeSubRecyclerView() {
        adapter = new ListAdapter(this);
        recycler.setAdapter(adapter);
        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (subSearchFabController != null) {
                    ScrollFabVisibilityController.Action fabAction = subSearchFabController.onScrolled(dy);
                    if (fabAction == ScrollFabVisibilityController.Action.HIDE) {
                        animateSubSearchFab(false);
                    } else if (fabAction == ScrollFabVisibilityController.Action.SHOW) {
                        animateSubSearchFab(true);
                    }
                }
                if (inspecting || !Global.isInfiniteScrollMain() || refresher.isRefreshing() || inspector == null) return;
                CustomGridLayoutManager manager = (CustomGridLayoutManager) recycler.getLayoutManager();
                if (manager == null) return;
                if (!pageSwitcher.lastPageReached() && lastGalleryReached(manager)) {
                    inspecting = true;
                    int nextPage = (subScreenViewModel != null ? subScreenViewModel.getPage() : inspector.getPage()) + 1;
                    startSubRequest(inspector, false, nextPage);
                }
            }
        });
        changeLayout(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
    }

    private void initializeSubPageSwitcher() {
        pageSwitcher.setChanger(new PageSwitcher.DefaultPageChanger() {
            @Override
            public void pageChanged() {
                if (inspector == null) return;
                startSubRequest(inspector, true, pageSwitcher.getActualPage());
            }
        });
    }

    private void refreshSubFeed() {
        if (inspector == null) {
            refresher.setRefreshing(false);
            return;
        }
        int targetPage = Global.isInfiniteScrollMain()
            ? 1
            : (subScreenViewModel != null ? subScreenViewModel.getPage() : Math.max(1, inspector.getPage()));
        startSubRequest(inspector, true, targetPage);
    }

    private void setSubActivityTitle() {
        ActionBar actionBar = Objects.requireNonNull(getSupportActionBar());
        String summary;
        switch (modeType) {
            case SEARCH:
                summary = inspector != null ? inspector.getSearchTitle() : "";
                break;
            case TAG:
                summary = (inspector != null && inspector.getTag() != null)
                    ? inspector.getTag().getName()
                    : "";
                break;
            default:
                summary = "";
                break;
        }
        if (subSearchPill != null && subSearchPill.getVisibility() == View.VISIBLE) {
            actionBar.setDisplayShowTitleEnabled(false);
            if (subSearchPillText != null) {
                String label = summary != null && !summary.trim().isEmpty()
                    ? summary.trim()
                    : (currentSearchQuery != null && !currentSearchQuery.isEmpty()
                        ? currentSearchQuery
                        : getString(R.string.meta_search_refine_hint));
                subSearchPillText.setText(label);
            }
            if (subSearchPillBadge != null) {
                int activeFilters = SearchActivity.countActiveFilterCount(currentSearchTags, currentSearchRanges);
                if (activeFilters > 0) {
                    subSearchPillBadge.setVisibility(View.VISIBLE);
                    subSearchPillBadge.setText(String.valueOf(activeFilters));
                    int accent = ThemeHelper.resolveColor(this,
                        androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
                    int onAccent = ThemeHelper.resolveColor(this,
                        com.google.android.material.R.attr.colorOnPrimary, getColor(R.color.meta_on_primary));
                    GradientDrawable bg = new GradientDrawable();
                    bg.setShape(GradientDrawable.RECTANGLE);
                    bg.setCornerRadius(ThemeHelper.dp(this, 9));
                    bg.setColor(accent);
                    subSearchPillBadge.setBackground(bg);
                    subSearchPillBadge.setTextColor(onAccent);
                } else {
                    subSearchPillBadge.setVisibility(View.GONE);
                }
            }
            return;
        }
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setTitle(summary != null && !summary.isEmpty() ? summary : getString(R.string.app_name));
    }

    private boolean lastGalleryReached(CustomGridLayoutManager manager) {
        return recycler.getAdapter() != null
            && manager.findLastVisibleItemPosition() >= (recycler.getAdapter().getItemCount() - 1 - manager.getSpanCount());
    }

    public void setIdOpenedGallery(int idOpenedGallery) {
        this.idOpenedGallery = idOpenedGallery;
    }

    private void hideError() {
        runOnUiThread(() -> {
            if (snackbar != null && snackbar.isShown()) {
                snackbar.dismiss();
                snackbar = null;
            }
        });
    }

    private void showError(@StringRes int text, @Nullable View.OnClickListener listener) {
        if (masterLayout == null) return;
        if (listener == null) {
            snackbar = Snackbar.make(masterLayout, text, Snackbar.LENGTH_SHORT);
        } else {
            snackbar = Snackbar.make(masterLayout, text, Snackbar.LENGTH_INDEFINITE);
            snackbar.setAction(R.string.retry, listener);
        }
        snackbar.show();
    }

    private void selectStartMode(Intent intent, String packageName) {
        Uri data = intent.getData();
        if (intent.getBooleanExtra(packageName + ".ISBYTAG", false))
            useTagMode(intent, packageName);
        else if (intent.getBooleanExtra(packageName + ".SEARCHMODE", false))
            useSearchMode(intent, packageName);
        else if (intent.getBooleanExtra(packageName + ".BYBOOKMARK", false))
            useBookmarkMode(intent, packageName);
        else if (data != null) manageDataStart(data);
    }

    private boolean opensUnifiedFavorites(Intent intent) {
        if (intent.getBooleanExtra(getPackageName() + ".FAVORITE", false)) return true;
        Uri data = intent.getData();
        if (data != null && !data.getPathSegments().isEmpty()
            && "favorites".equals(data.getPathSegments().get(0))) return true;
        if (!intent.getBooleanExtra(getPackageName() + ".BYBOOKMARK", false)) return false;
        InspectorV3 bookmarkInspector;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bookmarkInspector = intent.getParcelableExtra(
                getPackageName() + ".INSPECTOR", InspectorV3.class);
        } else {
            @SuppressWarnings("deprecation")
            InspectorV3 legacy = intent.getParcelableExtra(getPackageName() + ".INSPECTOR");
            bookmarkInspector = legacy;
        }
        return bookmarkInspector != null
            && bookmarkInspector.getRequestType() == ApiRequestType.FAVORITE;
    }

    private void useBookmarkMode(Intent intent, String packageName) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            inspector = intent.getParcelableExtra(packageName + ".INSPECTOR", InspectorV3.class);
        } else {
            @SuppressWarnings("deprecation")
            InspectorV3 legacy = intent.getParcelableExtra(packageName + ".INSPECTOR");
            inspector = legacy;
        }
        assert inspector != null;
        inspector.initialize(this, resetDataset);
        modeType = ModeType.BOOKMARK;
        ApiRequestType type = inspector.getRequestType();
        if (type == ApiRequestType.BYTAG) modeType = ModeType.TAG;
        else if (type == ApiRequestType.BYSEARCH) modeType = ModeType.SEARCH;
    }

    private void useSearchMode(Intent intent, String packageName) {
        String query = intent.getStringExtra(packageName + ".QUERY");
        if (!tryOpenId(query)) {
            createSearchInspector(intent, packageName, query == null ? "" : query);
        }
    }

    private void createSearchInspector(Intent intent, String packageName, String query) {
        boolean advanced = intent.getBooleanExtra(packageName + ".ADVANCED", false);
        ArrayList<Tag> tagArrayList;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            tagArrayList = intent.getParcelableArrayListExtra(packageName + ".TAGS", Tag.class);
        } else {
            @SuppressWarnings("deprecation")
            ArrayList<Tag> legacy = intent.getParcelableArrayListExtra(packageName + ".TAGS");
            tagArrayList = legacy;
        }
        Ranges ranges;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ranges = intent.getParcelableExtra(getPackageName() + ".RANGES", Ranges.class);
        } else {
            @SuppressWarnings("deprecation")
            Ranges legacyRanges = intent.getParcelableExtra(getPackageName() + ".RANGES");
            ranges = legacyRanges;
        }
        HashSet<Tag> tags = null;
        query = query.trim();
        currentSearchQuery = query;
        currentSearchTags.clear();
        currentSearchRanges = ranges;
        if (advanced && tagArrayList != null) {
            tags = new HashSet<>(tagArrayList);
            currentSearchTags.addAll(SearchActivity.collectSelectedTags(tagArrayList));
        }
        inspector = InspectorV3.searchInspector(this, query, tags, 1, Global.getSortType(), ranges, resetDataset);
        modeType = ModeType.SEARCH;
    }

    private boolean tryOpenId(@Nullable String query) {
        if (query == null) return false;
        try {
            int id = Integer.parseInt(query.trim());
            inspector = InspectorV3.galleryInspector(this, id, startGallery);
            modeType = ModeType.ID;
            return true;
        } catch (NumberFormatException ignore) {
        }
        return false;
    }

    private void useTagMode(Intent intent, String packageName) {
        Tag t;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            t = intent.getParcelableExtra(packageName + ".TAG", Tag.class);
        } else {
            @SuppressWarnings("deprecation")
            Tag legacyTag = intent.getParcelableExtra(packageName + ".TAG");
            t = legacyTag;
        }
        currentSearchQuery = "";
        currentSearchTags.clear();
        currentSearchRanges = null;
        if (t != null) {
            currentSearchTags.add(new Tag(t.getName(), t.getCount(), t.getId(), t.getType(), TagStatus.ACCEPTED));
        }
        inspector = InspectorV3.tagInspector(this, t, 1, Global.getSortType(), resetDataset);
        modeType = ModeType.TAG;
    }

    private void manageDataStart(Uri data) {
        List<String> datas = data.getPathSegments();
        if (datas.isEmpty()) return;
        TagType dataType = TagType.typeByName(datas.get(0));
        if (dataType != TagType.UNKNOWN) useDataTagMode(datas, dataType);
        else useDataSearchMode(data, datas);
    }

    private void useDataSearchMode(Uri data, List<String> datas) {
        String query = data.getQueryParameter("q");
        String pageParam = data.getQueryParameter("page");
        SortType type = SortType.findFromAddition(data.getQueryParameter("sort"));
        int page = 1;
        if (pageParam != null) {
            try {
                page = Integer.parseInt(pageParam);
            } catch (NumberFormatException ignored) {
            }
        }
        currentSearchQuery = query == null ? "" : query.trim();
        currentSearchTags.clear();
        currentSearchRanges = null;
        inspector = InspectorV3.searchInspector(this, query, null, page, type, null, resetDataset);
        modeType = ModeType.SEARCH;
    }

    private void useDataTagMode(List<String> datas, TagType type) {
        String query = datas.get(1);
        Tag tag = Queries.TagTable.getTagFromTagName(query);
        if (tag == null)
            tag = new Tag(query, -1, SpecialTagIds.INVALID_ID, type, TagStatus.DEFAULT);
        SortType sortType = SortType.RECENT_ALL_TIME;
        if (datas.size() == 3) {
            sortType = SortType.findFromAddition(datas.get(2));
        }
        currentSearchQuery = "";
        currentSearchTags.clear();
        currentSearchRanges = null;
        currentSearchTags.add(new Tag(tag.getName(), tag.getCount(), tag.getId(), tag.getType(), TagStatus.ACCEPTED));
        inspector = InspectorV3.tagInspector(this, tag, 1, sortType, resetDataset);
        modeType = ModeType.TAG;
    }

    public void showPageSwitcher(final int actualPage, final int totalPage) {
        if (pageSwitcher == null) return;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || pageSwitcher == null) return;
            pageSwitcher.syncPages(totalPage, actualPage);
            boolean visible = PageSwitcher.shouldShow(totalPage, Global.isInfiniteScrollMain());
            pageSwitcher.setVisibility(visible ? View.VISIBLE : View.GONE);
            boolean hasRefineFab = subSearchFab != null && subSearchFab.getVisibility() == View.VISIBLE;
            updateSubFeedBottomPadding(hasRefineFab);
        });
    }

    @Override
    protected void onPause() {
        saveSubScrollPosition();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (!isHostMode) {
            saveSubScrollPosition();
            if (inspector != null) {
                inspector.cancel();
            }
            if (subScreenViewModel != null) {
                subScreenViewModel.invalidateRequests();
            }
        }
        super.onDestroy();
    }

    @SuppressLint("NotifyDataSetChanged")
    @Override
    protected void onResume() {
        super.onResume();
        if (!recreatedForTheme && !ThemeHelper.isThemeRecreationWindowActive()) {
            Login.initLogin(this);
            Login.ensureUserLoaded(this);
        }
        recreatedForTheme = false;

        SharedPreferences settings = getSharedPreferences("Settings", 0);
        LocaleListCompat setLocaleList = AppCompatDelegate.getApplicationLocales();
        settings.edit().putString(getString(R.string.preference_key_language),
            setLocaleList.isEmpty() ? getString(R.string.key_default_value) :
                Objects.requireNonNull(setLocaleList.get(0)).toLanguageTag()).apply();

        if (isHostMode) {
            if (idOpenedGallery != -1) {
                Fragment home = getSupportFragmentManager().findFragmentByTag(TAG_HOME);
                if (home instanceof HomeTabFragment) {
                    ((HomeTabFragment) home).updateOpenedGalleryStatus(idOpenedGallery);
                }
                idOpenedGallery = -1;
            }
        } else {
            if (idOpenedGallery != -1 && adapter != null) {
                adapter.updateColor(idOpenedGallery);
                idOpenedGallery = -1;
            }
            invalidateOptionsMenu();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        boolean landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (isHostMode) {
            super.onConfigurationChanged(newConfig);
            FragmentManager fm = getSupportFragmentManager();
            Fragment h = fm.findFragmentByTag(TAG_HOME);
            if (h instanceof HomeTabFragment) ((HomeTabFragment) h).onOrientationChanged(landscape);
            Fragment f = fm.findFragmentByTag(TAG_FAVORITE);
            if (f instanceof FavoriteTabFragment) ((FavoriteTabFragment) f).onOrientationChanged(landscape);
            Fragment d = fm.findFragmentByTag(TAG_DOWNLOADED);
            if (d instanceof DownloadedTabFragment) ((DownloadedTabFragment) d).onOrientationChanged(landscape);
        } else {
            super.onConfigurationChanged(newConfig);
        }
    }

    @Override
    protected void changeLayout(boolean landscape) {
        if (recycler == null) return;
        super.changeLayout(landscape);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (isHostMode) return false;
        getMenuInflater().inflate(R.menu.meta_home, menu);

        MenuItem themeItem = menu.findItem(R.id.meta_action_theme);
        if (themeItem != null) {
            themeItem.setIcon(ThemeHelper.isDarkThemeActive(this)
                ? R.drawable.ic_meta_sun
                : R.drawable.ic_meta_moon);
        }

        MenuItem tagItem = menu.findItem(R.id.tag_manager);
        if (tagItem != null) {
            if (modeType == ModeType.TAG && inspector != null && inspector.getTag() != null && inspector.getTag().getId() > 0) {
                tagItem.setVisible(true);
                updateTagStatus(tagItem, inspector.getTag().getStatus());
            } else {
                tagItem.setVisible(false);
            }
        }
        Utility.tintMenu(this, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (isHostMode) return super.onOptionsItemSelected(item);
        int id = item.getItemId();
        if (id == R.id.meta_action_theme) {
            saveSubScrollPosition();
            if (inspector != null) {
                inspector.cancel();
            }
            if (subScreenViewModel != null) {
                subScreenViewModel.invalidateRequests();
            }
            ThemeHelper.toggleDarkLightMode(this);
            return true;
        } else if (id == R.id.meta_action_refresh) {
            refreshSubFeed();
            return true;
        } else if (id == R.id.tag_manager && inspector != null && inspector.getTag() != null) {
            TagStatus ts = TagV2.updateStatus(inspector.getTag());
            updateTagStatus(item, ts);
            Global.markHomeSettingsDirty();
            return true;
        } else if (id == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void updateTagStatus(MenuItem item, TagStatus ts) {
        switch (ts) {
            case DEFAULT:
                item.setIcon(R.drawable.ic_help);
                break;
            case AVOIDED:
                item.setIcon(R.drawable.ic_close);
                break;
            case ACCEPTED:
                item.setIcon(R.drawable.ic_check);
                break;
        }
        Global.setTint(this, item.getIcon());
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
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Global.initStorage(this);
        if (requestCode == 1 && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED && isHostMode) {
            switchTab(MetaBottomNavController.Tab.DOWNLOADED, true, false);
            if (bottomNavController != null) {
                bottomNavController.setActiveTab(MetaBottomNavController.Tab.DOWNLOADED, true);
            }
        }
    }

    private enum ModeType {UNKNOWN, NORMAL, TAG, FAVORITE, SEARCH, BOOKMARK, ID}

    abstract class MainInspectorResponse extends InspectorV3.DefaultInspectorResponse {
        @Override
        public void onSuccess(List<GenericGallery> galleries) {
            super.onSuccess(galleries);
            if (adapter != null) adapter.resetStatuses();
            if (galleries.isEmpty()) showError(R.string.no_entry_found, null);
        }

        @Override
        public void onStart() {
            runOnUiThread(() -> {
                if (refresher != null) refresher.setRefreshing(true);
            });
            hideError();
        }

        @Override
        public void onEnd() {
            runOnUiThread(() -> {
                if (refresher != null) refresher.setRefreshing(false);
            });
            inspecting = false;
        }

        @Override
        public void onFailure(Exception e) {
            super.onFailure(e);
            if (ThemeHelper.isThemeRecreationWindowActive() || isFinishing() || isDestroyed() || isChangingConfigurations()) {
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || isChangingConfigurations()) return;
                showError(R.string.unable_to_connect_to_the_site, v -> {
                    if (inspector == null) return;
                    if (modeType == ModeType.ID) {
                        inspector = inspector.cloneInspector(MainActivity.this, inspector.getResponse());
                        inspector.start();
                    } else if (subScreenViewModel != null) {
                        startSubRequest(inspector, true, subScreenViewModel.getPage());
                    }
                });
            });
        }

        @Override
        public boolean shouldStart(InspectorV3 inspector) {
            return true;
        }
    }
}
