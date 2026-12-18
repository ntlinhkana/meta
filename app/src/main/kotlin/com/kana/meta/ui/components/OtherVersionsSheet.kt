package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kana.meta.R
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.data.sync.OtherVersionsRepository
import com.kana.meta.data.sync.OtherVersionsResult
import com.kana.meta.data.sync.VerifiedOtherVersion
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens

private enum class OtherVersionsBodyPhase {
    LOADING,
    EMPTY,
    RESULTS
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OtherVersionsSheet(
    anchor: GalleryDetail,
    titleType: TitleType,
    repository: OtherVersionsRepository,
    onDismiss: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onFallbackSearch: (query: String, label: String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var refreshNonce by remember(anchor.id, anchor.localFolderPath) { mutableIntStateOf(0) }
    var state by remember(anchor.id, anchor.localFolderPath) {
        mutableStateOf(OtherVersionsResult(anchorId = anchor.id, loadingOnline = true))
    }

    LaunchedEffect(anchor.id, anchor.localFolderPath, titleType, refreshNonce) {
        repository.observeOtherVersions(
            anchor = anchor,
            titleType = titleType,
            forceRefresh = refreshNonce > 0
        ).collect { result ->
            state = result
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Other Versions & Translations",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildString {
                        if (anchor.pageCount > 0) append("${anchor.pageCount}P")
                        val count = state.versions.size
                        if (!state.loadingOnline || count > 0) {
                            if (isNotEmpty()) append(" · ")
                            append(if (count == 1) "1 verified match" else "$count verified matches")
                        }
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = fluent.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (state.loadingOnline) {
                    CircularProgressIndicator(
                        color = fluent.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    FluentIconButton(
                        iconRes = R.drawable.ic_refresh,
                        contentDescription = "Refresh versions",
                        onClick = { refreshNonce++ }
                    )
                }
            }

            val distinctVersions = remember(state.versions) {
                state.versions.distinctBy { v ->
                    if (v.summary.id > 0) "ov_${v.summary.id}"
                    else "ovp_${v.localFolderPath?.takeIf { it.isNotBlank() } ?: v.summary.title}"
                }
            }
            val bodyPhase = when {
                distinctVersions.isEmpty() && state.loadingOnline -> OtherVersionsBodyPhase.LOADING
                distinctVersions.isEmpty() -> OtherVersionsBodyPhase.EMPTY
                else -> OtherVersionsBodyPhase.RESULTS
            }

            AnimatedContent(
                targetState = bodyPhase,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                transitionSpec = {
                    fadeIn(
                        tween(
                            durationMillis = if (reduceMotion) 110 else 220,
                            easing = LucianMotionTokens.Ease
                        )
                    ) togetherWith fadeOut(
                        tween(
                            durationMillis = if (reduceMotion) 90 else 160,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                },
                label = "other_versions_body_phase"
            ) { phase ->
                when (phase) {
                    OtherVersionsBodyPhase.LOADING -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 140.dp)
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(color = fluent.accent, strokeWidth = 2.5.dp)
                                    Text(
                                        text = "Checking JP raw, CN, EN & uncensored editions…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary
                                    )
                                }
                            }
                        }
                    }

                    OtherVersionsBodyPhase.EMPTY -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = fluent.surface,
                                border = BorderStroke(1.dp, fluent.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "No other translations found",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary
                                    )
                                    Text(
                                        text = state.onlineError
                                            ?: "Checked Japanese raw, alternate languages, and matching page counts by this creator.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = fluent.textSecondary
                                    )
                                    if (!state.onlineError.isNullOrBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = fluent.accentContainer,
                                            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(9.dp))
                                                .clickable { refreshNonce++ }
                                        ) {
                                            Text(
                                                text = "Retry Online",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = fluent.accent,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    OtherVersionsBodyPhase.RESULTS -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val warnMsg = state.onlineError
                            if (!warnMsg.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = fluent.surface,
                                    border = BorderStroke(1.dp, fluent.borderStrong),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = warnMsg,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = fluent.textSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = fluent.accentContainer,
                                            border = BorderStroke(0.85.dp, fluent.accent.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { refreshNonce++ }
                                        ) {
                                            Text(
                                                text = "Retry Online",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = fluent.accent,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            val anchorPageCount = anchor.pageCount.coerceAtLeast(anchor.pages.size)
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false),
                                contentPadding = PaddingValues(vertical = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(
                                    items = distinctVersions,
                                    key = { v ->
                                        if (v.summary.id > 0) "ov_${v.summary.id}"
                                        else "ovp_${v.localFolderPath?.takeIf { it.isNotBlank() } ?: v.summary.title}"
                                    }
                                ) { item ->
                                    OtherVersionRow(
                                        item = item,
                                        anchorPageCount = anchorPageCount,
                                        onClick = {
                                            onDismiss()
                                            onOpenGallery(item.summary)
                                        },
                                        modifier = lucianAnimateItem()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val fbQuery = state.fallbackQuery
            val fbLabel = state.fallbackLabel
            if (!fbQuery.isNullOrBlank() && !fbLabel.isNullOrBlank()) {
                HorizontalDivider(color = fluent.border)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            onDismiss()
                            onFallbackSearch(fbQuery, fbLabel)
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.surface,
                    border = BorderStroke(1.dp, fluent.borderStrong)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = fbLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            painter = painterResource(R.drawable.ic_keyboard_arrow_right),
                            contentDescription = null,
                            tint = fluent.textTertiary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OtherVersionRow(
    item: VerifiedOtherVersion,
    anchorPageCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val coverSource = item.localCoverPath?.takeIf { it.isNotBlank() } ?: item.summary.thumbnailUrl
    val coverReq = remember(context, coverSource) {
        CoverImageRequestFactory.build(context, coverSource)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 58.dp, height = 82.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(fluent.sunken)
            ) {
                if (coverReq != null) {
                    AsyncImage(
                        model = coverReq,
                        contentDescription = item.summary.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = item.summary.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val metaText = buildString {
                    if (item.summary.id > 0) append("#${item.summary.id}")
                    if (item.summary.pageCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${item.summary.pageCount}P")
                        if (anchorPageCount > 0) {
                            val signedDelta = item.summary.pageCount - anchorPageCount
                            if (signedDelta > 0) {
                                append(" (+$signedDelta)")
                            } else if (signedDelta < 0) {
                                append(" ($signedDelta)")
                            }
                        }
                    }
                    val author = item.summary.authorDisplay?.takeIf { !it.equals("Jane Doe", ignoreCase = true) }
                    if (!author.isNullOrBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(author)
                    }
                }
                if (metaText.isNotEmpty()) {
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (badge in item.badges) {
                            val isOffline = badge == "In Library"
                            val isUncensored = badge == "Uncensored"
                            val isRaw = badge == "Japanese Raw"
                            val bg = when {
                                isUncensored -> fluent.accent
                                isOffline -> fluent.success.copy(alpha = 0.16f)
                                isRaw -> fluent.sunken
                                else -> fluent.surfaceElevated
                            }
                            val fg = when {
                                isUncensored -> fluent.onAccent
                                isOffline -> fluent.success
                                else -> fluent.textPrimary
                            }
                            val stroke = when {
                                isUncensored -> fluent.accent
                                isOffline -> fluent.success.copy(alpha = 0.50f)
                                else -> fluent.borderStrong
                            }
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = bg,
                                border = BorderStroke(0.85.dp, stroke)
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isUncensored) FontWeight.Bold else FontWeight.SemiBold,
                                    color = fg,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
