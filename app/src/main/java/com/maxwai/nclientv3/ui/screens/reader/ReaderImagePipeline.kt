package com.maxwai.nclientv3.ui.screens.reader

import android.content.Context
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Precision
import com.maxwai.nclientv3.core.model.Page
import java.io.File

object ReaderImageRequestFactory {

    fun cacheKeyFor(galleryId: Int, page: Page): String {
        val src = page.localPath ?: page.imageUrl
        return "meta_reader_${galleryId}_${page.index}_${src.hashCode()}"
    }

    fun buildRequest(
        context: Context,
        galleryId: Int,
        page: Page,
        maxWidthPx: Int = 1800,
        maxHeightPx: Int = 2800
    ): ImageRequest {
        val data: Any = page.localPath?.let(::File) ?: page.imageUrl
        val key = cacheKeyFor(galleryId, page)
        return ImageRequest.Builder(context)
            .data(data)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .size(maxWidthPx, maxHeightPx)
            .precision(Precision.INEXACT)
            .build()
    }
}

class ReaderPagePrefetcher(
    private val context: Context,
    private val imageLoader: ImageLoader
) {
    private val prefetchedKeys = HashSet<String>()

    fun prefetchWindow(
        galleryId: Int,
        pages: List<Page>,
        currentZeroBased: Int,
        offscreenAhead: Int
    ) {
        if (pages.isEmpty()) return
        val start = (currentZeroBased - 1).coerceAtLeast(0)
        val end = (currentZeroBased + offscreenAhead.coerceIn(1, 16)).coerceAtMost(pages.lastIndex)
        for (i in start..end) {
            val page = pages[i]
            val key = ReaderImageRequestFactory.cacheKeyFor(galleryId, page)
            if (prefetchedKeys.add(key)) {
                val request = ReaderImageRequestFactory.buildRequest(context, galleryId, page)
                imageLoader.enqueue(request)
            }
        }
    }

    fun clearHistory() {
        prefetchedKeys.clear()
    }
}
