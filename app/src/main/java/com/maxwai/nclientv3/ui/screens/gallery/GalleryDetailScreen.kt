package com.maxwai.nclientv3.ui.screens.gallery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Precision
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.model.GalleryDetail
import com.maxwai.nclientv3.core.model.GallerySummary
import com.maxwai.nclientv3.core.model.Page
import com.maxwai.nclientv3.core.model.ReadingStatus
import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.policy.GalleryDownloadTileState
import com.maxwai.nclientv3.core.policy.GalleryTagClassifier
import com.maxwai.nclientv3.core.policy.ScrollFabVisibilityController
import com.maxwai.nclientv3.core.util.FormattingUtils
import com.maxwai.nclientv3.core.util.UrlUtils
import com.maxwai.nclientv3.data.MetaContainer
import com.maxwai.nclientv3.data.network.NhentaiApi
import com.maxwai.nclientv3.ui.components.FloatingMonetActionButton
import com.maxwai.nclientv3.ui.components.FluentCard
import com.maxwai.nclientv3.ui.components.FluentEmptyState
import com.maxwai.nclientv3.ui.components.FluentGalleryCard
import com.maxwai.nclientv3.ui.components.FluentIconButton
import com.maxwai.nclientv3.ui.components.FluentTopBar
import com.maxwai.nclientv3.ui.components.RangeDownloadSheet
import com.maxwai.nclientv3.ui.components.ReadingStatusSheet
import com.maxwai.nclientv3.ui.components.VectorLanguageFlag
import com.maxwai.nclientv3.ui.theme.LocalFluentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun GalleryDetailScreen(
    container: MetaContainer,
    initialGalleryId: Int,
    initialLocalPath: String?,
    randomMode: String,
    onBack: () -> Unit,
    onOpenReader: (galleryId: Int, pageOneBased: Int, localPath: String?) -> Unit,
    onOpenComments: (galleryId: Int, title: String) -> Unit,
    onOpenRelated: (galleryId: Int, title: String) -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenTagSearch: (String, String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val account by container.loginManager.accountState.collectAsState()
    val downloadsMap by container.downloadRepository.downloads.collectAsState()

    var activeId by rememberSaveable(initialGalleryId) { mutableIntStateOf(initialGalleryId) }
    var activeLocalPath by rememberSaveable(initialLocalPath) { mutableStateOf(initialLocalPath?.takeIf { it.isNotBlank() }) }
    var forceOnline by rememberSaveable { mutableStateOf(false) }

    var detail by remember { mutableStateOf<GalleryDetail?>(null) }
    var related by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var isFavorite by remember { mutableStateOf(false) }
    var resumePage by remember { mutableIntStateOf(1) }
    var commentCount by remember { mutableIntStateOf(-1) }
    var currentStatus by remember { mutableStateOf<ReadingStatus?>(null) }
    var allStatuses by remember { mutableStateOf<List<ReadingStatus>>(emptyList()) }
    var hasPendingDbDownload by remember { mutableStateOf(false) }
    var onDiskPageCount by remember { mutableIntStateOf(0) }

    var showRangeSheet by remember { mutableStateOf(false) }
    var showStatusSheet by remember { mutableStateOf(false) }
    var shuffleFabVisible by remember { mutableStateOf(true) }
    var shuffling by remember { mutableStateOf(false) }

    val gridState = rememberLazyGridState()
    val isRandomSession = randomMode == "RANDOM" || randomMode == "RANDOM_FAVORITE"

    suspend fun loadGalleryById(targetId: Int, localPath: String?, onlineOverride: Boolean) {
        loading = true
        errorMessage = null
        commentCount = -1

        val resolved: Result<GalleryDetail> = runCatching {
            if (!onlineOverride && !localPath.isNullOrBlank()) {
                val parsed = withContext(Dispatchers.IO) {
                    container.localScanner.parseLocalFolder(File(localPath), settings.titleType)
                }
                if (parsed?.detail != null) {
                    return@runCatching parsed.detail
                }
            }
            if (targetId <= 0 && randomMode == "RANDOM") {
                container.randomGalleryPool.nextRandomGallery()
            } else {
                container.api.fetchGalleryDetail(targetId, includeRelatedAndFav = true)
            }
        }

        resolved.onSuccess { loaded ->
            detail = loaded
            activeId = loaded.id
            related = loaded.related
            loading = false
            container.database.upsertGallery(loaded)
            container.database.addHistory(
                summary = loaded.toSummary(settings.titleType),
                configuredCap = settings.effectiveHistoryCap
            )
            isFavorite = container.database.isFavorite(loaded.id) || loaded.onlineFavorite
            resumePage = container.database.getResumePage(loaded.id)
            currentStatus = container.database.getStatusForGallery(loaded.id)
            allStatuses = container.database.getAllStatuses()
            hasPendingDbDownload = container.database.isPendingDownload(loaded.id)
            val diskFolder = withContext(Dispatchers.IO) {
                loaded.localFolderPath?.let(::File)
                    ?: container.storageTree.findGalleryFolder(loaded.id, loaded.titlePretty)
            }
            onDiskPageCount = withContext(Dispatchers.IO) {
                container.localScanner.countOnDiskPages(diskFolder)
            }
            if (loaded.id > 0) {
                scope.launch {
                    runCatching { container.api.fetchCommentCount(loaded.id) }
                        .onSuccess { commentCount = it }
                }
                if (loaded.isLocal && related.isEmpty()) {
                    scope.launch {
                        runCatching { container.api.fetchGalleryDetail(loaded.id, includeRelatedAndFav = true) }
                            .onSuccess { online ->
                                if (related.isEmpty()) related = online.related
                            }
                    }
                }
            }
        }.onFailure { err ->
            loading = false
            errorMessage = NhentaiApi.friendlyErrorMessage(err, "Unable to load gallery")
        }
    }

    LaunchedEffect(activeId, activeLocalPath, forceOnline) {
        loadGalleryById(activeId, activeLocalPath, forceOnline)
    }

    LaunchedEffect(gridState) {
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = 0
        var prevOffset = 0
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (idx == 0 && off == 0) {
                    controller.forceVisible()
                } else {
                    val dy = if (idx == prevIndex) off - prevOffset else (idx - prevIndex) * 140
                    controller.onScrolled(dy)
                }
                prevIndex = idx
                prevOffset = off
                shuffleFabVisible = controller.isVisible
            }
    }

    LaunchedEffect(gridState, detail) {
        val currentDetail = detail ?: return@LaunchedEffect
        val pages = currentDetail.pages
        if (pages.isEmpty()) return@LaunchedEffect
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { lastIndex ->
                val start = (lastIndex - 3).coerceAtLeast(0)
                val end = (start + 10).coerceAtMost(pages.lastIndex)
                for (i in start..end) {
                    if (!pages[i].localPath.isNullOrBlank()) continue
                    val url = pages[i].thumbUrl ?: pages[i].imageUrl
                    val req = ImageRequest.Builder(context)
                        .data(url)
                        .size(360, 504)
                        .build()
                    container.httpProvider.imageLoader.enqueue(req)
                }
            }
    }

    val currentDetail = detail
    val activeDownload = downloadsMap[activeId]
    val downloadTileState = remember(
        currentDetail?.isLocal,
        activeDownload,
        hasPendingDbDownload,
        onDiskPageCount,
        currentDetail?.pageCount
    ) {
        GalleryDownloadTileState.resolve(
            isLocalGallery = currentDetail?.isLocal == true,
            activeQueueStatus = activeDownload?.status,
            activeDownloadedPages = activeDownload?.downloadedPages ?: 0,
            activeTotalPages = activeDownload?.totalPages ?: 0,
            hasPendingDbDownload = hasPendingDbDownload,
            onDiskPageCount = onDiskPageCount,
            expectedPageCount = currentDetail?.pageCount ?: 0
        )
    }

    fun toggleFavorite() {
        val d = detail ?: return
        val next = !isFavorite
        isFavorite = next
        scope.launch {
            if (next) container.database.addFavorite(d) else container.database.removeFavorite(d.id)
            if (account.canSyncFavorites && d.id > 0) {
                runCatching { container.api.setOnlineFavorite(d.id, next) }
            }
            Toast.makeText(
                context,
                if (next) "Added to Favorites" else "Removed from Favorites",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun handleDownloadTileClick() {
        val d = detail ?: return
        when (downloadTileState.phase) {
            GalleryDownloadTileState.Phase.IDLE -> {
                container.downloadRepository.enqueue(d)
                hasPendingDbDownload = true
                Toast.makeText(context, "Download started", Toast.LENGTH_SHORT).show()
            }
            GalleryDownloadTileState.Phase.QUEUED,
            GalleryDownloadTileState.Phase.DOWNLOADING,
            GalleryDownloadTileState.Phase.PAUSED -> {
                container.downloadRepository.togglePause(d.id)
            }
            GalleryDownloadTileState.Phase.SAVED -> {
                Toast.makeText(context, "Gallery is saved offline", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun shuffleNextGallery() {
        if (shuffling) return
        shuffling = true
        scope.launch {
            try {
                if (randomMode == "RANDOM_FAVORITE") {
                    val ids = container.database.getAllFavoriteIds().filter { it != activeId }
                    val pick = ids.randomOrNull()
                    if (pick != null) {
                        activeLocalPath = null
                        forceOnline = false
                        activeId = pick
                    } else {
                        Toast.makeText(context, "No other favorites available", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val next = container.randomGalleryPool.nextRandomGallery()
                    detail = next
                    activeLocalPath = null
                    forceOnline = false
                    activeId = next.id
                    related = next.related
                    container.database.upsertGallery(next)
                    isFavorite = container.database.isFavorite(next.id) || next.onlineFavorite
                    resumePage = container.database.getResumePage(next.id)
                    currentStatus = container.database.getStatusForGallery(next.id)
                    gridState.scrollToItem(0)
                }
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Unable to fetch random gallery", Toast.LENGTH_SHORT).show()
            } finally {
                shuffling = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            FluentTopBar(
                title = if (currentDetail != null) "#${currentDetail.id}" else "Gallery",
                onBack = onBack,
                actions = {
                    FluentIconButton(
                        iconRes = if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
                        contentDescription = if (isFavorite) "Remove favorite" else "Add favorite",
                        tint = if (isFavorite) fluent.danger else fluent.textPrimary,
                        onClick = { toggleFavorite() }
                    )
                }
            )

            when {
                loading && currentDetail == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = fluent.accent)
                    }
                }
                errorMessage != null && currentDetail == null -> {
                    FluentEmptyState(
                        title = "Couldn't load gallery",
                        subtitle = errorMessage ?: "Check your connection and retry.",
                        actionLabel = "Retry",
                        onAction = {
                            scope.launch { loadGalleryById(activeId, activeLocalPath, forceOnline) }
                        }
                    )
                }
                currentDetail != null -> {
                    val previewCols = settings.detailPreviewColumns.coerceIn(1, 4)
                    val creator = remember(currentDetail.tags) {
                        GalleryTagClassifier.resolveCreator(currentDetail.tags)
                    }
                    val displayTitle = remember(currentDetail, settings.titleType) {
                        currentDetail.displayTitle(settings.titleType)
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(previewCols),
                        state = gridState,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 4.dp,
                            bottom = 96.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "hero_card", contentType = "hero") {
                            HeroDetailCard(
                                detail = currentDetail,
                                displayTitle = displayTitle,
                                creator = creator,
                                currentStatus = currentStatus,
                                onCoverClick = {
                                    onOpenReader(currentDetail.id, resumePage, currentDetail.localFolderPath)
                                },
                                onCopyTitle = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Gallery Title", displayTitle))
                                    Toast.makeText(context, "Title copied", Toast.LENGTH_SHORT).show()
                                },
                                onCopyId = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Gallery ID", currentDetail.id.toString()))
                                    Toast.makeText(context, "Copied #${currentDetail.id}", Toast.LENGTH_SHORT).show()
                                },
                                onOpenStatusSheet = { showStatusSheet = true },
                                onGoOnline = if (currentDetail.isLocal && currentDetail.id > 0) {
                                    {
                                        forceOnline = true
                                        activeLocalPath = null
                                    }
                                } else null
                            )
                        }

                        item(span = { GridItemSpan(maxLineSpan) }, key = "action_tiles", contentType = "actions") {
                            ActionTilesRow(
                                resumePage = resumePage,
                                downloadState = downloadTileState,
                                commentCount = commentCount,
                                hasStatus = currentStatus != null,
                                onRead = {
                                    onOpenReader(currentDetail.id, resumePage, currentDetail.localFolderPath)
                                },
                                onDownloadClick = { handleDownloadTileClick() },
                                onDownloadLongClick = { showRangeSheet = true },
                                onComments = {
                                    onOpenComments(currentDetail.id, displayTitle)
                                },
                                onShare = {
                                    val url = "${UrlUtils.baseUrl()}g/${currentDetail.id}/"
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, displayTitle)
                                        putExtra(Intent.EXTRA_TEXT, "$displayTitle\n$url")
                                    }
                                    context.startActivity(Intent.createChooser(send, "Share gallery"))
                                },
                                onStatus = { showStatusSheet = true }
                            )
                        }

                        if (!currentDetail.tags.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "tags_card", contentType = "tags") {
                                GalleryTagsSection(
                                    detail = currentDetail,
                                    onTagClick = { tag ->
                                        val q = tag.toQueryTag()
                                        onOpenTagSearch(q, tag.name)
                                    }
                                )
                            }
                        }

                        item(span = { GridItemSpan(maxLineSpan) }, key = "preview_header", contentType = "preview_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Pages (${currentDetail.pages.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = fluent.textPrimary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf(1, 2, 3, 4).forEach { cols ->
                                        val selected = previewCols == cols
                                        Surface(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { container.settingsStore.setDetailPreviewColumns(cols) },
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (selected) fluent.accent else fluent.surface,
                                            border = BorderStroke(1.dp, if (selected) fluent.accent else fluent.border)
                                        ) {
                                            Text(
                                                text = "$cols",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (selected) fluent.onAccent else fluent.textSecondary,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        items(currentDetail.pages, key = { "page_${it.index}" }, contentType = { "page_thumb" }) { pageItem ->
                            PagePreviewThumb(
                                page = pageItem,
                                onClick = {
                                    onOpenReader(currentDetail.id, pageItem.index, currentDetail.localFolderPath)
                                }
                            )
                        }

                        if (related.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "related_section", contentType = "related_carousel") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Related Galleries",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = fluent.textPrimary
                                        )
                                        TextButton(onClick = { onOpenRelated(currentDetail.id, displayTitle) }) {
                                            Text("More Gallery")
                                        }
                                    }
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        items(related.distinctBy { it.id }, key = { "rel_${it.id}" }, contentType = { "related_card" }) { rel ->
                                            FluentGalleryCard(
                                                gallery = rel,
                                                showTitles = true,
                                                onClick = { onOpenGallery(rel) },
                                                modifier = Modifier.width(148.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isRandomSession) {
            FloatingMonetActionButton(
                visible = shuffleFabVisible && !shuffling,
                iconRes = R.drawable.ic_shuffle,
                contentDescription = "Next random gallery",
                onClick = { shuffleNextGallery() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 20.dp)
            )
        }
    }

    if (showRangeSheet && currentDetail != null) {
        RangeDownloadSheet(
            totalPages = currentDetail.pageCount,
            onDismiss = { showRangeSheet = false },
            onConfirmRange = { start, end ->
                container.downloadRepository.enqueue(currentDetail, start, end)
                hasPendingDbDownload = true
                Toast.makeText(context, "Range download started", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showStatusSheet && currentDetail != null) {
        ReadingStatusSheet(
            statuses = allStatuses,
            currentStatusName = currentStatus?.name,
            onDismiss = { showStatusSheet = false },
            onSelectStatus = { picked ->
                scope.launch {
                    container.database.setGalleryStatus(currentDetail, picked)
                    currentStatus = picked
                }
            },
            onCreateStatus = { name, colorArgb ->
                scope.launch {
                    val created = ReadingStatus(name, colorArgb)
                    container.database.upsertStatus(created)
                    allStatuses = container.database.getAllStatuses()
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroDetailCard(
    detail: GalleryDetail,
    displayTitle: String,
    creator: String,
    currentStatus: ReadingStatus?,
    onCoverClick: () -> Unit,
    onCopyTitle: () -> Unit,
    onCopyId: () -> Unit,
    onOpenStatusSheet: () -> Unit,
    onGoOnline: (() -> Unit)?
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val coverModel = remember(detail.coverUrl, detail.thumbnailUrl, detail.isLocal) {
        val raw = detail.coverUrl.ifBlank { detail.thumbnailUrl }
        if (detail.isLocal && !raw.startsWith("http")) File(raw) else raw
    }

    val coverRequest = remember(context, coverModel) {
        ImageRequest.Builder(context)
            .data(coverModel)
            .size(480, 672)
            .precision(Precision.INEXACT)
            .build()
    }

    FluentCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(122.dp)
                    .aspectRatio(100f / 140f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(fluent.sunken)
                    .border(1.dp, fluent.border, RoundedCornerShape(12.dp))
                    .clickable(onClick = onCoverClick)
            ) {
                AsyncImage(
                    model = coverRequest,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    modifier = Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = onCopyTitle
                    )
                )
                Text(
                    text = creator,
                    style = MaterialTheme.typography.bodyMedium,
                    color = fluent.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VectorLanguageFlag(language = detail.language)
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onCopyId),
                        shape = RoundedCornerShape(8.dp),
                        color = fluent.sunken,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "#${detail.id}",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textSecondary
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_content_copy),
                                contentDescription = "Copy ID",
                                tint = fluent.textTertiary,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                Text(
                    text = buildString {
                        append("${detail.pageCount} pages")
                        if (detail.favoriteCount > 0) append(" · ♥ ${detail.favoriteCount}")
                        if (detail.uploadDateMillis > 0L) {
                            append(" · ${FormattingUtils.formatShortDate(detail.uploadDateMillis)}")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textSecondary
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenStatusSheet),
                        shape = RoundedCornerShape(8.dp),
                        color = currentStatus?.let { Color(it.colorArgb).copy(alpha = 0.2f) } ?: fluent.sunken,
                        border = BorderStroke(
                            1.dp,
                            currentStatus?.let { Color(it.colorArgb) } ?: fluent.border
                        )
                    ) {
                        Text(
                            text = currentStatus?.name ?: "+ Status",
                            style = MaterialTheme.typography.labelSmall,
                            color = fluent.textPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    if (onGoOnline != null) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onGoOnline),
                            shape = RoundedCornerShape(8.dp),
                            color = fluent.accentContainer,
                            border = BorderStroke(1.dp, fluent.accent)
                        ) {
                            Text(
                                text = "Go Online",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActionTilesRow(
    resumePage: Int,
    downloadState: GalleryDownloadTileState,
    commentCount: Int,
    hasStatus: Boolean,
    onRead: () -> Unit,
    onDownloadClick: () -> Unit,
    onDownloadLongClick: () -> Unit,
    onComments: () -> Unit,
    onShare: () -> Unit,
    onStatus: () -> Unit
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ActionTile(
            label = if (resumePage > 1) "P.$resumePage" else "Read",
            iconRes = R.drawable.ic_play,
            accent = true,
            onClick = onRead,
            modifier = Modifier.weight(1f)
        )

        Surface(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    onClick = onDownloadClick,
                    onLongClick = onDownloadLongClick
                ),
            shape = RoundedCornerShape(14.dp),
            color = if (downloadState.phase == GalleryDownloadTileState.Phase.SAVED) {
                fluent.success.copy(alpha = 0.14f)
            } else {
                fluent.surface
            },
            border = BorderStroke(
                1.dp,
                when (downloadState.phase) {
                    GalleryDownloadTileState.Phase.SAVED -> fluent.success
                    GalleryDownloadTileState.Phase.DOWNLOADING,
                    GalleryDownloadTileState.Phase.QUEUED -> fluent.accent
                    GalleryDownloadTileState.Phase.PAUSED -> fluent.warning
                    GalleryDownloadTileState.Phase.IDLE -> fluent.border
                }
            )
        ) {
            Column(
                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    when (downloadState.phase) {
                        GalleryDownloadTileState.Phase.IDLE -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_meta_download),
                                contentDescription = "Download",
                                tint = fluent.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        GalleryDownloadTileState.Phase.QUEUED -> {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = fluent.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        GalleryDownloadTileState.Phase.DOWNLOADING -> {
                            CircularProgressIndicator(
                                progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                                strokeWidth = 2.2.dp,
                                color = fluent.accent,
                                trackColor = fluent.border,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        GalleryDownloadTileState.Phase.PAUSED -> {
                            CircularProgressIndicator(
                                progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                                strokeWidth = 2.2.dp,
                                color = fluent.warning,
                                trackColor = fluent.border,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        GalleryDownloadTileState.Phase.SAVED -> {
                            Icon(
                                painter = painterResource(R.drawable.ic_check_circle),
                                contentDescription = "Saved",
                                tint = fluent.success,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                Text(
                    text = when (downloadState.phase) {
                        GalleryDownloadTileState.Phase.IDLE -> "Download"
                        GalleryDownloadTileState.Phase.QUEUED -> "Queued"
                        GalleryDownloadTileState.Phase.DOWNLOADING -> "${downloadState.progressPercent}%"
                        GalleryDownloadTileState.Phase.PAUSED -> "Paused"
                        GalleryDownloadTileState.Phase.SAVED -> "Saved"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textPrimary,
                    maxLines = 1
                )
            }
        }

        ActionTile(
            label = if (commentCount >= 0) "$commentCount" else "Comments",
            iconRes = R.drawable.ic_chat_bubble,
            accent = false,
            onClick = onComments,
            modifier = Modifier.weight(1f)
        )
        ActionTile(
            label = "Share",
            iconRes = R.drawable.ic_share,
            accent = false,
            onClick = onShare,
            modifier = Modifier.weight(1f)
        )
        ActionTile(
            label = if (hasStatus) "Status ✓" else "Status",
            iconRes = R.drawable.ic_bookmark,
            accent = false,
            onClick = onStatus,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ActionTile(
    label: String,
    iconRes: Int,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (accent) fluent.accent else fluent.surface,
        border = BorderStroke(1.dp, if (accent) fluent.accent else fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = if (accent) fluent.onAccent else fluent.textPrimary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (accent) fluent.onAccent else fluent.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GalleryTagsSection(
    detail: GalleryDetail,
    onTagClick: (Tag) -> Unit
) {
    val fluent = LocalFluentColors.current
    val orderedTypes = listOf(
        TagType.PARODY to "Parodies",
        TagType.CHARACTER to "Characters",
        TagType.TAG to "Tags",
        TagType.ARTIST to "Artists",
        TagType.GROUP to "Groups",
        TagType.LANGUAGE to "Languages",
        TagType.CATEGORY to "Categories"
    )
    FluentCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            orderedTypes.forEach { (type, heading) ->
                val list = detail.tags.forType(type)
                if (list.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = heading,
                            style = MaterialTheme.typography.labelMedium,
                            color = fluent.textSecondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            list.forEach { tag ->
                                val tone = GalleryTagClassifier.classify(tag)
                                val bg = when (tone) {
                                    GalleryTagClassifier.TagVisualTone.FORMAT -> fluent.accentContainer
                                    GalleryTagClassifier.TagVisualTone.WARNING -> fluent.warning.copy(alpha = 0.16f)
                                    GalleryTagClassifier.TagVisualTone.AVOIDED -> fluent.danger.copy(alpha = 0.16f)
                                    GalleryTagClassifier.TagVisualTone.NEUTRAL -> fluent.surfaceElevated
                                }
                                val border = when (tone) {
                                    GalleryTagClassifier.TagVisualTone.FORMAT -> fluent.accent.copy(alpha = 0.45f)
                                    GalleryTagClassifier.TagVisualTone.WARNING -> fluent.warning.copy(alpha = 0.5f)
                                    GalleryTagClassifier.TagVisualTone.AVOIDED -> fluent.danger.copy(alpha = 0.55f)
                                    GalleryTagClassifier.TagVisualTone.NEUTRAL -> fluent.border
                                }
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onTagClick(tag) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = bg,
                                    border = BorderStroke(1.dp, border)
                                ) {
                                    Text(
                                        text = if (tag.count > 0) "${tag.name} (${tag.count})" else tag.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.textPrimary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PagePreviewThumb(
    page: Page,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    var retryNonce by remember(page.index, page.imageUrl, page.localPath) { mutableIntStateOf(0) }
    var loadState by remember(page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val model = remember(page.localPath, page.thumbUrl, page.imageUrl) {
        page.localPath?.let(::File) ?: page.thumbUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
    }
    val ratio = remember(page.width, page.height) {
        if (page.width > 0 && page.height > 0) {
            (page.width.toFloat() / page.height.toFloat()).coerceIn(0.45f, 1.8f)
        } else {
            100f / 140f
        }
    }
    val thumbRequest = remember(context, model, retryNonce) {
        ImageRequest.Builder(context)
            .data(model)
            .size(480, 672)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(if (retryNonce > 0) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
            .build()
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(10.dp))
            .background(fluent.sunken)
            .border(1.dp, fluent.border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = thumbRequest,
            contentDescription = "Page ${page.index}",
            contentScale = ContentScale.Fit,
            onState = { loadState = it },
            modifier = Modifier.fillMaxSize()
        )
        if (loadState is AsyncImagePainter.State.Error) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { retryNonce++ },
                shape = RoundedCornerShape(10.dp),
                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, fluent.accent)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = "Retry page ${page.index}",
                        tint = fluent.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Retry",
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textPrimary
                    )
                }
            }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp),
            shape = CircleShape,
            color = Color(0xB80E1117)
        ) {
            Text(
                text = "${page.index}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
