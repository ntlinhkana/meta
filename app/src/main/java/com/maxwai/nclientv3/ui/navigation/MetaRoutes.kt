package com.maxwai.nclientv3.ui.navigation

import android.net.Uri
import com.maxwai.nclientv3.core.model.SortType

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

    fun search(
        query: String = "",
        sort: SortType = SortType.RECENT_ALL_TIME,
        openAdvanced: Boolean = false
    ): String {
        val encQ = Uri.encode(query)
        return "search?query=$encQ&sort=${sort.prefValue}&advanced=$openAdvanced"
    }

    fun feedSub(
        query: String,
        sort: SortType = SortType.RECENT_ALL_TIME,
        title: String = query
    ): String {
        return "feed_sub?query=${Uri.encode(query)}&sort=${sort.prefValue}&title=${Uri.encode(title)}"
    }

    fun galleryDetail(
        id: Int,
        localPath: String? = null,
        randomMode: String = "NONE"
    ): String {
        val encLocal = Uri.encode(localPath.orEmpty())
        return "gallery/$id?localPath=$encLocal&randomMode=$randomMode"
    }

    fun relatedGalleries(id: Int, title: String = "Related"): String {
        return "related/$id?title=${Uri.encode(title)}"
    }

    fun reader(
        id: Int,
        page: Int = 1,
        localPath: String? = null
    ): String {
        val encLocal = Uri.encode(localPath.orEmpty())
        return "reader/$id?page=${page.coerceAtLeast(1)}&localPath=$encLocal"
    }

    fun comments(id: Int, title: String = "Comments"): String {
        return "comments/$id?title=${Uri.encode(title)}"
    }

    fun userProfile(userId: Int, slug: String, username: String = slug): String {
        return "profile/$userId?slug=${Uri.encode(slug)}&username=${Uri.encode(username)}"
    }

    fun statusViewer(statusName: String = ""): String {
        return "status_viewer?statusName=${Uri.encode(statusName)}"
    }
}
