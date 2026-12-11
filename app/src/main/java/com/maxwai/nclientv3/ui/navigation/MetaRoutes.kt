package com.maxwai.nclientv3.ui.navigation

import com.maxwai.nclientv3.core.model.SortType
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object MetaRoutes {
    const val PIN_LOCK = "pin_lock"
    const val ONBOARDING = "onboarding"
    const val MAIN_SHELL = "main_shell"
    const val SEARCH = "search?query={query}&sort={sort}&advanced={advanced}"
    const val FEED_SUB = "feed_sub?query={query}&sort={sort}&title={title}"
    const val GALLERY_DETAIL = "gallery/{id}?localPath={localPath}&randomMode={randomMode}"
    const val RELATED_GALLERIES = "related/{id}?title={title}"
    const val READER = "reader/{id}?page={page}&localPath={localPath}"
    const val MANAGE_TAGS = "manage_tags"
    const val COMMENTS = "comments/{id}?title={title}"
    const val USER_PROFILE = "profile/{userId}?slug={slug}&username={username}"
    const val STATUS_VIEWER = "status_viewer?statusName={statusName}"
    const val STATUS_MANAGER = "status_manager"
    const val HISTORY = "history"
    const val LOGIN = "login"
    const val API_KEY = "api_key"

    private fun enc(raw: String): String {
        if (raw.isEmpty()) return ""
        return URLEncoder.encode(raw, StandardCharsets.UTF_8.name())
    }

    fun search(
        query: String = "",
        sort: SortType = SortType.RECENT_ALL_TIME,
        openAdvanced: Boolean = false
    ): String {
        return "search?query=${enc(query)}&sort=${sort.prefValue}&advanced=$openAdvanced"
    }

    fun feedSub(
        query: String,
        sort: SortType = SortType.RECENT_ALL_TIME,
        title: String = query
    ): String {
        return "feed_sub?query=${enc(query)}&sort=${sort.prefValue}&title=${enc(title)}"
    }

    fun galleryDetail(
        id: Int,
        localPath: String? = null,
        randomMode: String = "NONE"
    ): String {
        return "gallery/$id?localPath=${enc(localPath.orEmpty())}&randomMode=$randomMode"
    }

    fun relatedGalleries(id: Int, title: String = "Related"): String {
        return "related/$id?title=${enc(title)}"
    }

    fun reader(
        id: Int,
        page: Int = 1,
        localPath: String? = null
    ): String {
        return "reader/$id?page=${page.coerceAtLeast(1)}&localPath=${enc(localPath.orEmpty())}"
    }

    fun comments(id: Int, title: String = "Comments"): String {
        return "comments/$id?title=${enc(title)}"
    }

    fun userProfile(userId: Int, slug: String, username: String = slug): String {
        return "profile/$userId?slug=${enc(slug)}&username=${enc(username)}"
    }

    fun statusViewer(statusName: String = ""): String {
        return "status_viewer?statusName=${enc(statusName)}"
    }
}
