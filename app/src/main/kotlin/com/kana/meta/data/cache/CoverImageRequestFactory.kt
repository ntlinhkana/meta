package com.kana.meta.data.cache

import android.content.Context
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.network.NetworkMonitor
import java.io.File
import java.util.concurrent.ConcurrentHashMap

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
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
            rawUrl.startsWith("file://") || rawUrl.startsWith("content://") -> rawUrl
            ArchivePageUri.isArchiveUri(rawUrl) -> rawUrl
            else -> File(rawUrl)
        }
    }

    fun cacheKeyFor(rawUrl: String): String = "cover_$rawUrl"

    fun previewCacheKeyFor(galleryId: Int, pageIndex: Int, url: String): String =
        "preview_${galleryId}_${pageIndex}_${url.hashCode()}"

    fun build(context: Context, rawUrl: String): ImageRequest? {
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
        context: Context,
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
    private val appContext: Context,
    private val imageLoader: ImageLoader,
    private val networkMonitor: NetworkMonitor,
    private val localCoverProvider: (Int) -> File? = { null }
) {
    private val batchLock = Any()
    private val scopeBatches = ConcurrentHashMap<String, HashMap<String, Disposable>>()

    fun prefetchCovers(
        scopeKey: String,
        summaries: List<GallerySummary>,
        retainExisting: Boolean = false
    ) {
        if (networkMonitor.currentDataUsagePolicy() == DataUsageType.NONE) return
        val remoteUrls = ArrayList<String>(summaries.size)
        val activeSet = HashSet<String>(summaries.size * 2)
        for (summary in summaries) {
            if (summary.isLocal || localCoverProvider(summary.id) != null) continue
            val raw = summary.thumbnailUrl
            if ((raw.startsWith("http://") || raw.startsWith("https://")) && activeSet.add(raw)) {
                remoteUrls.add(raw)
            }
        }

        val previous: HashMap<String, Disposable>?
        synchronized(batchLock) {
            previous = scopeBatches[scopeKey]
            if (remoteUrls.isEmpty()) {
                if (!retainExisting) {
                    scopeBatches.remove(scopeKey)?.values?.forEach { it.dispose() }
                }
                return
            }
        }

        val reusable = HashMap<String, Disposable>(remoteUrls.size + (previous?.size ?: 0))
        if (previous != null) {
            for ((url, disposable) in previous) {
                if ((retainExisting || url in activeSet) && !disposable.isDisposed) {
                    reusable[url] = disposable
                } else {
                    disposable.dispose()
                }
            }
        }

        val memCache = imageLoader.memoryCache
        val nextBatch = HashMap<String, Disposable>(reusable)
        for (url in remoteUrls) {
            val existing = reusable[url]
            if (existing != null) {
                nextBatch[url] = existing
                continue
            }
            if (memCache != null && memCache[MemoryCache.Key(CoverImageRequestFactory.cacheKeyFor(url))] != null) {
                continue
            }
            val req = CoverImageRequestFactory.build(appContext, url) ?: continue
            nextBatch[url] = imageLoader.enqueue(req)
        }
        synchronized(batchLock) {
            val replaced = scopeBatches.put(scopeKey, nextBatch)
            if (replaced != null && replaced !== previous) {
                for ((url, disposable) in replaced) {
                    if (nextBatch[url] !== disposable) {
                        disposable.dispose()
                    }
                }
            }
        }
    }

    fun cancelScope(scopeKey: String) {
        val removed = synchronized(batchLock) { scopeBatches.remove(scopeKey) }
        removed?.values?.forEach { it.dispose() }
    }
}
