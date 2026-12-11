package com.maxwai.nclientv3;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.AppCompatAutoCompleteTextView;
import androidx.core.graphics.ColorUtils;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.maxwai.nclientv3.adapters.HistoryAdapter;
import com.maxwai.nclientv3.api.components.Ranges;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.SpecialTagIds;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.async.database.Queries;
import com.maxwai.nclientv3.components.activities.GeneralActivity;
import com.maxwai.nclientv3.components.widgets.ChipTag;
import com.maxwai.nclientv3.components.widgets.CustomLinearLayoutManager;
import com.maxwai.nclientv3.settings.DefaultDialogs;
import com.maxwai.nclientv3.settings.Global;
import com.maxwai.nclientv3.settings.Login;
import com.maxwai.nclientv3.utility.FluentMotion;
import com.maxwai.nclientv3.utility.LogUtility;
import com.maxwai.nclientv3.utility.ThemeHelper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class SearchActivity extends GeneralActivity {
    public static final int CUSTOM_ID_START = 100000000;
    public static final String EXTRA_INITIAL_QUERY = "com.meta.reader.SEARCH_INITIAL_QUERY";
    public static final String EXTRA_INITIAL_TAGS = "com.meta.reader.SEARCH_INITIAL_TAGS";
    public static final String EXTRA_INITIAL_RANGES = "com.meta.reader.SEARCH_INITIAL_RANGES";
    private static int customId = CUSTOM_ID_START;

    @NonNull
    public static Intent createRefineIntent(
        @NonNull Context context,
        @Nullable String query,
        @Nullable Collection<Tag> selectedTags,
        @Nullable Ranges ranges
    ) {
        Intent intent = new Intent(context, SearchActivity.class);
        if (query != null && !query.trim().isEmpty()) {
            intent.putExtra(EXTRA_INITIAL_QUERY, query.trim());
        }
        ArrayList<Tag> filtered = collectSelectedTags(selectedTags);
        if (!filtered.isEmpty()) {
            intent.putParcelableArrayListExtra(EXTRA_INITIAL_TAGS, filtered);
        }
        if (ranges != null && !ranges.isDefault()) {
            intent.putExtra(EXTRA_INITIAL_RANGES, ranges);
        }
        return intent;
    }

    public static int countActiveFilterCount(@Nullable Collection<Tag> candidates, @Nullable Ranges ranges) {
        int count = collectSelectedTags(candidates).size();
        if (ranges != null) {
            if (ranges.getFromPage() != Ranges.UNDEFINED || ranges.getToPage() != Ranges.UNDEFINED) count++;
            if (ranges.getFromDate() != Ranges.UNDEFINED || ranges.getToDate() != Ranges.UNDEFINED) count++;
        }
        return count;
    }

    private static final TagType[] ORDERED_CATEGORIES = new TagType[]{
        TagType.TAG,
        TagType.PARODY,
        TagType.CHARACTER,
        TagType.ARTIST,
        TagType.GROUP,
        TagType.LANGUAGE,
        TagType.CATEGORY
    };

    private final Ranges ranges = new Ranges();
    private final ArrayList<ChipTag> tags = new ArrayList<>();
    private final Map<TagType, TextView> categoryTabViews = new HashMap<>();
    private ChipGroup[] groups;

    private EditText searchInput;
    private ImageButton clearButton;
    private View filterToggleButton;
    private ImageView filterToggleIcon;
    private TextView filterBadge;
    private View recentContainer;
    private View recentHeader;
    private View advancedPanel;
    private View addTagTrigger;
    private TextView addTagLabel;
    private LinearLayout categoryTabsContainer;
    private MaterialButton applyButton;
    private Button fromPageBtn, toPageBtn, fromDateBtn, toDateBtn;

    private AppCompatAutoCompleteTextView autoComplete;
    private TagType activeCategory = TagType.TAG;
    private TagType loadedTag = null;
    private HistoryAdapter adapter;
    private boolean advanced = false;
    private boolean filterPanelOpen = false;
    private Ranges.TimeUnit temporaryUnit;
    private InputMethodManager inputMethodManager;
    private AlertDialog alertDialog;

    /**
     * Pure-logic tag collector for advanced search: retains BOTH ACCEPTED (include)
     * and AVOIDED (exclude) tags while filtering out DEFAULT/null entries.
     */
    @NonNull
    public static ArrayList<Tag> collectSelectedTags(@Nullable Collection<Tag> candidates) {
        ArrayList<Tag> selected = new ArrayList<>();
        if (candidates == null) return selected;
        for (Tag tag : candidates) {
            if (tag == null) continue;
            TagStatus status = tag.getStatus();
            if (status == TagStatus.ACCEPTED || status == TagStatus.AVOIDED) {
                selected.add(tag);
            }
        }
        return selected;
    }

    public void setQuery(String str, boolean submit) {
        runOnUiThread(() -> {
            searchInput.setText(str);
            searchInput.setSelection(searchInput.getText().length());
            if (submit) {
                submitSearch();
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);

        inputMethodManager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);

        searchInput = findViewById(R.id.meta_search_input);
        clearButton = findViewById(R.id.meta_search_clear);
        filterToggleButton = findViewById(R.id.meta_filter_toggle);
        filterToggleIcon = findViewById(R.id.meta_filter_toggle_icon);
        filterBadge = findViewById(R.id.meta_filter_badge);
        recentContainer = findViewById(R.id.meta_recent_container);
        recentHeader = findViewById(R.id.meta_recent_header);
        advancedPanel = findViewById(R.id.groups);
        addTagTrigger = findViewById(R.id.meta_add_tag_trigger);
        addTagLabel = findViewById(R.id.meta_add_tag_label);
        categoryTabsContainer = findViewById(R.id.meta_category_tabs);
        applyButton = findViewById(R.id.meta_search_apply);
        MaterialButton resetButton = findViewById(R.id.meta_search_reset);
        RecyclerView recyclerView = findViewById(R.id.recycler);

        findViewById(R.id.meta_search_back).setOnClickListener(v -> finish());

        groups = new ChipGroup[]{
            null,
            findViewById(R.id.parody_group),
            findViewById(R.id.character_group),
            findViewById(R.id.tag_group),
            findViewById(R.id.artist_group),
            findViewById(R.id.group_group),
            findViewById(R.id.language_group),
            findViewById(R.id.category_group),
        };

        autoComplete = (AppCompatAutoCompleteTextView) getLayoutInflater().inflate(
            R.layout.autocomplete_entry, findViewById(R.id.appbar), false);
        autoComplete.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                if (alertDialog != null) alertDialog.dismiss();
                createChip();
                return true;
            }
            return false;
        });

        adapter = new HistoryAdapter(this);
        adapter.setOnCountChanged(this::updateRecentHeaderVisibility);
        recyclerView.setLayoutManager(new CustomLinearLayoutManager(this));
        recyclerView.setAdapter(adapter);
        findViewById(R.id.meta_recent_clear_all).setOnClickListener(v -> adapter.clearAll());
        updateRecentHeaderVisibility();

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                clearButton.setVisibility(s != null && s.length() > 0 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                submitSearch();
                return true;
            }
            return false;
        });
        clearButton.setOnClickListener(v -> searchInput.setText(""));

        filterToggleButton.setOnClickListener(v -> setFilterPanelOpen(!filterPanelOpen));
        addTagTrigger.setOnClickListener(v -> loadTag(activeCategory));
        resetButton.setOnClickListener(v -> resetFilters());
        applyButton.setOnClickListener(v -> submitSearch());
        FluentMotion.attachPressScale(filterToggleButton, 0.94f);
        FluentMotion.attachPressScale(addTagTrigger, 0.97f);
        FluentMotion.attachPressScale(resetButton);
        FluentMotion.attachPressScale(applyButton);

        initRanges();
        buildCategoryTabs();
        populateGroup();
        applyInitialSearchState(getIntent());
        selectCategory(TagType.TAG);
        updateFilterIndicators();
        setFilterPanelOpen(false);

        searchInput.requestFocus();
    }

    @SuppressWarnings("deprecation")
    private void applyInitialSearchState(@Nullable Intent intent) {
        if (intent == null) return;
        String initialQuery = intent.getStringExtra(EXTRA_INITIAL_QUERY);
        if (initialQuery != null && !initialQuery.isEmpty()) {
            searchInput.setText(initialQuery);
            searchInput.setSelection(initialQuery.length());
        }

        ArrayList<Tag> initialTags;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            initialTags = intent.getParcelableArrayListExtra(EXTRA_INITIAL_TAGS, Tag.class);
        } else {
            initialTags = intent.getParcelableArrayListExtra(EXTRA_INITIAL_TAGS);
        }
        if (initialTags != null && !initialTags.isEmpty()) {
            for (Tag incoming : initialTags) {
                if (incoming == null) continue;
                TagStatus targetStatus = incoming.getStatus();
                if (targetStatus != TagStatus.ACCEPTED && targetStatus != TagStatus.AVOIDED) continue;
                boolean matched = false;
                for (ChipTag ct : tags) {
                    if (ct.getTag().getName().equalsIgnoreCase(incoming.getName())
                        && ct.getTag().getType() == incoming.getType()) {
                        ct.changeStatus(targetStatus);
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    Tag copy = new Tag(incoming.getName(), incoming.getCount(), incoming.getId(), incoming.getType(), targetStatus);
                    addChipTag(copy, true, true);
                }
                advanced = true;
            }
        }

        Ranges initialRanges;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            initialRanges = intent.getParcelableExtra(EXTRA_INITIAL_RANGES, Ranges.class);
        } else {
            initialRanges = intent.getParcelableExtra(EXTRA_INITIAL_RANGES);
        }
        if (initialRanges != null && !initialRanges.isDefault()) {
            ranges.setFromPage(initialRanges.getFromPage());
            ranges.setToPage(initialRanges.getToPage());
            ranges.setFromDate(initialRanges.getFromDate());
            ranges.setToDate(initialRanges.getToDate());
            ranges.setFromDateUnit(initialRanges.getFromDateUnit());
            ranges.setToDateUnit(initialRanges.getToDateUnit());
            if (fromPageBtn != null && ranges.getFromPage() != Ranges.UNDEFINED) {
                fromPageBtn.setText(String.format(Locale.US, "%d", ranges.getFromPage()));
            }
            if (toPageBtn != null && ranges.getToPage() != Ranges.UNDEFINED) {
                toPageBtn.setText(String.format(Locale.US, "%d", ranges.getToPage()));
            }
            if (fromDateBtn != null && ranges.getFromDate() != Ranges.UNDEFINED && ranges.getFromDateUnit() != null) {
                fromDateBtn.setText(String.format(Locale.US, "%d %c", ranges.getFromDate(), Character.toUpperCase(ranges.getFromDateUnit().getVal())));
            }
            if (toDateBtn != null && ranges.getToDate() != Ranges.UNDEFINED && ranges.getToDateUnit() != null) {
                toDateBtn.setText(String.format(Locale.US, "%d %c", ranges.getToDate(), Character.toUpperCase(ranges.getToDateUnit().getVal())));
            }
            advanced = true;
        }
    }

    private void updateRecentHeaderVisibility() {
        if (recentHeader != null) {
            recentHeader.setVisibility(adapter != null && adapter.getItemCount() > 0 ? View.VISIBLE : View.GONE);
        }
    }

    private void setFilterPanelOpen(boolean open) {
        if (this.filterPanelOpen != open && FluentMotion.animatorsEnabled() && advancedPanel.getParent() instanceof ViewGroup) {
            AutoTransition t = new AutoTransition();
            t.setDuration(160L);
            t.setInterpolator(new FastOutSlowInInterpolator());
            TransitionManager.beginDelayedTransition((ViewGroup) advancedPanel.getParent(), t);
        }
        this.filterPanelOpen = open;
        advancedPanel.setVisibility(open ? View.VISIBLE : View.GONE);
        recentContainer.setVisibility(open ? View.GONE : View.VISIBLE);
        filterToggleIcon.setImageResource(open ? R.drawable.ic_close : R.drawable.ic_add);

        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        int surface = ThemeHelper.resolveColor(this, R.attr.metaSurface, getColor(R.color.meta_surface));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int iconColor = ThemeHelper.resolveColor(this, R.attr.metaIcon, getColor(R.color.meta_icon));
        boolean dark = ThemeHelper.isDarkThemeActive(this);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(ThemeHelper.dp(this, 12));
        if (open) {
            bg.setColor(ColorUtils.setAlphaComponent(accent, dark ? 44 : 30));
            bg.setStroke(ThemeHelper.dp(this, 1), ColorUtils.setAlphaComponent(accent, dark ? 130 : 100));
            filterToggleIcon.setColorFilter(accent);
        } else {
            bg.setColor(surface);
            bg.setStroke(ThemeHelper.dp(this, 1), border);
            filterToggleIcon.setColorFilter(iconColor);
        }
        filterToggleButton.setBackground(bg);

        if (open && inputMethodManager != null) {
            inputMethodManager.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
    }

    private void buildCategoryTabs() {
        categoryTabsContainer.removeAllViews();
        categoryTabViews.clear();
        int padH = ThemeHelper.dp(this, 11);
        int height = ThemeHelper.dp(this, 30);
        int gap = ThemeHelper.dp(this, 6);

        for (int i = 0; i < ORDERED_CATEGORIES.length; i++) {
            final TagType type = ORDERED_CATEGORIES[i];
            TextView tab = new TextView(this);
            tab.setTextSize(11.8f);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(padH, 0, padH, 0);
            tab.setSingleLine(true);
            tab.setClickable(true);
            tab.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, height);
            if (i < ORDERED_CATEGORIES.length - 1) lp.setMarginEnd(gap);
            tab.setLayoutParams(lp);
            FluentMotion.attachPressScale(tab, 0.95f);
            tab.setOnClickListener(v -> selectCategory(type));
            categoryTabsContainer.addView(tab);
            categoryTabViews.put(type, tab);
        }
    }

    private void selectCategory(@NonNull TagType category) {
        if (this.activeCategory != category && FluentMotion.animatorsEnabled() && advancedPanel instanceof ViewGroup) {
            AutoTransition t = new AutoTransition();
            t.setDuration(140L);
            t.setInterpolator(new FastOutSlowInInterpolator());
            TransitionManager.beginDelayedTransition((ViewGroup) advancedPanel, t);
        }
        this.activeCategory = category;
        for (TagType type : ORDERED_CATEGORIES) {
            ChipGroup cg = getGroup(type);
            if (cg != null) {
                cg.setVisibility(type == category ? View.VISIBLE : View.GONE);
            }
        }
        boolean canAddCustom = category != TagType.LANGUAGE && category != TagType.CATEGORY;
        addTagTrigger.setVisibility(canAddCustom ? View.VISIBLE : View.GONE);
        if (canAddCustom && addTagLabel != null) {
            addTagLabel.setText(getString(R.string.meta_search_tag_lookup_hint) + " (" + categoryLabel(category) + ")");
        }
        updateCategoryTabStyles();
    }

    private void updateCategoryTabStyles() {
        int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
        int sunken = ThemeHelper.resolveColor(this, R.attr.metaSunken, getColor(R.color.meta_sunken));
        int surfaceElev = ThemeHelper.resolveColor(this, R.attr.metaSurfaceElevated, getColor(R.color.meta_surface_elevated));
        int border = ThemeHelper.resolveColor(this, R.attr.metaBorder, getColor(R.color.meta_border));
        int textSec = ThemeHelper.resolveColor(this, R.attr.metaTextSecondary, getColor(R.color.meta_text_secondary));
        boolean dark = ThemeHelper.isDarkThemeActive(this);

        for (TagType type : ORDERED_CATEGORIES) {
            TextView tab = categoryTabViews.get(type);
            if (tab == null) continue;
            int activeCount = countActiveInCategory(type);
            String label = categoryLabel(type);
            tab.setText(activeCount > 0 ? label + " (" + activeCount + ")" : label);

            boolean selected = type == activeCategory;
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(ThemeHelper.dp(this, 9));
            if (selected) {
                bg.setColor(surfaceElev);
                bg.setStroke(ThemeHelper.dp(this, 1), ColorUtils.setAlphaComponent(accent, dark ? 140 : 110));
                tab.setTextColor(accent);
                tab.setTypeface(null, Typeface.BOLD);
            } else {
                bg.setColor(sunken);
                bg.setStroke(ThemeHelper.dp(this, 1), border);
                tab.setTextColor(activeCount > 0 ? accent : textSec);
                tab.setTypeface(null, activeCount > 0 ? Typeface.BOLD : Typeface.NORMAL);
            }
            tab.setBackground(bg);
        }
    }

    private String categoryLabel(@NonNull TagType type) {
        if (type.equals(TagType.TAG)) return getString(R.string.tags);
        if (type.equals(TagType.PARODY)) return getString(R.string.parodies);
        if (type.equals(TagType.CHARACTER)) return getString(R.string.characters);
        if (type.equals(TagType.ARTIST)) return getString(R.string.artists);
        if (type.equals(TagType.GROUP)) return getString(R.string.groups);
        if (type.equals(TagType.LANGUAGE)) return getString(R.string.languages);
        if (type.equals(TagType.CATEGORY)) return getString(R.string.categories);
        return type.getSingle();
    }

    private int countActiveInCategory(TagType type) {
        int count = 0;
        for (ChipTag ct : tags) {
            Tag t = ct.getTag();
            if (t.getType() == type && (t.getStatus() == TagStatus.ACCEPTED || t.getStatus() == TagStatus.AVOIDED)) {
                count++;
            }
        }
        return count;
    }

    private int countActiveFilters() {
        int count = 0;
        for (ChipTag ct : tags) {
            TagStatus st = ct.getTag().getStatus();
            if (st == TagStatus.ACCEPTED || st == TagStatus.AVOIDED) count++;
        }
        if (ranges.getFromPage() != Ranges.UNDEFINED || ranges.getToPage() != Ranges.UNDEFINED) count++;
        if (ranges.getFromDate() != Ranges.UNDEFINED || ranges.getToDate() != Ranges.UNDEFINED) count++;
        return count;
    }

    private void updateFilterIndicators() {
        int count = countActiveFilters();
        if (count > 0) {
            filterBadge.setVisibility(View.VISIBLE);
            filterBadge.setText(String.valueOf(count));
            int accent = ThemeHelper.resolveColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary));
            int onAccent = ThemeHelper.resolveColor(this, com.google.android.material.R.attr.colorOnPrimary, getColor(R.color.meta_on_primary));
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setShape(GradientDrawable.RECTANGLE);
            badgeBg.setCornerRadius(ThemeHelper.dp(this, 10));
            badgeBg.setColor(accent);
            filterBadge.setBackground(badgeBg);
            filterBadge.setTextColor(onAccent);
            applyButton.setText(getString(R.string.meta_search_apply_count, count));
        } else {
            filterBadge.setVisibility(View.GONE);
            applyButton.setText(R.string.meta_search_apply);
        }
        updateCategoryTabStyles();
    }

    private void resetFilters() {
        for (ChipTag ct : tags) {
            ct.changeStatus(TagStatus.DEFAULT);
        }
        ranges.setFromPage(Ranges.UNDEFINED);
        ranges.setToPage(Ranges.UNDEFINED);
        ranges.setFromDate(Ranges.UNDEFINED);
        ranges.setToDate(Ranges.UNDEFINED);
        ranges.setFromDateUnit(Ranges.UNDEFINED_DATE);
        ranges.setToDateUnit(Ranges.UNDEFINED_DATE);
        if (fromPageBtn != null) fromPageBtn.setText("");
        if (toPageBtn != null) toPageBtn.setText("");
        if (fromDateBtn != null) fromDateBtn.setText("");
        if (toDateBtn != null) toDateBtn.setText("");
        advanced = false;
        updateFilterIndicators();
    }

    private void submitSearch() {
        String query = searchInput.getText() == null ? "" : searchInput.getText().toString().trim();
        ArrayList<Tag> rawTags = new ArrayList<>(tags.size());
        for (ChipTag ct : tags) rawTags.add(ct.getTag());
        ArrayList<Tag> selectedTags = collectSelectedTags(rawTags);
        boolean hasFilters = advanced || !selectedTags.isEmpty() || !ranges.isDefault();

        if (query.isEmpty() && !hasFilters) return;
        if (!query.isEmpty()) adapter.addHistory(query);

        final Intent i = new Intent(SearchActivity.this, MainActivity.class);
        i.putExtra(getPackageName() + ".SEARCHMODE", true);
        i.putExtra(getPackageName() + ".QUERY", query);
        i.putExtra(getPackageName() + ".ADVANCED", hasFilters);
        if (hasFilters) {
            i.putParcelableArrayListExtra(getPackageName() + ".TAGS", selectedTags);
            i.putExtra(getPackageName() + ".RANGES", ranges);
        }
        startActivity(i);
        FluentMotion.applyChildOpenTransition(this);
        finish();
    }

    private void createPageBuilder(int title, int min, int max, int actual, DefaultDialogs.DialogResults results) {
        min = Math.max(1, min);
        actual = Math.max(actual, min);
        DefaultDialogs.pageChangerDialog(new DefaultDialogs.Builder(this)
            .setTitle(title)
            .setMax(max)
            .setMin(min)
            .setDrawable(R.drawable.ic_search)
            .setActual(actual)
            .setYesbtn(R.string.ok)
            .setNobtn(R.string.cancel)
            .setMaybebtn(R.string.reset)
            .setDialogs(results));
    }

    private void initRanges() {
        LinearLayout pageRangeLayout = findViewById(R.id.page_range);
        LinearLayout uploadRangeLayout = findViewById(R.id.upload_range);
        ((TextView) pageRangeLayout.findViewById(R.id.title)).setText(R.string.page_range);
        ((TextView) uploadRangeLayout.findViewById(R.id.title)).setText(R.string.upload_time);
        fromPageBtn = pageRangeLayout.findViewById(R.id.fromButton);
        toPageBtn = pageRangeLayout.findViewById(R.id.toButton);
        fromDateBtn = uploadRangeLayout.findViewById(R.id.fromButton);
        toDateBtn = uploadRangeLayout.findViewById(R.id.toButton);

        fromPageBtn.setOnClickListener(v -> createPageBuilder(R.string.from_page, 0, 2000, ranges.getFromPage(), new DefaultDialogs.CustomDialogResults() {
            @Override
            public void positive(int actual) {
                ranges.setFromPage(actual);
                fromPageBtn.setText(String.format(Locale.US, "%d", actual));
                if (ranges.getToPage() != Ranges.UNDEFINED && ranges.getFromPage() > ranges.getToPage()) {
                    ranges.setToPage(Ranges.UNDEFINED);
                    toPageBtn.setText("");
                }
                advanced = true;
                updateFilterIndicators();
            }

            @Override
            public void neutral() {
                ranges.setFromPage(Ranges.UNDEFINED);
                fromPageBtn.setText("");
                updateFilterIndicators();
            }
        }));

        toPageBtn.setOnClickListener(v -> createPageBuilder(R.string.to_page, Math.max(1, ranges.getFromPage()), 2000, ranges.getToPage(), new DefaultDialogs.CustomDialogResults() {
            @Override
            public void positive(int actual) {
                ranges.setToPage(actual);
                toPageBtn.setText(String.format(Locale.US, "%d", actual));
                advanced = true;
                updateFilterIndicators();
            }

            @Override
            public void neutral() {
                ranges.setToPage(Ranges.UNDEFINED);
                toPageBtn.setText("");
                updateFilterIndicators();
            }
        }));

        fromDateBtn.setOnClickListener(v -> showUnitDialog(fromDateBtn, true));
        toDateBtn.setOnClickListener(v -> showUnitDialog(toDateBtn, false));
    }

    private void showUnitDialog(Button button, boolean from) {
        int i = 0;
        String[] strings = new String[Ranges.TimeUnit.values().length];
        for (Ranges.TimeUnit unit : Ranges.TimeUnit.values())
            strings[i++] = getString(unit.getString());

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle(R.string.choose_unit);
        builder.setIcon(R.drawable.ic_search);
        builder.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, strings), (dialog, which) -> {
            temporaryUnit = Ranges.TimeUnit.values()[which];
            createPageBuilder(from ? R.string.from_time : R.string.to_time, 1, temporaryUnit == Ranges.TimeUnit.YEAR ? 10 : 100, 1, new DefaultDialogs.CustomDialogResults() {
                @Override
                public void positive(int actual) {
                    if (from) {
                        ranges.setFromDateUnit(temporaryUnit);
                        ranges.setFromDate(actual);
                    } else {
                        ranges.setToDateUnit(temporaryUnit);
                        ranges.setToDate(actual);
                    }
                    button.setText(String.format(Locale.US, "%d %c", actual, Character.toUpperCase(temporaryUnit.getVal())));
                    advanced = true;
                    updateFilterIndicators();
                }

                @Override
                public void neutral() {
                    if (from) {
                        ranges.setFromDateUnit(Ranges.UNDEFINED_DATE);
                        ranges.setFromDate(Ranges.UNDEFINED);
                    } else {
                        ranges.setToDateUnit(Ranges.UNDEFINED_DATE);
                        ranges.setToDate(Ranges.UNDEFINED);
                    }
                    button.setText("");
                    updateFilterIndicators();
                }
            });
        });
        builder.setNeutralButton(R.string.reset, (dialog, which) -> {
            if (from) {
                ranges.setFromDateUnit(Ranges.UNDEFINED_DATE);
                ranges.setFromDate(Ranges.UNDEFINED);
            } else {
                ranges.setToDateUnit(Ranges.UNDEFINED_DATE);
                ranges.setToDate(Ranges.UNDEFINED);
            }
            button.setText("");
            updateFilterIndicators();
        });
        builder.show();
    }

    private void populateGroup() {
        for (TagType type : new TagType[]{TagType.TAG, TagType.PARODY, TagType.CHARACTER, TagType.ARTIST, TagType.GROUP}) {
            for (Tag t : Queries.TagTable.getTopTags(type, Global.getFavoriteLimit(this)))
                addChipTag(t, true, true);
        }
        for (Tag t : Queries.TagTable.getAllFiltered())
            if (!tagAlreadyExist(t)) addChipTag(t, true, true);
        for (Tag t : Queries.TagTable.getTrueAllType(TagType.CATEGORY))
            addChipTag(t, false, false);
        for (Tag t : Queries.TagTable.getTrueAllType(TagType.LANGUAGE)) {
            if (t.getId() == SpecialTagIds.LANGUAGE_ENGLISH && Global.getOnlyLanguage() == Language.ENGLISH)
                t.setStatus(TagStatus.ACCEPTED);
            else if (t.getId() == SpecialTagIds.LANGUAGE_JAPANESE && Global.getOnlyLanguage() == Language.JAPANESE)
                t.setStatus(TagStatus.ACCEPTED);
            else if (t.getId() == SpecialTagIds.LANGUAGE_CHINESE && Global.getOnlyLanguage() == Language.CHINESE)
                t.setStatus(TagStatus.ACCEPTED);
            addChipTag(t, false, false);
        }
        if (Login.useAccountTag()) {
            for (Tag t : Queries.TagTable.getAllOnlineBlacklisted())
                if (!tagAlreadyExist(t)) addChipTag(t, true, true);
        }
    }

    private boolean tagAlreadyExist(Tag tag) {
        for (ChipTag t : tags) {
            if (t.getTag().getName().equals(tag.getName()) && t.getTag().getType() == tag.getType()) {
                return true;
            }
        }
        return false;
    }

    private void addChipTag(Tag t, boolean close, boolean canBeAvoided) {
        ChipGroup cg = getGroup(t.getType());
        if (cg == null) return;
        ChipTag c = (ChipTag) getLayoutInflater().inflate(R.layout.chip_layout_entry, cg, false);
        c.init(t, close, canBeAvoided);
        c.setOnCloseIconClickListener(v -> {
            cg.removeView(c);
            tags.remove(c);
            advanced = true;
            updateFilterIndicators();
        });
        c.setOnClickListener(v -> {
            c.updateStatus();
            advanced = true;
            updateFilterIndicators();
        });
        cg.addView(c);
        tags.add(c);
    }

    private void loadDropdown(TagType type) {
        List<Tag> allTags = Queries.TagTable.getAllTagOfType(type);
        String[] tagNames = new String[allTags.size()];
        int i = 0;
        for (Tag t : allTags) tagNames[i++] = t.getName();
        autoComplete.setAdapter(new ArrayAdapter<>(SearchActivity.this, android.R.layout.simple_dropdown_item_1line, tagNames));
        loadedTag = type;
    }

    private void loadTag(TagType type) {
        if (type != loadedTag) loadDropdown(type);
        addDialog();
        autoComplete.requestFocus();
        if (inputMethodManager != null) {
            inputMethodManager.showSoftInput(autoComplete, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private ChipGroup getGroup(TagType type) {
        return groups[type.getId()];
    }

    private void addDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        if (autoComplete.getParent() != null) {
            ((ViewGroup) autoComplete.getParent()).removeView(autoComplete);
        }
        builder.setView(autoComplete);
        autoComplete.setText("");
        builder.setPositiveButton(R.string.ok, (dialog, which) -> createChip());
        builder.setCancelable(true).setNegativeButton(R.string.cancel, null);
        builder.setTitle(R.string.insert_tag_name);
        alertDialog = builder.show();
    }

    private void createChip() {
        String name = autoComplete.getText().toString().trim().toLowerCase(Locale.US);
        if (name.isEmpty()) return;
        Tag tag = Queries.TagTable.searchTag(name, loadedTag);
        if (tag == null) tag = new Tag(name, 0, customId++, loadedTag, TagStatus.ACCEPTED);
        else tag.setStatus(TagStatus.ACCEPTED);
        LogUtility.d("CREATED WITH ID: " + tag.getId());
        if (!tagAlreadyExist(tag)) {
            addChipTag(tag, true, true);
        } else {
            for (ChipTag ct : tags) {
                if (ct.getTag().getName().equals(tag.getName()) && ct.getTag().getType() == tag.getType()) {
                    ct.changeStatus(TagStatus.ACCEPTED);
                    break;
                }
            }
        }
        if (inputMethodManager != null) {
            inputMethodManager.hideSoftInputFromWindow(searchInput.getWindowToken(), InputMethodManager.HIDE_NOT_ALWAYS);
        }
        autoComplete.setText("");
        advanced = true;
        updateFilterIndicators();
        if (autoComplete.getParent() != null) {
            ((ViewGroup) autoComplete.getParent()).removeView(autoComplete);
        }
    }
}
