package com.maxwai.nclientv3.ui.screens.tags

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagStatus
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.policy.TagFilterPolicy
import com.maxwai.nclientv3.data.MetaContainer
import com.maxwai.nclientv3.ui.components.ConfirmActionSheet
import com.maxwai.nclientv3.ui.components.FloatingMonetActionButton
import com.maxwai.nclientv3.ui.components.FluentChip
import com.maxwai.nclientv3.ui.components.FluentEmptyState
import com.maxwai.nclientv3.ui.components.FluentIconButton
import com.maxwai.nclientv3.ui.components.FluentListFastScroller
import com.maxwai.nclientv3.ui.components.FluentSlider
import com.maxwai.nclientv3.ui.components.FluentTopBar
import com.maxwai.nclientv3.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class TagScopeTab(
    val scopeId: Int,
    val label: String,
    val type: TagType?
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageTagsScreen(
    container: MetaContainer,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val account by container.loginManager.accountState.collectAsState()
    val minCount by container.searchHistoryStore.tagMinCount.collectAsState()
    val sortByName by container.searchHistoryStore.tagSortByName.collectAsState()

    val tabs = remember(account.isSignedIn) {
        buildList {
            add(TagScopeTab(TagFilterPolicy.SCOPE_APPLIED, "Applied", null))
            if (account.isSignedIn) {
                add(TagScopeTab(TagFilterPolicy.SCOPE_ONLINE, "Online", null))
            }
            add(TagScopeTab(TagType.TAG.id, "Tags", TagType.TAG))
            add(TagScopeTab(TagType.ARTIST.id, "Artists", TagType.ARTIST))
            add(TagScopeTab(TagType.CHARACTER.id, "Characters", TagType.CHARACTER))
            add(TagScopeTab(TagType.PARODY.id, "Parodies", TagType.PARODY))
            add(TagScopeTab(TagType.GROUP.id, "Groups", TagType.GROUP))
            add(TagScopeTab(TagType.LANGUAGE.id, "Languages", TagType.LANGUAGE))
            add(TagScopeTab(TagType.CATEGORY.id, "Categories", TagType.CATEGORY))
        }
    }

    var selectedTab by remember { mutableStateOf(tabs.first()) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf<List<Tag>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var includedCount by remember { mutableIntStateOf(0) }
    var avoidedCount by remember { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    var generation by remember { mutableIntStateOf(0) }
    var showMinCountSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(revision) {
        val (acc, av) = container.database.getFilteredTagCounts()
        includedCount = acc
        avoidedCount = av
    }

    LaunchedEffect(selectedTab, searchQuery, sortByName, minCount, revision) {
        val nextGen = generation + 1
        generation = nextGen
        val waitMs = TagFilterPolicy.resolveDebounceDelayMs(userTyping = searchQuery.isNotBlank())
        if (waitMs > 0L) delay(waitMs)
        loading = true
        val normalized = TagFilterPolicy.normalizeQuery(searchQuery)
        val result = when (selectedTab.scopeId) {
            TagFilterPolicy.SCOPE_APPLIED -> {
                val filtered = container.database.getFilteredTags(includeAvoided = true)
                val qFiltered = if (normalized.isEmpty()) {
                    filtered
                } else {
                    filtered.filter { it.name.contains(normalized, ignoreCase = true) }
                }
                if (sortByName) qFiltered.sortedBy { it.name.lowercase() } else qFiltered.sortedByDescending { it.count }
            }
            TagFilterPolicy.SCOPE_ONLINE -> {
                container.database.queryTags(
                    query = normalized,
                    type = null,
                    onlineOnly = true,
                    sortByName = sortByName,
                    minCount = 0,
                    limit = 500
                )
            }
            else -> {
                container.database.queryTags(
                    query = normalized,
                    type = selectedTab.type,
                    onlineOnly = false,
                    sortByName = sortByName,
                    minCount = minCount,
                    limit = 500
                )
            }
        }
        if (TagFilterPolicy.shouldApplyResult(nextGen, generation, destroyed = false)) {
            tags = result
            loading = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            FluentTopBar(
                title = "Manage Tags",
                subtitle = "$includedCount included · $avoidedCount avoided",
                onBack = onBack,
                actions = {
                    FluentIconButton(
                        iconRes = if (sortByName) R.drawable.ic_sort_by_alpha else R.drawable.ic_sort,
                        contentDescription = "Toggle sort order",
                        onClick = {
                            val byName = container.searchHistoryStore.toggleTagSortByName()
                            Toast.makeText(
                                context,
                                if (byName) "Sorted A–Z" else "Sorted by popularity",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showMinCountSheet = true },
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Text(
                            text = "≥ $minCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = fluent.textPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                    FluentIconButton(
                        iconRes = R.drawable.ic_delete,
                        contentDescription = "Reset tags",
                        onClick = { showResetConfirm = true }
                    )
                }
            )

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(tabs, key = { it.scopeId }, contentType = { "tag_tab" }) { tab ->
                    FluentChip(
                        label = tab.label,
                        selected = selectedTab.scopeId == tab.scopeId,
                        onClick = { selectedTab = tab }
                    )
                }
            }

            AnimatedVisibility(
                visible = searchOpen,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Filter ${selectedTab.label.lowercase()}...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    trailingIcon = {
                        FluentIconButton(
                            iconRes = R.drawable.ic_close,
                            contentDescription = "Close search",
                            onClick = {
                                searchQuery = ""
                                searchOpen = false
                            },
                            size = 36.dp,
                            iconSize = 18.dp
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }

            when {
                loading && tags.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = fluent.accent)
                    }
                }
                tags.isEmpty() -> {
                    FluentEmptyState(
                        title = "No tags found",
                        subtitle = if (selectedTab.scopeId == TagFilterPolicy.SCOPE_APPLIED) {
                            "Switch to another category tab to include or avoid tags."
                        } else {
                            "Try lowering the minimum count threshold or clearing the search filter."
                        }
                    )
                }
                else -> {
                    val listState = rememberLazyListState()
                    val uniqueTags = remember(tags) { tags.distinctBy { it.type.id to it.id } }
                    Box(modifier = Modifier.weight(1f)) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = 14.dp,
                                top = 6.dp,
                                bottom = 96.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(uniqueTags, key = { "${it.type.id}_${it.id}" }, contentType = { "tag_row" }) { tag ->
                                val bg = when (tag.status) {
                                    TagStatus.ACCEPTED -> fluent.accentContainer
                                    TagStatus.AVOIDED -> fluent.danger.copy(alpha = 0.16f)
                                    TagStatus.DEFAULT -> fluent.surface
                                }
                                val border = when (tag.status) {
                                    TagStatus.ACCEPTED -> fluent.accent
                                    TagStatus.AVOIDED -> fluent.danger
                                    TagStatus.DEFAULT -> fluent.border
                                }
                                val statusLabel = when {
                                    selectedTab.scopeId == TagFilterPolicy.SCOPE_ONLINE -> "Online Blacklist"
                                    tag.status == TagStatus.ACCEPTED -> "+ Included"
                                    tag.status == TagStatus.AVOIDED -> "- Avoided"
                                    else -> "Tap to filter"
                                }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            scope.launch {
                                                if (selectedTab.scopeId == TagFilterPolicy.SCOPE_ONLINE) {
                                                    val ok = runCatching {
                                                        container.api.updateOnlineBlacklist(tag.id, add = false)
                                                    }.getOrDefault(false)
                                                    if (ok) {
                                                        container.database.setOnlineTagBlacklisted(tag.id, false)
                                                        revision++
                                                    }
                                                } else {
                                                    val next = tag.status.nextCycle()
                                                    container.database.updateTagStatus(tag, next)
                                                    revision++
                                                }
                                            }
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = bg,
                                    border = BorderStroke(1.dp, border)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = tag.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = fluent.textPrimary
                                            )
                                            Text(
                                                text = "${tag.type.single} · ${tag.count} galleries",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = fluent.textSecondary
                                            )
                                        }
                                        Text(
                                            text = statusLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = when (tag.status) {
                                                TagStatus.ACCEPTED -> fluent.accent
                                                TagStatus.AVOIDED -> fluent.danger
                                                TagStatus.DEFAULT -> fluent.textTertiary
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        FluentListFastScroller(
                            listState = listState,
                            itemCount = uniqueTags.size,
                            bottomPadding = 84.dp,
                            bubbleLabelForIndex = { idx ->
                                val t = uniqueTags.getOrNull(idx)
                                if (sortByName) {
                                    t?.name?.firstOrNull()?.uppercaseChar()?.toString() ?: ""
                                } else {
                                    t?.let { "${it.count}" } ?: ""
                                }
                            },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }
            }
        }

        FloatingMonetActionButton(
            visible = !searchOpen,
            iconRes = R.drawable.ic_search,
            contentDescription = "Search tags",
            onClick = { searchOpen = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 20.dp)
        )
    }

    if (showMinCountSheet) {
        var tempMin by remember(minCount) { mutableIntStateOf(minCount) }
        ModalBottomSheet(
            onDismissRequest = { showMinCountSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = fluent.surface,
            contentColor = fluent.textPrimary,
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Minimum Tag Gallery Count",
                    style = MaterialTheme.typography.titleLarge,
                    color = fluent.textPrimary
                )
                FluentSlider(
                    value = tempMin.toFloat(),
                    onValueChange = { tempMin = it.roundToInt() },
                    valueRange = 2f..100f,
                    valueLabel = "≥ $tempMin"
                )
                Button(
                    onClick = {
                        container.searchHistoryStore.setTagMinCount(tempMin)
                        showMinCountSheet = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text("Apply")
                }
            }
        }
    }

    if (showResetConfirm) {
        ConfirmActionSheet(
            title = "Reset Tag Filters",
            message = "Clear all locally included and avoided tag filters?",
            confirmLabel = "Reset All",
            destructive = true,
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                scope.launch {
                    container.database.resetAllTagStatuses()
                    revision++
                    Toast.makeText(context, "All local tag filters cleared", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}
