package com.kana.meta.ui.navigation

import com.kana.meta.core.model.SortType
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

object MetaRoutes {
    const val PIN_LOCK = "pin_lock"
    const val ONBOARDING = "onboarding"
    const val MAIN_SHELL = "main_shell"
    const val SEARCH = "search?query={query}&sort={sort}&advanced={advanced}&scope={scope}"
    const val FEED_SUB = "feed_sub?query={query}&sort={sort}&title={title}"
    const val GALLERY_DETAIL = "gallery/{id}?localPath={localPath}&randomMode={randomMode}"
    const val RELATED_GALLERIES = "related/{id}?title={title}"
    const val READER = "reader/{id}?page={page}&localPath={localPath}&protectedJump={protectedJump}"
    const val MANAGE_TAGS = "manage_tags"
    const val COMMENTS = "comments/{id}?title={title}"
    const val USER_PROFILE = "profile/{userId}?slug={slug}&username={username}"
    const val STATUS_VIEWER = "status_viewer?statusName={statusName}"
    const val STATUS_MANAGER = "status_manager"
    const val HISTORY = "history"
    const val READING_INSIGHTS = "reading_insights"
    const val LOGIN_PATTERN = "login?register={register}"
    const val LOGIN = "login"
    const val API_KEY = "api_key"

    private const val B64_PREFIX = "b64_"

    @OptIn(ExperimentalEncodingApi::class)
    private val urlSafeNoPad = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    @OptIn(ExperimentalEncodingApi::class)
    private val urlSafeDecoder = Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

    @OptIn(ExperimentalEncodingApi::class)
    fun encodeArg(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return B64_PREFIX + urlSafeNoPad.encode(raw.encodeToByteArray())
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun decodeArg(encoded: String?): String {
        if (encoded.isNullOrEmpty()) return ""
        if (!encoded.startsWith(B64_PREFIX)) return encoded
        val payload = encoded.substring(B64_PREFIX.length)
        return runCatching {
            urlSafeDecoder.decode(payload).decodeToString()
        }.getOrDefault(encoded)
    }

    fun search(
        query: String = "",
        sort: SortType = SortType.RECENT_ALL_TIME,
        openAdvanced: Boolean = false,
        initialScope: String = "ONLINE"
    ): String {
        return "search?query=${encodeArg(query)}&sort=${sort.prefValue}&advanced=$openAdvanced&scope=${encodeArg(initialScope)}"
    }

    fun feedSub(
        query: String,
        sort: SortType = SortType.RECENT_ALL_TIME,
        title: String = query
    ): String {
        return "feed_sub?query=${encodeArg(query)}&sort=${sort.prefValue}&title=${encodeArg(title)}"
    }

    fun galleryDetail(
        id: Int,
        localPath: String? = null,
        randomMode: String = "NONE"
    ): String {
        return "gallery/$id?localPath=${encodeArg(localPath)}&randomMode=$randomMode"
    }

    fun relatedGalleries(id: Int, title: String = "Related"): String {
        return "related/$id?title=${encodeArg(title)}"
    }

    fun reader(
        id: Int,
        page: Int = 1,
        localPath: String? = null,
        protectedJump: Boolean = false
    ): String {
        return "reader/$id?page=${page.coerceAtLeast(1)}&localPath=${encodeArg(localPath)}&protectedJump=$protectedJump"
    }

    fun comments(id: Int, title: String = "Comments"): String {
        return "comments/$id?title=${encodeArg(title)}"
    }

    fun userProfile(userId: Int, slug: String, username: String = slug): String {
        return "profile/$userId?slug=${encodeArg(slug)}&username=${encodeArg(username)}"
    }

    fun statusViewer(statusName: String = ""): String {
        return "status_viewer?statusName=${encodeArg(statusName)}"
    }

    fun login(register: Boolean = false): String {
        return "login?register=$register"
    }
}
