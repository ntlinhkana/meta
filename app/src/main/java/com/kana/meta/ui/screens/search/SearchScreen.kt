package com.kana.meta.ui.screens.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.Ranges
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.TypedTagSuggestion
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.dismissKeyboardOnInteraction
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay

private val AdvancedCategories = listOf(
    TagType.TAG to "Tags",
    TagType.ARTIST to "Artists",
    TagType.PARODY to "Parodies",
    TagType.CHARACTER to "Characters",
    TagType.GROUP to "Groups",
    TagType.LANGUAGE to "Languages",
    TagType.CATEGORY to "Categories"
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    container: MetaContainer,
    initialQuery: String,
    initialSort: SortType,
    initialAdvancedOpen: Boolean,
    onBack: () -> Unit,
    onSubmitSearch: (query: String, sort: SortType) -> Unit,
    onOpenGalleryById: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settings by container.settingsStore.state.collectAsState()
    val recentSearches by container.searchHistoryStore.recentSearches.collectAsState()
    val uniqueRecentSearches = remember(recentSearches) {
        recentSearches.distinctBy { it.rawValue }
    }

    var queryText by remember(initialQuery) { mutableStateOf(initialQuery) }
    var queryFieldValue by remember(initialQuery) {
        mutableStateOf(TextFieldValue(initialQuery, TextRange(initialQuery.length)))
    }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var selectedSort by remember(initialSort) { mutableStateOf(initialSort) }

    LaunchedEffect(queryText) {
        if (queryText != queryFieldValue.text) {
            queryFieldValue = TextFieldValue(queryText, TextRange(queryText.length))
        }
    }

    LaunchedEffect(Unit) {
        if (!initialAdvancedOpen) {
            withFrameNanos { }
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }
    var advancedOpen by remember(initialAdvancedOpen) { mutableStateOf(initialAdvancedOpen) }
    var activeCategory by remember { mutableStateOf(TagType.TAG) }
    var tagFilterQuery by remember { mutableStateOf("") }
    var autocompleteTags by remember { mutableStateOf<List<Tag>>(emptyList()) }
    var typedSuggestions by remember { mutableStateOf<List<TypedTagSuggestion>>(emptyList()) }
    val selectedTags = remember { mutableStateMapOf<Int, Pair<Tag, TagStatus>>() }

    var minPageText by remember { mutableStateOf("") }
    var maxPageText by remember { mutableStateOf("") }
    var minDateText by remember { mutableStateOf("") }
    var minDateUnit by remember { mutableStateOf(Ranges.TimeUnit.DAY) }
    var maxDateText by remember { mutableStateOf("") }
    var maxDateUnit by remember { mutableStateOf(Ranges.TimeUnit.DAY) }

    val numericIdCandidate = remember(queryText) {
        GalleryCodeJumpPolicy.parseDirectGalleryCode(queryText)
    }

    LaunchedEffect(queryText) {
        val parsed = OnlineQueryCompiler.parseActiveSearchToken(queryText)
        if (parsed == null) {
            typedSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(95L)
        typedSuggestions = OnlineQueryCompiler.searchTypedSuggestions(
            rawQuery = queryText,
            tagSearchIndex = container.tagSearchIndex,
            limit = 10
        )
    }

    LaunchedEffect(activeCategory, tagFilterQuery, advancedOpen) {
        if (!advancedOpen) return@LaunchedEffect
        delay(80)
        val trimmed = tagFilterQuery.trim()
        val hits = if (trimmed.isNotEmpty()) {
            val fuzzy = container.tagSearchIndex.searchTags(
                query = trimmed,
                type = activeCategory,
                minCount = 0,
                limit = 36
            )
            if (fuzzy.isNotEmpty() || container.tagSearchIndex.indexedCount > 0) {
                fuzzy
            } else {
                container.database.queryTags(
                    query = trimmed,
                    type = activeCategory,
                    onlineOnly = false,
                    sortByName = false,
                    minCount = 0,
                    limit = 36
                )
            }
        } else {
            container.database.queryTags(
                query = "",
                type = activeCategory,
                onlineOnly = false,
                sortByName = false,
                minCount = 0,
                limit = 36
            )
        }
        autocompleteTags = hits
    }

    val activeFilterCount = selectedTags.size +
        (if (minPageText.isNotBlank() || maxPageText.isNotBlank()) 1 else 0) +
        (if (minDateText.isNotBlank() || maxDateText.isNotBlank()) 1 else 0)

    val directAutoOpenId = remember(queryText, activeFilterCount) {
        GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit(
            rawInput = queryText,
            hasActiveAdvancedFilters = activeFilterCount > 0
        )
    }

    fun executeSearch() {
        val autoId = GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit(
            rawInput = queryText,
            hasActiveAdvancedFilters = activeFilterCount > 0
        )
        if (autoId != null) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            onOpenGalleryById(autoId)
            return
        }
        val parts = mutableListOf<String>()
        val trimmed = FormattingUtils.cleanLegacySearchHistoryEntry(queryText)
        if (trimmed.isNotEmpty()) {
            val normalized = OnlineQueryCompiler.normalizeExplicitQualifiers(trimmed)
            if (normalized.isNotEmpty()) parts.add(normalized)
        }
        selectedTags.values.forEach { (tag, status) ->
            if (status == TagStatus.ACCEPTED || status == TagStatus.AVOIDED) {
                parts.add(
                    OnlineQueryCompiler.formatTagForApiV2(
                        tag = tag,
                        excluded = status == TagStatus.AVOIDED
                    )
                )
            }
        }
        val ranges = Ranges(
            fromPage = minPageText.toIntOrNull() ?: Ranges.UNDEFINED,
            toPage = maxPageText.toIntOrNull() ?: Ranges.UNDEFINED,
            fromDate = minDateText.toIntOrNull() ?: Ranges.UNDEFINED,
            fromDateUnit = if (minDateText.toIntOrNull() != null) minDateUnit else null,
            toDate = maxDateText.toIntOrNull() ?: Ranges.UNDEFINED,
            toDateUnit = if (maxDateText.toIntOrNull() != null) maxDateUnit else null
        )
        if (!ranges.isDefault) {
            val rq = ranges.toQuery()
            if (rq.isNotBlank()) parts.add(rq)
        }
        val finalQuery = parts.joinToString(" ").trim()
        if (finalQuery.isNotEmpty()) {
            container.searchHistoryStore.addSearch(finalQuery, settings.keepSearchHistory)
            onSubmitSearch(finalQuery, selectedSort)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FluentIconButton(
                iconRes = R.drawable.ic_arrow_back,
                contentDescription = "Back",
                onClick = {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onBack()
                }
            )
            OutlinedTextField(
                value = queryFieldValue,
                onValueChange = { next ->
                    queryFieldValue = next
                    if (next.text != queryText) {
                        queryText = next.text
                    }
                },
                placeholder = { Text("Search title, artist, tag, or #ID...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    executeSearch()
                }),
                trailingIcon = {
                    if (queryText.isNotEmpty()) {
                        FluentIconButton(
                            iconRes = R.drawable.ic_close,
                            contentDescription = "Clear",
                            onClick = {
                                queryFieldValue = TextFieldValue("", TextRange.Zero)
                                queryText = ""
                            },
                            size = 36.dp,
                            iconSize = 18.dp
                        )
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchFocusRequester)
                    .registerFocusedTextFieldBounds()
            )
            Box {
                FluentIconButton(
                    iconRes = if (advancedOpen) R.drawable.ic_remove else R.drawable.ic_add,
                    contentDescription = "Advanced filters",
                    containerColor = if (advancedOpen || activeFilterCount > 0) fluent.accentContainer else fluent.surface,
                    tint = if (advancedOpen || activeFilterCount > 0) fluent.accent else fluent.textPrimary,
                    onClick = { advancedOpen = !advancedOpen }
                )
                if (activeFilterCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(fluent.accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = activeFilterCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = fluent.onAccent
                        )
                    }
                }
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(SortType.entries, key = { it.prefValue }, contentType = { "sort_chip" }) { sort ->
                FluentChip(
                    label = sort.displayLabel,
                    selected = selectedSort == sort,
                    onClick = { selectedSort = sort }
                )
            }
        }

        val visibleSuggestions = remember(typedSuggestions, selectedTags.size) {
            typedSuggestions.filterNot { selectedTags.containsKey(it.tag.id) }
        }
        AnimatedVisibility(
            visible = visibleSuggestions.isNotEmpty(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val isExcluding = visibleSuggestions.firstOrNull()?.excluded == true
                Text(
                    text = if (isExcluding) "Exclude Entities" else "Suggested Entities",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isExcluding) fluent.danger else fluent.textTertiary,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = visibleSuggestions,
                        key = { "${it.tag.id}_${it.excluded}" },
                        contentType = { "suggested_tag" }
                    ) { suggestion ->
                        val tag = suggestion.tag
                        val badgeLabel = OnlineQueryCompiler.typeBadgeLabel(tag.type)
                        val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count)
                        val chipBg = if (suggestion.excluded) {
                            fluent.danger.copy(alpha = 0.14f)
                        } else {
                            fluent.surfaceElevated
                        }
                        val chipBorder = if (suggestion.excluded) fluent.danger else fluent.borderStrong
                        val badgeBg = if (suggestion.excluded) {
                            fluent.danger.copy(alpha = 0.22f)
                        } else {
                            fluent.accentContainer
                        }
                        val badgeTextColor = if (suggestion.excluded) fluent.danger else fluent.accent
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .combinedClickable(
                                    onClick = {
                                        val status = if (suggestion.excluded) TagStatus.AVOIDED else TagStatus.ACCEPTED
                                        selectedTags[tag.id] = tag to status
                                        val updated = PascalGallerySearchIndex.removeSpanFromQuery(
                                            queryText,
                                            suggestion.replaceSpan
                                        )
                                        queryText = updated
                                        queryFieldValue = TextFieldValue(updated, TextRange(updated.length))
                                    },
                                    onLongClick = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = badgeLabel,
                                            rawValue = tag.name,
                                            stripCountSuffix = false
                                        )
                                    }
                                ),
                            shape = RoundedCornerShape(10.dp),
                            color = chipBg,
                            border = BorderStroke(1.dp, chipBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = badgeBg
                                ) {
                                    Text(
                                        text = if (suggestion.excluded) "- $badgeLabel" else badgeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = badgeTextColor,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = tag.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = fluent.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (countLabel.isNotEmpty()) {
                                    Text(
                                        text = countLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.textTertiary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .dismissKeyboardOnInteraction(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (numericIdCandidate != null) {
                item(key = "direct_id_jump") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onOpenGalleryById(numericIdCandidate)
                            },
                        shape = RoundedCornerShape(14.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_hashtag),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Open Gallery #$numericIdCandidate directly",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_forward),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (selectedTags.isNotEmpty()) {
                item(key = "selected_tags_bar") {
                    FluentCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Active Tag Filters (${selectedTags.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = fluent.textPrimary
                            )
                            TextButton(onClick = { selectedTags.clear() }) {
                                Text("Clear")
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            selectedTags.values.forEach { (tag, status) ->
                                val isAvoid = status == TagStatus.AVOIDED
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .combinedClickable(
                                            onClick = { selectedTags.remove(tag.id) },
                                            onLongClick = {
                                                ClipboardFeedbackHelper.copyWithFeedback(
                                                    context = context,
                                                    haptic = haptic,
                                                    statusFeedback = container.statusFeedback,
                                                    label = "Tag",
                                                    rawValue = tag.name,
                                                    stripCountSuffix = false
                                                )
                                            }
                                        ),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isAvoid) fluent.danger.copy(alpha = 0.16f) else fluent.accentContainer,
                                    border = BorderStroke(1.dp, if (isAvoid) fluent.danger else fluent.accent)
                                ) {
                                    Text(
                                        text = "${if (isAvoid) "-" else "+"} ${tag.name} ×",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = fluent.textPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "advanced_panel") {
                AnimatedVisibility(
                    visible = advancedOpen,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    FluentCard {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Advanced Filters",
                                style = MaterialTheme.typography.titleMedium,
                                color = fluent.textPrimary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(AdvancedCategories, key = { it.first.id }, contentType = { "cat_chip" }) { (type, label) ->
                                    FluentChip(
                                        label = label,
                                        selected = activeCategory == type,
                                        onClick = { activeCategory = type }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = tagFilterQuery,
                                onValueChange = { tagFilterQuery = it },
                                placeholder = { Text("Filter ${activeCategory.single} tags...") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .registerFocusedTextFieldBounds()
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                autocompleteTags.forEach { tag ->
                                    val status = selectedTags[tag.id]?.second ?: TagStatus.DEFAULT
                                    val bg = when (status) {
                                        TagStatus.ACCEPTED -> fluent.accentContainer
                                        TagStatus.AVOIDED -> fluent.danger.copy(alpha = 0.16f)
                                        TagStatus.DEFAULT -> fluent.surfaceElevated
                                    }
                                    val border = when (status) {
                                        TagStatus.ACCEPTED -> fluent.accent
                                        TagStatus.AVOIDED -> fluent.danger
                                        TagStatus.DEFAULT -> fluent.border
                                    }
                                    val prefix = when (status) {
                                        TagStatus.ACCEPTED -> "+ "
                                        TagStatus.AVOIDED -> "- "
                                        TagStatus.DEFAULT -> ""
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .combinedClickable(
                                                onClick = {
                                                    val next = status.nextCycle()
                                                    if (next == TagStatus.DEFAULT) {
                                                        selectedTags.remove(tag.id)
                                                    } else {
                                                        selectedTags[tag.id] = tag to next
                                                    }
                                                },
                                                onLongClick = {
                                                    ClipboardFeedbackHelper.copyWithFeedback(
                                                        context = context,
                                                        haptic = haptic,
                                                        statusFeedback = container.statusFeedback,
                                                        label = "Tag",
                                                        rawValue = tag.name,
                                                        stripCountSuffix = false
                                                    )
                                                }
                                            ),
                                        shape = RoundedCornerShape(10.dp),
                                        color = bg,
                                        border = BorderStroke(1.dp, border)
                                    ) {
                                        Text(
                                            text = "$prefix${tag.name}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = fluent.textPrimary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "Page Count Range",
                                style = MaterialTheme.typography.titleSmall,
                                color = fluent.textSecondary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = minPageText,
                                    onValueChange = { minPageText = it.filter(Char::isDigit) },
                                    label = { Text("Min pages") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                                OutlinedTextField(
                                    value = maxPageText,
                                    onValueChange = { maxPageText = it.filter(Char::isDigit) },
                                    label = { Text("Max pages") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                            }

                            Text(
                                text = "Upload Date Range",
                                style = MaterialTheme.typography.titleSmall,
                                color = fluent.textSecondary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = minDateText,
                                    onValueChange = { minDateText = it.filter(Char::isDigit) },
                                    label = { Text("From (${minDateUnit.label})") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                                OutlinedTextField(
                                    value = maxDateText,
                                    onValueChange = { maxDateText = it.filter(Char::isDigit) },
                                    label = { Text("To (${maxDateUnit.label})") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .registerFocusedTextFieldBounds()
                                )
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(Ranges.TimeUnit.entries, key = { it.code }, contentType = { "unit_chip" }) { unit ->
                                    FluentChip(
                                        label = unit.label,
                                        selected = minDateUnit == unit && maxDateUnit == unit,
                                        onClick = {
                                            minDateUnit = unit
                                            maxDateUnit = unit
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (uniqueRecentSearches.isNotEmpty()) {
                item(key = "recent_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Recent Searches",
                            style = MaterialTheme.typography.titleSmall,
                            color = fluent.textSecondary
                        )
                        TextButton(onClick = { container.searchHistoryStore.clearSearches() }) {
                            Text("Clear all")
                        }
                    }
                }
                items(uniqueRecentSearches, key = { it.rawValue }, contentType = { "recent_search" }) { item ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                queryText = item.displayValue
                                onSubmitSearch(item.displayValue, selectedSort)
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_access_time),
                                contentDescription = null,
                                tint = fluent.textTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = item.displayValue,
                                style = MaterialTheme.typography.bodyMedium,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            FluentIconButton(
                                iconRes = R.drawable.ic_close,
                                contentDescription = "Remove recent search",
                                onClick = { container.searchHistoryStore.removeSearch(item) },
                                size = 36.dp,
                                iconSize = 16.dp
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (activeFilterCount > 0 || queryText.isNotBlank()) {
                OutlinedButton(
                    onClick = {
                        queryText = ""
                        selectedTags.clear()
                        minPageText = ""
                        maxPageText = ""
                        minDateText = ""
                        maxDateText = ""
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Reset")
                }
            }
            Button(
                onClick = { executeSearch() },
                enabled = queryText.isNotBlank() || activeFilterCount > 0,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text(
                    text = if (directAutoOpenId != null) {
                        "Open Gallery #$directAutoOpenId"
                    } else {
                        "Search Galleries"
                    }
                )
            }
        }
    }
}
