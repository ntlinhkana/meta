package com.kana.meta.data.cache

import android.content.Context
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.data.network.NetworkMonitor
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object CoverImageRequestFactory {
    const val COVER_WIDTH_PX: Int = 360
    const val COVER_HEIGHT_PX: Int = 504

    fun resolveDataModel(rawUrl: String): Any? {
        if (rawUrl.isBlank()) return null
        return when {
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
            rawUrl.startsWith("file://") || rawUrl.startsWith("content://") -> rawUrl
            else -> File(rawUrl)
        }
    }

    fun cacheKeyFor(rawUrl: String): String = "cover_$rawUrl"

    fun previewCacheKeyFor(galleryId: Int, pageIndex: Int, url: String): String =
        "preview_${galleryId}_${pageIndex}_${url.hashCode()}"

    fun build(context: Context, rawUrl: String): ImageRequest? {
        val model = resolveDataModel(rawUrl) ?: return null
        val key = cacheKeyFor(rawUrl)
        return ImageRequest.Builder(context)
            .data(model)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .size(COVER_WIDTH_PX, COVER_HEIGHT_PX)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .build()
    }

    fun buildPreviewThumb(context: Context, galleryId: Int, pageIndex: Int, rawUrl: String): ImageRequest? {
        val model = resolveDataModel(rawUrl) ?: return null
        val key = previewCacheKeyFor(galleryId, pageIndex, rawUrl)
        return ImageRequest.Builder(context)
            .data(model)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .size(COVER_WIDTH_PX, COVER_HEIGHT_PX)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .build()
    }
}

class FeedThumbnailPrefetcher(
    private val appContext: Context,
    private val imageLoader: ImageLoader,
    private val networkMonitor: NetworkMonitor
) {
    private val scopeBatches = ConcurrentHashMap<String, List<Pair<String, Disposable>>>()

    fun prefetchCovers(scopeKey: String, summaries: List<GallerySummary>) {
        if (networkMonitor.currentDataUsagePolicy() == DataUsageType.NONE) return
        val remoteUrls = summaries.mapNotNull { summary ->
            if (summary.isLocal) return@mapNotNull null
            val raw = summary.thumbnailUrl
            if (raw.startsWith("http://") || raw.startsWith("https://")) raw else null
        }.distinct()

        val activeSet = remoteUrls.toHashSet()
        scopeBatches[scopeKey]?.forEach { (url, disposable) ->
            if (url !in activeSet) {
                disposable.dispose()
            }
        }
        if (remoteUrls.isEmpty()) {
            scopeBatches.remove(scopeKey)
            return
        }

        val nextBatch = ArrayList<Pair<String, Disposable>>(remoteUrls.size)
        for (url in remoteUrls) {
            val req = CoverImageRequestFactory.build(appContext, url) ?: continue
            nextBatch.add(url to imageLoader.enqueue(req))
        }
        scopeBatches[scopeKey] = nextBatch
    }

    fun cancelScope(scopeKey: String) {
        scopeBatches.remove(scopeKey)?.forEach { (_, d) -> d.dispose() }
    }
}
