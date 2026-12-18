package com.kana.meta.data.cache

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.network.NetworkMonitor
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import okio.Path
import okio.Path.Companion.toPath

object CoverImageRequestFactory {
    const val COVER_WIDTH_PX: Int = 360
    const val COVER_HEIGHT_PX: Int = 504

    fun isLocalSource(rawUrl: String): Boolean {
        if (rawUrl.isBlank()) return false
        return !rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")
    }

    fun resolveDataModel(rawUrl: String): Any? {
        if (rawUrl.isBlank()) return null
        return when {
            ArchivePageUri.isArchiveUri(rawUrl) -> rawUrl
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
            rawUrl.startsWith("file://") || rawUrl.startsWith("content://") -> rawUrl
            else -> rawUrl.toPath()
        }
    }

    fun cacheKeyFor(rawUrl: String): String = "cover_$rawUrl"

    fun previewCacheKeyFor(galleryId: Int, pageIndex: Int, url: String): String =
        "preview_${galleryId}_${pageIndex}_${url.hashCode()}"

    fun build(
        context: PlatformContext = PlatformCoilSupport.platformContext(),
        rawUrl: String
    ): ImageRequest? {
        val model = resolveDataModel(rawUrl) ?: return null
        val localSource = isLocalSource(rawUrl)
        val key = cacheKeyFor(rawUrl)
        return ImageRequest.Builder(context)
            .data(model)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(if (localSource) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .size(COVER_WIDTH_PX, COVER_HEIGHT_PX)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .build()
    }

    fun buildPreviewThumb(
        context: PlatformContext = PlatformCoilSupport.platformContext(),
        galleryId: Int,
        pageIndex: Int,
        rawUrl: String,
        diskOnlyPreload: Boolean = false
    ): ImageRequest? {
        val model = resolveDataModel(rawUrl) ?: return null
        val localSource = isLocalSource(rawUrl)
        if (localSource && diskOnlyPreload) return null
        val key = previewCacheKeyFor(galleryId, pageIndex, rawUrl)
        return ImageRequest.Builder(context)
            .data(model)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .memoryCachePolicy(if (diskOnlyPreload) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .diskCachePolicy(if (localSource) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .size(COVER_WIDTH_PX, COVER_HEIGHT_PX)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .apply {
                if (diskOnlyPreload) {
                    extras[DISK_ONLY_PRELOAD_EXTRA] = true
                }
            }
            .build()
    }
}

class FeedThumbnailPrefetcher(
    private val imageLoader: ImageLoader,
    private val networkMonitor: NetworkMonitor,
    private val localCoverProvider: (Int) -> Path? = { null },
    private val platformContext: PlatformContext = PlatformCoilSupport.platformContext()
) {
    private val lock = PlatformLock()
    private val scopeBatches = HashMap<String, List<Pair<String, Disposable>>>()

    fun prefetchCovers(
        scopeKey: String,
        summaries: List<GallerySummary>,
        retainExisting: Boolean = false
    ) {
        if (networkMonitor.currentDataUsagePolicy() == DataUsageType.NONE) return
        val remoteUrls = summaries.mapNotNull { summary ->
            if (summary.isLocal || localCoverProvider(summary.id) != null) return@mapNotNull null
            val raw = summary.thumbnailUrl
            if (raw.startsWith("http://") || raw.startsWith("https://")) raw else null
        }.distinct()

        val activeSet = remoteUrls.toHashSet()
        val prevBatch = lock.withLock { scopeBatches[scopeKey] }.orEmpty()
        if (!retainExisting) {
            prevBatch.forEach { (url, disposable) ->
                if (url !in activeSet) {
                    disposable.dispose()
                }
            }
            if (remoteUrls.isEmpty()) {
                lock.withLock { scopeBatches.remove(scopeKey) }
                return
            }
        } else if (remoteUrls.isEmpty()) {
            return
        }

        val prevByUrl = HashMap<String, Disposable>(prevBatch.size)
        for ((url, disposable) in prevBatch) {
            prevByUrl[url] = disposable
        }
        val nextBatch = ArrayList<Pair<String, Disposable>>(
            if (retainExisting) prevBatch.size + remoteUrls.size else remoteUrls.size
        )
        if (retainExisting) {
            nextBatch.addAll(prevBatch)
        }
        for (url in remoteUrls) {
            if (retainExisting && prevByUrl.containsKey(url)) continue
            val req = CoverImageRequestFactory.build(platformContext, url) ?: continue
            nextBatch.add(url to imageLoader.enqueue(req))
        }
        lock.withLock { scopeBatches[scopeKey] = nextBatch }
    }

    fun cancelScope(scopeKey: String) {
        val prev = lock.withLock { scopeBatches.remove(scopeKey) }
        prev?.forEach { (_, d) -> d.dispose() }
    }
}
