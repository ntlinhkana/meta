package com.maxwai.nclientv3;

import android.animation.ObjectAnimator;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.documentfile.provider.DocumentFile;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.SortType;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.async.ScrapeTags;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.loginapi.User;
import com.maxwai.nclientv3.settings.AuthStore;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.settings.SavedImageConfig;
import com.maxwai.nclientv3.settings.TagV2;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;
import com.maxwai.nclientv3.utility.OnboardingDefaults;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Skippable 7-step first-launch Setup Wizard (also re-launchable from Settings).
 *
 * Step order:
 * 1. Account Login (WebView / API Key / Skip)
 * 2. Default Home Feed Sort
 * 3. Preferred Feed Language
 * 4. Favorite & Avoided Tags (curated starter set + live background DB search)
 * 5. Gallery Detail Preview Grid Density (1..4 columns)
 * 6. Reading Mode (Paged / Vertical / Webtoon) + animated conditional LTR/RTL reveal for Paged
 * 7. Saved Images Folder (MediaStore Public Gallery / Custom SAF Folder / App-Private)
 */
public class OnboardingActivity extends GeneralActivity {
    public static final String EXTRA_FROM_SETTINGS = "com.meta.reader.ONBOARDING_FROM_SETTINGS";
    private static final int TOTAL_STEPS = 7;
    private static final FastOutSlowInInterpolator FLUENT_EASE = new FastOutSlowInInterpolator();

    private boolean launchedFromSettings = false;
    private ViewPager2 pager;
    private ProgressBar progressBar;
    private TextView stepBadge;
    private MaterialButton backBtn;
    private MaterialButton skipStepBtn;
    private TextView nextBtn;

    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingTagSearch;

    private SortType selectedSort;
    private Language selectedLanguage;
    private int selectedColumns;
    private int selectedScrollMode;
    private boolean selectedUseRtl;
    private SavedImageConfig.Destination selectedSaveDest;

    private ActivityResultLauncher<Uri> safFolderLauncher;
    @Nullable
    private OptionCardViews savePublicCard;
    @Nullable
    private OptionCardViews saveSafCard;
    @Nullable
    private OptionCardViews savePrivateCard;

    @Nullable
    private View accountPageRoot;
    @Nullable
    private ChipGroup tagChipGroup;
    @Nullable
    private TextView tagSummaryView;
    @Nullable
    private ViewGroup tagRootContainer;
    private final Map<Integer, Tag> displayedTags = new LinkedHashMap<>();
    private String currentTagQuery = "";

    private final Login.UserListener userListener = user -> runOnUiThread(this::bindAccountStatus);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_onboarding);
        launchedFromSettings = getIntent().getBooleanExtra(EXTRA_FROM_SETTINGS, false);

        ScrapeTags.startWork(this);

        selectedSort = Global.getDefaultSortType();
        selectedLanguage = Global.getOnlyLanguage();
        if (selectedLanguage == Language.UNKNOWN) selectedLanguage = Language.ALL;
        selectedColumns = OnboardingDefaults.clampColumnCount(Global.getColumnCount());
        selectedScrollMode = OnboardingDefaults.clampScrollMode(Global.getZoomScrollType(this));
        selectedUseRtl = Global.useRtl();
        selectedSaveDest = SavedImageConfig.getDestination(this);

        safFolderLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),
            treeUri -> {
                if (treeUri == null) return;
                int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                try {
                    getContentResolver().takePersistableUriPermission(treeUri, flags);
                } catch (SecurityException ignored) {
                }
                DocumentFile doc = DocumentFile.fromTreeUri(this, treeUri);
                String explicitName = doc != null ? doc.getName() : null;
                SavedImageConfig.setCustomSafFolder(this, treeUri, explicitName);
                selectedSaveDest = SavedImageConfig.Destination.CUSTOM_SAF;
                refreshSaveFolderCards(true);
            }
        );

        pager = findViewById(R.id.onboarding_pager);
        progressBar = findViewById(R.id.onboarding_progress);
        stepBadge = findViewById(R.id.onboarding_step_badge);
        backBtn = findViewById(R.id.onboarding_back_btn);
        skipStepBtn = findViewById(R.id.onboarding_skip_step_btn);
        nextBtn = findViewById(R.id.onboarding_next_btn);
        TextView skipAll = findViewById(R.id.onboarding_skip_all);

        nextBtn.setBackground(ThemeHelper.createMonetGradientDrawable(this, ThemeHelper.dp(this, 12), false));
        FluentMotion.attachPressScale(nextBtn, 0.96f);
        FluentMotion.attachPressScale(skipAll, 0.95f);

        pager.setAdapter(new StepPagerAdapter());
        pager.setOffscreenPageLimit(1);
        pager.setPageTransformer((page, position) -> {
            float abs = Math.abs(position);
            page.setAlpha(Math.max(0.25f, 1f - abs * 0.55f));
            float scale = 0.96f + (1f - Math.min(1f, abs)) * 0.04f;
            page.setScaleX(scale);
            page.setScaleY(scale);
        });

        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateChromeForStep(position, true);
            }
        });

        skipAll.setOnClickListener(v -> finishOnboarding());
        backBtn.setOnClickListener(v -> {
            int cur = pager.getCurrentItem();
            if (cur > 0) pager.setCurrentItem(cur - 1, true);
        });
        skipStepBtn.setOnClickListener(v -> advanceOrFinish());
        nextBtn.setOnClickListener(v -> advanceOrFinish());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                int cur = pager.getCurrentItem();
                if (cur > 0) {
                    pager.setCurrentItem(cur - 1, true);
                } else if (launchedFromSettings) {
                    finish();
                } else {
                    finishOnboarding();
                }
            }
        });

        Login.addUserListener(userListener);
        updateChromeForStep(0, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Login.initLogin(this);
        Login.ensureUserLoaded(this);
        bindAccountStatus();
    }

    @Override
    protected void onDestroy() {
        Login.removeUserListener(userListener);
        if (pendingTagSearch != null) mainHandler.removeCallbacks(pendingTagSearch);
        dbExecutor.shutdownNow();
        super.onDestroy();
    }

    private void advanceOrFinish() {
        int cur = pager.getCurrentItem();
        if (cur < TOTAL_STEPS - 1) {
            pager.setCurrentItem(cur + 1, true);
        } else {
            finishOnboarding();
        }
    }

    private void finishOnboarding() {
        Global.setOnboardingCompleted(this, true);
        Global.initFromShared(this);
        Global.markHomeSettingsDirty();
        if (launchedFromSettings) {
            finish();
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        FluentMotion.applyChildOpenTransition(this);
        finish();
    }

    private void updateChromeForStep(int step, boolean animate) {
        stepBadge.setText(getString(R.string.meta_onboard_step_counter, step + 1, TOTAL_STEPS));
        int targetProgress = (step + 1) * 100;
        if (animate && FluentMotion.animatorsEnabled()) {
            ObjectAnimator anim = ObjectAnimator.ofInt(progressBar, "progress", progressBar.getProgress(), targetProgress);
            anim.setDuration(220L);
            anim.setInterpolator(FLUENT_EASE);
            anim.start();
        } else {
            progressBar.setProgress(targetProgress);
        }

        boolean showBack = step > 0;
        backBtn.animate().cancel();
        if (animate && FluentMotion.animatorsEnabled()) {
            if (showBack) {
                backBtn.setVisibility(View.VISIBLE);
                backBtn.setEnabled(true);
                backBtn.animate().alpha(1f).setDuration(160L).setInterpolator(FLUENT_EASE).start();
            } else {
                backBtn.setEnabled(false);
                backBtn.animate().alpha(0f).setDuration(140L).setInterpolator(FLUENT_EASE)
                    .withEndAction(() -> backBtn.setVisibility(View.INVISIBLE)).start();
            }
        } else {
            backBtn.setAlpha(showBack ? 1f : 0f);
            backBtn.setEnabled(showBack);
            backBtn.setVisibility(showBack ? View.VISIBLE : View.INVISIBLE);
        }

        nextBtn.setText(step == TOTAL_STEPS - 1 ? R.string.meta_onboard_finish : R.string.meta_onboard_next);
    }


    private void setupAccountPage(@NonNull View root) {
        accountPageRoot = root;
        View heroBg = root.findViewById(R.id.onboarding_hero_icon_bg);
        ImageView heroIcon = root.findViewById(R.id.onboarding_hero_icon);
        heroBg.setBackground(ThemeHelper.createMonetGradientDrawable(this, ThemeHelper.dp(this, 14), false));
        heroIcon.setColorFilter(ThemeHelper.resolveColor(this,
            com.google.android.material.R.attr.colorOnPrimary, Color.WHITE));

        TextView webViewBtn = root.findViewById(R.id.onboarding_login_webview_btn);
        MaterialButton apiKeyBtn = root.findViewById(R.id.onboarding_login_apikey_btn);
        TextView continueGuest = root.findViewById(R.id.onboarding_continue_guest);

        webViewBtn.setBackground(ThemeHelper.createMonetGradientDrawable(this, ThemeHelper.dp(this, 12), false));
        FluentMotion.attachPressScale(webViewBtn, 0.97f);
        FluentMotion.attachPressScale(apiKeyBtn, 0.97f);

        webViewBtn.setOnClickListener(v -> {
            startActivity(new Intent(this, LoginActivity.class));
            FluentMotion.applyChildOpenTransition(this);
        });
        apiKeyBtn.setOnClickListener(v -> {
            startActivity(new Intent(this, ApiKeyActivity.class));
            FluentMotion.applyChildOpenTransition(this);
        });
        continueGuest.setOnClickListener(v -> advanceOrFinish());

        bindAccountStatus();
    }

    private void bindAccountStatus() {
        if (accountPageRoot == null) return;
        ImageView avatar = accountPageRoot.findViewById(R.id.onboarding_account_avatar);
        TextView name = accountPageRoot.findViewById(R.id.onboarding_account_name);
        TextView sub = accountPageRoot.findViewById(R.id.onboarding_account_state_sub);
        ImageView check = accountPageRoot.findViewById(R.id.onboarding_account_check);

        User user = Login.getUser();
        if (user != null) {
            name.setText(getString(R.string.meta_onboard_account_connected, user.getUsername()));
            sub.setText(R.string.meta_hub_account_signed_sub);
            check.setVisibility(View.VISIBLE);
            if (user.getAvatarUrl() != null && !user.getAvatarUrl().isEmpty()) {
                avatar.setPadding(0, 0, 0, 0);
                ImageDownloadUtility.loadAvatar(this, Uri.parse(user.getAvatarUrl()), user.getUsername(), avatar);
            } else {
                avatar.setImageResource(R.drawable.ic_person);
                Global.setTint(this, avatar.getDrawable());
            }
        } else if (AuthStore.hasApiKey(this)) {
            name.setText(R.string.meta_onboard_account_apikey_connected);
            sub.setText(R.string.meta_hub_account_signed_sub);
            check.setVisibility(View.VISIBLE);
            avatar.setImageResource(R.drawable.ic_person);
            Global.setTint(this, avatar.getDrawable());
        } else {
            name.setText(R.string.meta_hub_account_guest);
            sub.setText(R.string.meta_hub_account_guest_sub);
            check.setVisibility(View.GONE);
            avatar.setImageResource(R.drawable.ic_person);
            Global.setTint(this, avatar.getDrawable());
        }
    }


    private void setupSortPage(@NonNull View root) {
        ((TextView) root.findViewById(R.id.onboarding_page_title)).setText(R.string.meta_onboard_sort_title);
        ((TextView) root.findViewById(R.id.onboarding_page_subtitle)).setText(R.string.meta_onboard_sort_sub);
        LinearLayout container = root.findViewById(R.id.onboarding_options_container);
        container.removeAllViews();

        SortType[] all = SortType.values();
        List<OptionCardViews> cards = new ArrayList<>(all.length);
        for (SortType sort : all) {
            OptionCardViews card = buildSelectableCard(container, getString(sort.getNameId()), null, null);
            cards.add(card);
            card.root.setOnClickListener(v -> {
                selectedSort = sort;
                Global.updateDefaultSortType(this, sort);
                for (int i = 0; i < all.length; i++) {
                    styleSelectableCard(cards.get(i), all[i] == selectedSort, true);
                }
            });
            styleSelectableCard(card, sort == selectedSort, false);
        }
    }


    private void setupLanguagePage(@NonNull View root) {
        ((TextView) root.findViewById(R.id.onboarding_page_title)).setText(R.string.meta_onboard_lang_title);
        ((TextView) root.findViewById(R.id.onboarding_page_subtitle)).setText(R.string.meta_onboard_lang_sub);
        LinearLayout container = root.findViewById(R.id.onboarding_options_container);
        container.removeAllViews();

        Language[] langs = new Language[]{Language.ALL, Language.ENGLISH, Language.JAPANESE, Language.CHINESE};
        int[] labels = new int[]{
            R.string.all_languages,
            R.string.only_english,
            R.string.only_japanese,
            R.string.only_chinese
        };
        int[] flagRes = new int[]{0, R.drawable.ic_flag_gb, R.drawable.ic_flag_jp, R.drawable.ic_flag_cn};

        List<OptionCardViews> cards = new ArrayList<>(langs.length);
        for (int i = 0; i < langs.length; i++) {
            final Language lang = langs[i];
            View leading = buildLanguageLeadingView(flagRes[i]);
            OptionCardViews card = buildSelectableCard(container, getString(labels[i]), null, leading);
            cards.add(card);
            card.root.setOnClickListener(v -> {
                selectedLanguage = lang;
                Global.updateOnlyLanguage(this, lang);
                for (int j = 0; j < langs.length; j++) {
                    styleSelectableCard(cards.get(j), langs[j] == selectedLanguage, true);
                }
            });
            styleSelectableCard(card, lang == selectedLanguage, false);
        }
    }

    @NonNull
    private View buildLanguageLeadingView(@DrawableRes int flagDrawable) {
        if (flagDrawable != 0) {
            ImageView flag = new ImageView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ThemeHelper.dp(this, 28), ThemeHelper.dp(this, 19));
            lp.setMarginEnd(ThemeHelper.dp(this, 12));
            flag.setLayoutParams(lp);
            flag.setScaleType(ImageView.ScaleType.FIT_XY);
            flag.setImageResource(flagDrawable);
            return flag;
        }
        ImageView globe = new ImageView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ThemeHelper.dp(this, 24), ThemeHelper.dp(this, 24));
        lp.setMarginEnd(ThemeHelper.dp(this, 14));
        globe.setLayoutParams(lp);
        globe.setImageResource(R.drawable.ic_world);
        globe.setColorFilter(ThemeHelper.resolveColor(this, R.attr.metaIcon, Color.GRAY));
        return globe;
    }


    private void setupTagsPage(@NonNull View root) {
        tagRootContainer = root.findViewById(R.id.onboarding_tags_root);
        tagChipGroup = root.findViewById(R.id.onboarding_tag_chips);
        tagSummaryView = root.findViewById(R.id.onboarding_tag_summary);
        EditText searchInput = root.findViewById(R.id.onboarding_tag_search);
        ImageButton clearBtn = root.findViewById(R.id.onboarding_tag_clear);

        clearBtn.setOnClickListener(v -> searchInput.setText(""));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                currentTagQuery = s == null ? "" : s.toString().trim();
                clearBtn.setVisibility(currentTagQuery.isEmpty() ? View.GONE : View.VISIBLE);
                if (pendingTagSearch != null) mainHandler.removeCallbacks(pendingTagSearch);
                pendingTagSearch = () -> loadTagsInBackground(currentTagQuery);
                mainHandler.postDelayed(pendingTagSearch, 180L);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        loadTagsInBackground("");
    }

    private void loadTagsInBackground(@NonNull String query) {
        dbExecutor.execute(() -> {
            List<Tag> result = new ArrayList<>();
            try {
                if (query.isEmpty()) {
                    List<Tag> filtered = Queries.TagTable.getAllFiltered();
                    Map<Integer, Tag> merged = new LinkedHashMap<>();
                    for (Tag t : filtered) merged.put(t.getId(), t);
                    for (Tag starter : OnboardingDefaults.createStarterTags()) {
                        if (!merged.containsKey(starter.getId())) {
                            TagStatus persisted = Queries.TagTable.getStatus(starter);
                            if (persisted != null) starter.setStatus(persisted);
                            merged.put(starter.getId(), starter);
                        }
                    }
                    result.addAll(merged.values());
                } else {
                    List<Tag> dbMatches = Queries.TagTable.search(query, TagType.TAG);
                    if (!dbMatches.isEmpty()) {
                        int cap = Math.min(dbMatches.size(), 40);
                        for (int i = 0; i < cap; i++) result.add(dbMatches.get(i));
                    } else {
                        String lower = query.toLowerCase(Locale.US);
                        for (Tag starter : OnboardingDefaults.createStarterTags()) {
                            if (starter.getName().toLowerCase(Locale.US).contains(lower)) {
                                TagStatus persisted = Queries.TagTable.getStatus(starter);
                                if (persisted != null) starter.setStatus(persisted);
                                result.add(starter);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                if (result.isEmpty()) result.addAll(OnboardingDefaults.createStarterTags());
            }

            int included = 0;
            int avoided = 0;
            try {
                included = Queries.TagTable.getAllStatus(TagStatus.ACCEPTED).size();
                avoided = Queries.TagTable.getAllStatus(TagStatus.AVOIDED).size();
            } catch (Exception ignored) {
            }
            final int incCount = included;
            final int avCount = avoided;

            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || tagChipGroup == null) return;
                renderTagChips(result, incCount, avCount);
            });
        });
    }

    private void renderTagChips(@NonNull List<Tag> tags, int included, int avoided) {
        if (tagChipGroup == null) return;
        if (tagRootContainer != null && FluentMotion.animatorsEnabled()) {
            AutoTransition tr = new AutoTransition();
            tr.setDuration(150L);
            tr.setInterpolator(FLUENT_EASE);
            TransitionManager.beginDelayedTransition(tagRootContainer, tr);
        }
        displayedTags.clear();
        tagChipGroup.removeAllViews();
        for (Tag t : tags) {
            displayedTags.put(t.getId(), t);
            TextView chip = buildTriStateTagChip(t);
            tagChipGroup.addView(chip);
        }
        if (tagSummaryView != null) {
            tagSummaryView.setText(getString(R.string.meta_onboard_tags_summary, included, avoided));
        }
    }

    @NonNull
    private TextView buildTriStateTagChip(@NonNull Tag tag) {
        TextView tv = new TextView(this);
        int padH = ThemeHelper.dp(this, 11);
        int padV = ThemeHelper.dp(this, 6);
        tv.setPadding(padH, padV, padH, padV);
        tv.setTextSize(12.5f);
        tv.setClickable(true);
        tv.setFocusable(true);
        styleTriStateChip(tv, tag);
        FluentMotion.attachPressScale(tv, 0.95f);

        tv.setOnClickListener(v -> dbExecutor.execute(() -> {
            try {
                TagV2.updateStatus(tag);
            } catch (Exception ignored) {
                TagStatus cur = tag.getStatus();
                tag.setStatus(cur == TagStatus.DEFAULT ? TagStatus.ACCEPTED
                    : (cur == TagStatus.ACCEPTED ? TagStatus.AVOIDED : TagStatus.DEFAULT));
            }
            int inc = 0;
            int av = 0;
            try {
                inc = Queries.TagTable.getAllStatus(TagStatus.ACCEPTED).size();
                av = Queries.TagTable.getAllStatus(TagStatus.AVOIDED).size();
            } catch (Exception ignored) {
            }
            final int incCount = inc;
            final int avCount = av;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                styleTriStateChip(tv, tag);
                if (tagSummaryView != null) {
                    tagSummaryView.setText(getString(R.string.meta_onboard_tags_summary, incCount, avCount));
                }
            });
        }));
        return tv;
    }

    private void styleTriStateChip(@NonNull TextView tv, @NonNull Tag tag) {
        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        int danger = ThemeHelper.resolveColor(this, R.attr.metaDanger, getColor(R.color.meta_danger));
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int textPrimary = ThemeHelper.resolveColor(this, R.attr.metaTextPrimary, getColor(R.color.meta_text_primary));
        boolean dark = ThemeHelper.isDarkThemeActive(this);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(ThemeHelper.dp(this, 10));
        int strokePx = Math.max(1, ThemeHelper.dp(this, 1));

        TagStatus st = tag.getStatus();
        if (st == TagStatus.ACCEPTED) {
            tv.setText("+ " + tag.getName());
            tv.setTextColor(accent);
            tv.setTypeface(null, Typeface.BOLD);
            tv.setPaintFlags(tv.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
            bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 44 : 30));
            bg.setStroke(strokePx, ColorUtils.setAlphaComponent(accent, dark ? 140 : 110));
        } else if (st == TagStatus.AVOIDED) {
            tv.setText("− " + tag.getName());
            tv.setTextColor(danger);
            tv.setTypeface(null, Typeface.BOLD);
            tv.setPaintFlags(tv.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            bg.setColor(ColorUtils.setAlphaComponent(danger, dark ? 44 : 28));
            bg.setStroke(strokePx, ColorUtils.setAlphaComponent(danger, dark ? 140 : 110));
        } else {
            tv.setText(tag.getName());
            tv.setTextColor(textPrimary);
            tv.setTypeface(null, Typeface.NORMAL);
            tv.setPaintFlags(tv.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
            bg.setColor(surface);
            bg.setStroke(strokePx, border);
        }
        tv.setBackground(bg);
    }


    private void setupGridDensityPage(@NonNull View root) {
        ((TextView) root.findViewById(R.id.onboarding_page_title)).setText(R.string.meta_onboard_grid_title);
        ((TextView) root.findViewById(R.id.onboarding_page_subtitle)).setText(R.string.meta_onboard_grid_sub);
        LinearLayout container = root.findViewById(R.id.onboarding_options_container);
        container.removeAllViews();

        int[] titles = new int[]{
            R.string.meta_onboard_grid_1,
            R.string.meta_onboard_grid_2,
            R.string.meta_onboard_grid_3,
            R.string.meta_onboard_grid_4
        };
        int[] subs = new int[]{
            R.string.meta_onboard_grid_1_sub,
            R.string.meta_onboard_grid_2_sub,
            R.string.meta_onboard_grid_3_sub,
            R.string.meta_onboard_grid_4_sub
        };

        List<OptionCardViews> cards = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            final int cols = i + 1;
            View miniGrid = buildMiniGridSchematic(cols);
            OptionCardViews card = buildSelectableCard(container, getString(titles[i]), getString(subs[i]), miniGrid);
            cards.add(card);
            card.root.setOnClickListener(v -> {
                selectedColumns = cols;
                Global.updateColumnCount(this, cols);
                for (int j = 0; j < 4; j++) {
                    styleSelectableCard(cards.get(j), (j + 1) == selectedColumns, true);
                }
            });
            styleSelectableCard(card, cols == selectedColumns, false);
        }
    }

    @NonNull
    private View buildMiniGridSchematic(int columns) {
        LinearLayout box = new LinearLayout(this);
        int size = ThemeHelper.dp(this, 36);
        LinearLayout.LayoutParams outerLp = new LinearLayout.LayoutParams(size, size);
        outerLp.setMarginEnd(ThemeHelper.dp(this, 12));
        box.setLayoutParams(outerLp);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        int pad = ThemeHelper.dp(this, 4);
        box.setPadding(pad, pad, pad, pad);

        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setCornerRadius(ThemeHelper.dp(this, 8));
        boxBg.setColor(ThemeHelper.resolveColor(this, R.attr.metaSunken, getColor(R.color.meta_sunken)));
        boxBg.setStroke(1, ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border)));
        box.setBackground(boxBg);

        int barColor = ThemeHelper.resolveColor(this, R.attr.metaIconMuted, Color.GRAY);
        int gap = ThemeHelper.dp(this, 2);
        for (int c = 0; c < columns; c++) {
            View col = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            if (c < columns - 1) lp.setMarginEnd(gap);
            col.setLayoutParams(lp);
            GradientDrawable cell = new GradientDrawable();
            cell.setCornerRadius(ThemeHelper.dp(this, 2));
            cell.setColor(ColorUtils.setAlphaComponent(barColor, 180));
            col.setBackground(cell);
            box.addView(col);
        }
        return box;
    }


    private void setupReaderPage(@NonNull View root) {
        ViewGroup containerRoot = root.findViewById(R.id.onboarding_reader_container);
        LinearLayout modesContainer = root.findViewById(R.id.onboarding_reader_modes);
        LinearLayout directionSection = root.findViewById(R.id.onboarding_direction_section);
        LinearLayout directionRow = root.findViewById(R.id.onboarding_direction_row);

        modesContainer.removeAllViews();
        directionRow.removeAllViews();

        int[] modeIds = new int[]{
            OnboardingDefaults.SCROLL_MODE_PAGED,
            OnboardingDefaults.SCROLL_MODE_VERTICAL,
            OnboardingDefaults.SCROLL_MODE_WEBTOON
        };
        int[] modeTitles = new int[]{
            R.string.meta_reading_mode_paged,
            R.string.meta_reading_mode_vertical,
            R.string.meta_reading_mode_webtoon
        };
        int[] modeDescs = new int[]{
            R.string.meta_reading_mode_paged_desc,
            R.string.meta_reading_mode_vertical_desc,
            R.string.meta_reading_mode_webtoon_desc
        };

        List<OptionCardViews> modeCards = new ArrayList<>(3);
        for (int i = 0; i < modeIds.length; i++) {
            final int mode = modeIds[i];
            OptionCardViews card = buildSelectableCard(
                modesContainer, getString(modeTitles[i]), getString(modeDescs[i]), null);
            modeCards.add(card);
            card.root.setOnClickListener(v -> {
                if (selectedScrollMode == mode) return;
                selectedScrollMode = mode;
                Global.updateZoomScrollType(this, mode);
                for (int j = 0; j < modeIds.length; j++) {
                    styleSelectableCard(modeCards.get(j), modeIds[j] == selectedScrollMode, true);
                }
                updateDirectionSectionVisibility(containerRoot, directionSection, true);
            });
            styleSelectableCard(card, mode == selectedScrollMode, false);
        }

        OptionCardViews ltrCard = buildCompactDirectionCard(directionRow, getString(R.string.meta_onboard_ltr), getString(R.string.meta_onboard_ltr_sub), true);
        OptionCardViews rtlCard = buildCompactDirectionCard(directionRow, getString(R.string.meta_onboard_rtl), getString(R.string.meta_onboard_rtl_sub), false);

        ltrCard.root.setOnClickListener(v -> {
            selectedUseRtl = false;
            Global.updateUseRtl(this, false);
            styleSelectableCard(ltrCard, true, true);
            styleSelectableCard(rtlCard, false, true);
        });
        rtlCard.root.setOnClickListener(v -> {
            selectedUseRtl = true;
            Global.updateUseRtl(this, true);
            styleSelectableCard(ltrCard, false, true);
            styleSelectableCard(rtlCard, true, true);
        });
        styleSelectableCard(ltrCard, !selectedUseRtl, false);
        styleSelectableCard(rtlCard, selectedUseRtl, false);

        updateDirectionSectionVisibility(containerRoot, directionSection, false);
    }

    private void updateDirectionSectionVisibility(
        @NonNull ViewGroup transitionRoot,
        @NonNull View directionSection,
        boolean animate
    ) {
        boolean show = OnboardingDefaults.shouldShowDirectionSelector(selectedScrollMode);
        int targetVisibility = show ? View.VISIBLE : View.GONE;
        if (directionSection.getVisibility() == targetVisibility) return;

        if (animate && FluentMotion.animatorsEnabled()) {
            AutoTransition tr = new AutoTransition();
            tr.setDuration(220L);
            tr.setInterpolator(FLUENT_EASE);
            TransitionManager.beginDelayedTransition(transitionRoot, tr);
        }
        directionSection.setVisibility(targetVisibility);
    }

    private void setupSaveFolderPage(@NonNull View root) {
        ((TextView) root.findViewById(R.id.onboarding_page_title)).setText(R.string.meta_onboard_save_title);
        ((TextView) root.findViewById(R.id.onboarding_page_subtitle)).setText(R.string.meta_onboard_save_sub);
        LinearLayout container = root.findViewById(R.id.onboarding_options_container);
        container.removeAllViews();

        savePublicCard = buildSelectableCard(
            container,
            getString(R.string.meta_saved_image_public_recommended),
            getString(R.string.meta_saved_image_public_desc),
            buildSaveDestinationIcon(R.drawable.ic_save)
        );
        saveSafCard = buildSelectableCard(
            container,
            getString(R.string.meta_saved_image_saf_title),
            buildSafCardSubtitle(),
            buildSaveDestinationIcon(R.drawable.ic_folder)
        );
        savePrivateCard = buildSelectableCard(
            container,
            getString(R.string.meta_saved_image_private_title),
            getString(R.string.meta_saved_image_private_desc),
            buildSaveDestinationIcon(R.drawable.ic_meta_eye_off)
        );

        savePublicCard.root.setOnClickListener(v -> {
            selectedSaveDest = SavedImageConfig.Destination.PUBLIC_GALLERY;
            SavedImageConfig.setDestination(this, selectedSaveDest);
            refreshSaveFolderCards(true);
        });
        saveSafCard.root.setOnClickListener(v -> {
            if (safFolderLauncher != null) {
                safFolderLauncher.launch(SavedImageConfig.getTreeUri(this));
            }
        });
        savePrivateCard.root.setOnClickListener(v -> {
            selectedSaveDest = SavedImageConfig.Destination.APP_PRIVATE;
            SavedImageConfig.setDestination(this, selectedSaveDest);
            refreshSaveFolderCards(true);
        });

        refreshSaveFolderCards(false);
    }

    @NonNull
    private String buildSafCardSubtitle() {
        Uri existing = SavedImageConfig.getTreeUri(this);
        if (existing != null) {
            return getString(R.string.meta_saved_image_saf_selected, SavedImageConfig.getTreeLabel(this));
        }
        return getString(R.string.meta_saved_image_saf_desc);
    }

    private void refreshSaveFolderCards(boolean animate) {
        if (savePublicCard != null) {
            styleSelectableCard(savePublicCard, selectedSaveDest == SavedImageConfig.Destination.PUBLIC_GALLERY, animate);
        }
        if (saveSafCard != null) {
            if (saveSafCard.subtitle != null) {
                saveSafCard.subtitle.setText(buildSafCardSubtitle());
            }
            styleSelectableCard(saveSafCard, selectedSaveDest == SavedImageConfig.Destination.CUSTOM_SAF, animate);
        }
        if (savePrivateCard != null) {
            styleSelectableCard(savePrivateCard, selectedSaveDest == SavedImageConfig.Destination.APP_PRIVATE, animate);
        }
    }

    @NonNull
    private View buildSaveDestinationIcon(@DrawableRes int iconRes) {
        ImageView icon = new ImageView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ThemeHelper.dp(this, 24), ThemeHelper.dp(this, 24));
        lp.setMarginEnd(ThemeHelper.dp(this, 14));
        icon.setLayoutParams(lp);
        icon.setImageResource(iconRes);
        icon.setColorFilter(ThemeHelper.resolveColor(this, R.attr.metaIcon, Color.GRAY));
        return icon;
    }


    private static final class OptionCardViews {
        final LinearLayout root;
        final TextView title;
        @Nullable
        final TextView subtitle;
        final ImageView check;

        OptionCardViews(LinearLayout root, TextView title, @Nullable TextView subtitle, ImageView check) {
            this.root = root;
            this.title = title;
            this.subtitle = subtitle;
            this.check = check;
        }
    }

    @NonNull
    private OptionCardViews buildSelectableCard(
        @NonNull LinearLayout parent,
        @NonNull String titleText,
        @Nullable String subtitleText,
        @Nullable View leadingView
    ) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        int padH = ThemeHelper.dp(this, 14);
        int padV = ThemeHelper.dp(this, 13);
        card.setPadding(padH, padV, padH, padV);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = ThemeHelper.dp(this, 9);
        card.setLayoutParams(lp);

        if (leadingView != null) card.addView(leadingView);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(14.5f);
        title.setTextColor(ThemeHelper.resolveColor(this, R.attr.metaTextPrimary, Color.BLACK));
        textCol.addView(title);

        TextView sub = null;
        if (subtitleText != null) {
            sub = new TextView(this);
            sub.setText(subtitleText);
            sub.setTextSize(12f);
            sub.setTextColor(ThemeHelper.resolveColor(this, R.attr.metaTextMuted, Color.GRAY));
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = ThemeHelper.dp(this, 2);
            sub.setLayoutParams(subLp);
            textCol.addView(sub);
        }
        card.addView(textCol);

        ImageView check = new ImageView(this);
        int checkSize = ThemeHelper.dp(this, 20);
        LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(checkSize, checkSize);
        checkLp.setMarginStart(ThemeHelper.dp(this, 10));
        check.setLayoutParams(checkLp);
        check.setImageResource(R.drawable.ic_check);
        card.addView(check);

        FluentMotion.attachPressScale(card, 0.98f);
        parent.addView(card);
        return new OptionCardViews(card, title, sub, check);
    }

    @NonNull
    private OptionCardViews buildCompactDirectionCard(
        @NonNull LinearLayout row,
        @NonNull String titleText,
        @NonNull String subtitleText,
        boolean addEndGap
    ) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        int pad = ThemeHelper.dp(this, 12);
        card.setPadding(pad, pad, pad, pad);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (addEndGap) lp.setMarginEnd(ThemeHelper.dp(this, 9));
        card.setLayoutParams(lp);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(13.5f);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(title);

        ImageView check = new ImageView(this);
        int sz = ThemeHelper.dp(this, 18);
        check.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        check.setImageResource(R.drawable.ic_check);
        topRow.addView(check);
        card.addView(topRow);

        TextView sub = new TextView(this);
        sub.setText(subtitleText);
        sub.setTextSize(11.5f);
        sub.setTextColor(ThemeHelper.resolveColor(this, R.attr.metaTextMuted, Color.GRAY));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = ThemeHelper.dp(this, 3);
        sub.setLayoutParams(subLp);
        card.addView(sub);

        FluentMotion.attachPressScale(card, 0.97f);
        row.addView(card);
        return new OptionCardViews(card, title, sub, check);
    }

    private void styleSelectableCard(@NonNull OptionCardViews card, boolean selected, boolean animate) {
        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int textPrimary = ThemeHelper.resolveColor(this, R.attr.metaTextPrimary, getColor(R.color.meta_text_primary));
        boolean dark = ThemeHelper.isDarkThemeActive(this);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(ThemeHelper.dp(this, 13));
        if (selected) {
            bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 38 : 24));
            bg.setStroke(ThemeHelper.dp(this, 1.5f), ColorUtils.setAlphaComponent(accent, dark ? 165 : 140));
            card.title.setTextColor(accent);
            card.title.setTypeface(null, Typeface.BOLD);
            card.check.setColorFilter(accent);
            card.check.animate().cancel();
            if (animate && FluentMotion.animatorsEnabled()) {
                card.check.setVisibility(View.VISIBLE);
                card.check.setScaleX(0.6f);
                card.check.setScaleY(0.6f);
                card.check.setAlpha(0f);
                card.check.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160L).setInterpolator(FLUENT_EASE).start();
            } else {
                card.check.setVisibility(View.VISIBLE);
                card.check.setScaleX(1f);
                card.check.setScaleY(1f);
                card.check.setAlpha(1f);
            }
        } else {
            bg.setColor(surface);
            bg.setStroke(Math.max(1, ThemeHelper.dp(this, 1)), border);
            card.title.setTextColor(textPrimary);
            card.title.setTypeface(null, Typeface.NORMAL);
            card.check.animate().cancel();
            card.check.setVisibility(View.INVISIBLE);
            card.check.setAlpha(0f);
        }
        card.root.setBackground(bg);
    }


    private final class StepPagerAdapter extends RecyclerView.Adapter<StepPagerAdapter.StepHolder> {
        @Override
        public int getItemViewType(int position) {
            return position;
        }

        @NonNull
        @Override
        public StepHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            int layoutRes;
            switch (viewType) {
                case 0:
                    layoutRes = R.layout.item_onboarding_account;
                    break;
                case 3:
                    layoutRes = R.layout.item_onboarding_tags;
                    break;
                case 5:
                    layoutRes = R.layout.item_onboarding_reader;
                    break;
                default:
                    layoutRes = R.layout.item_onboarding_options;
                    break;
            }
            return new StepHolder(inflater.inflate(layoutRes, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull StepHolder holder, int position) {
            switch (position) {
                case 0:
                    setupAccountPage(holder.itemView);
                    break;
                case 1:
                    setupSortPage(holder.itemView);
                    break;
                case 2:
                    setupLanguagePage(holder.itemView);
                    break;
                case 3:
                    setupTagsPage(holder.itemView);
                    break;
                case 4:
                    setupGridDensityPage(holder.itemView);
                    break;
                case 5:
                    setupReaderPage(holder.itemView);
                    break;
                case 6:
                    setupSaveFolderPage(holder.itemView);
                    break;
            }
        }

        @Override
        public int getItemCount() {
            return TOTAL_STEPS;
        }

        final class StepHolder extends RecyclerView.ViewHolder {
            StepHolder(@NonNull View itemView) {
                super(itemView);
            }
        }
    }
}
