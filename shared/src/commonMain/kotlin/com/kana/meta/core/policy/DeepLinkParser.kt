package com.kana.meta.core.policy

import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TagType
import com.kana.meta.core.util.UriParser

sealed interface DeepLinkTarget {
    data object Home : DeepLinkTarget
    data object Favorites : DeepLinkTarget
    data object Random : DeepLinkTarget
    data class Search(val query: String, val sort: SortType) : DeepLinkTarget
    data class TagFeed(val tagType: TagType, val tagSlug: String, val sort: SortType) : DeepLinkTarget
    data class GalleryDetail(val galleryId: Int) : DeepLinkTarget
    data class ReaderPage(val galleryId: Int, val pageOneBased: Int) : DeepLinkTarget
    data class ManageTags(val initialTabIndex: Int) : DeepLinkTarget
}

object DeepLinkParser {

    fun parse(rawUrl: String?): DeepLinkTarget? {
        if (rawUrl.isNullOrBlank()) return null
        val uri = UriParser.parse(rawUrl) ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase()

        val rawPathSegments = (uri.rawPath ?: "")
            .split('/')
            .filter { it.isNotBlank() }
            .map { UriParser.decodeUrlComponent(it) }

        val segments: List<String> = if (scheme == "meta") {
            val head = host?.takeIf { it.isNotBlank() }
            if (head != null) listOf(head) + rawPathSegments else rawPathSegments
        } else {
            if (host == null || !HostSecurityPolicy.isKnownNhentaiDomain(host)) return null
            rawPathSegments
        }

        val queryParams = parseQueryParams(uri.rawQuery)
        val sortFromQuery = SortType.findFromAddition(queryParams["sort"])

        if (segments.isEmpty()) return DeepLinkTarget.Home

        return when (segments[0].lowercase()) {
            "favorites" -> DeepLinkTarget.Favorites
            "random" -> DeepLinkTarget.Random
            "search" -> {
                val q = queryParams["q"] ?: queryParams["query"] ?: ""
                DeepLinkTarget.Search(q.trim(), sortFromQuery)
            }
            "g" -> {
                val id = segments.getOrNull(1)?.toIntOrNull() ?: return null
                if (id <= 0) return null
                val page = segments.getOrNull(2)?.toIntOrNull()
                if (page != null && page >= 1) {
                    DeepLinkTarget.ReaderPage(id, page)
                } else {
                    DeepLinkTarget.GalleryDetail(id)
                }
            }
            "tag" -> parseTagFeed(TagType.TAG, segments, sortFromQuery)
            "artist" -> parseTagFeed(TagType.ARTIST, segments, sortFromQuery)
            "character" -> parseTagFeed(TagType.CHARACTER, segments, sortFromQuery)
            "parody" -> parseTagFeed(TagType.PARODY, segments, sortFromQuery)
            "group" -> parseTagFeed(TagType.GROUP, segments, sortFromQuery)
            "language" -> parseTagFeed(TagType.LANGUAGE, segments, sortFromQuery)
            "category" -> parseTagFeed(TagType.CATEGORY, segments, sortFromQuery)
            "tags" -> DeepLinkTarget.ManageTags(1)
            "artists" -> DeepLinkTarget.ManageTags(2)
            "characters" -> DeepLinkTarget.ManageTags(3)
            "parodies" -> DeepLinkTarget.ManageTags(4)
            "groups" -> DeepLinkTarget.ManageTags(5)
            else -> DeepLinkTarget.Home
        }
    }

    private fun parseTagFeed(type: TagType, segments: List<String>, querySort: SortType): DeepLinkTarget? {
        val slug = segments.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val pathSort = segments.getOrNull(2)?.let { SortType.findFromAddition(it) }
        val sort = if (querySort != SortType.RECENT_ALL_TIME) querySort else (pathSort ?: SortType.RECENT_ALL_TIME)
        return DeepLinkTarget.TagFeed(type, slug.replace('-', ' '), sort)
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) {
                UriParser.decodeUrlComponent(pair.substring(0, eq))
            } else {
                UriParser.decodeUrlComponent(pair)
            }
            val value = if (eq >= 0) UriParser.decodeUrlComponent(pair.substring(eq + 1)) else ""
            if (key.isNotEmpty()) result[key] = value
        }
        return result
    }
}
