package com.kana.meta.data.network

import com.kana.meta.core.model.ActiveSessionItem
import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.model.AuthUserInfo
import com.kana.meta.core.model.CaptchaInfo
import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.PowChallenge
import com.kana.meta.core.model.Ranges
import com.kana.meta.core.model.RecentCommentItem
import com.kana.meta.core.model.RecentFavoriteItem
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.model.UserProfileData
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.ApiRequestPriority
import com.kana.meta.core.policy.NhentaiRateLimitInterceptor
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.RateLimitBucket
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.runSuspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CommentsPage(
    val comments: List<CommentItem>,
    val page: Int,
    val totalPages: Int,
    val totalCount: Int
)

data class AccountIdentity(
    val username: String,
    val id: Int,
    val slug: String,
    val avatarUrl: String?
)

data class FavoriteWriteResult(
    val statusCode: Int,
    val ok: Boolean,
    val retryAfterSeconds: Int? = null
)

class NhentaiApi(
    private val client: OkHttpClient,
    private val tagResolver: (suspend (Collection<Int>) -> Map<Int, Tag>)? = null,
    private val authClient: OkHttpClient = client,
    private val exactTagIdLookup: (suspend (TagType, String) -> Int)? = null,
    private val speculativeHeadroomCheck: ((RateLimitBucket) -> Boolean)? = null
) {
    fun hasSpeculativeHeadroom(bucket: RateLimitBucket): Boolean {
        return speculativeHeadroomCheck?.invoke(bucket) ?: true
    }
    private class InFlightGet(
        val deferred: CompletableDeferred<String>,
        val allowInteractiveChallenge: Boolean,
        val priority: ApiRequestPriority,
        val waiters: AtomicInteger = AtomicInteger(1)
    ) {
        @Volatile
        var job: Job? = null
    }

    private val singleFlightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightStringGets = ConcurrentHashMap<String, InFlightGet>()

    suspend fun fetchHomeFeed(
        page: Int,
        sort: SortType,
        feedLanguage: Language,
        globalTags: List<Tag>,
        titleType: TitleType
    ): FeedPage {
        if (globalTags.isEmpty()) {
            val langTagId = when (feedLanguage) {
                Language.ENGLISH -> SpecialTagIds.LANGUAGE_ENGLISH
                Language.JAPANESE -> SpecialTagIds.LANGUAGE_JAPANESE
                Language.CHINESE -> SpecialTagIds.LANGUAGE_CHINESE
                Language.ALL, Language.UNKNOWN -> 0
            }
            if (langTagId > 0) {
                return fetchTaggedGalleries(
                    tagId = langTagId,
                    sort = sort,
                    page = page,
                    perPage = 25,
                    titleType = titleType
                )
            }
            if (sort == SortType.RECENT_ALL_TIME) {
                val url = "${UrlUtils.apiBaseUrl()}galleries".toHttpUrl().newBuilder()
                    .addQueryParameter("page", page.coerceAtLeast(1).toString())
                    .build()
                return fetchGalleryList(url.toString(), page, titleType)
            }
        }
        val clauses = mutableListOf<String>()
        feedLanguage.queryTag?.let(clauses::add)
        for (t in globalTags) clauses.add(t.toQueryTag())
        val query = if (clauses.isEmpty()) "-nclientv3" else clauses.joinToString(" ")
        return searchGalleries(query, page, sort, titleType)
    }

    suspend fun fetchTaggedGalleries(
        tagId: Int,
        sort: SortType,
        page: Int,
        perPage: Int = 25,
        titleType: TitleType,
        allowInteractiveChallenge: Boolean = true,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): FeedPage {
        val urlBuilder = "${UrlUtils.apiBaseUrl()}galleries/tagged".toHttpUrl().newBuilder()
            .addQueryParameter("tag_id", tagId.toString())
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .addQueryParameter("per_page", perPage.coerceIn(1, 100).toString())
            .addQueryParameter("sort", sort.urlAddition ?: "date")
        return fetchGalleryList(
            url = urlBuilder.build().toString(),
            page = page,
            titleType = titleType,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        )
    }

    suspend fun searchGalleries(
        rawQuery: String,
        page: Int,
        sort: SortType,
        titleType: TitleType,
        extraTags: List<Tag> = emptyList(),
        ranges: Ranges? = null,
        allowInteractiveChallenge: Boolean = true,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): FeedPage {
        val trimmed = FormattingUtils.cleanLegacySearchHistoryEntry(rawQuery)
        val singleClause = OnlineQueryCompiler.extractSinglePositiveTagClause(
            rawQuery = trimmed,
            extraTags = extraTags,
            ranges = ranges
        )
        if (singleClause != null) {
            val (tagType, tagName) = singleClause
            val resolvedTagId = if (tagType == TagType.LANGUAGE) {
                val known = OnlineQueryCompiler.resolveKnownLanguageTagId(tagName)
                if (known > 0) known else (exactTagIdLookup?.invoke(tagType, tagName) ?: 0)
            } else {
                exactTagIdLookup?.invoke(tagType, tagName) ?: 0
            }
            if (resolvedTagId > 0) {
                return fetchTaggedGalleries(
                    tagId = resolvedTagId,
                    sort = sort,
                    page = page,
                    perPage = 25,
                    titleType = titleType,
                    allowInteractiveChallenge = allowInteractiveChallenge,
                    priority = priority
                )
            }
        }
        val parts = mutableListOf<String>()
        if (trimmed.isNotEmpty()) parts.add(trimmed)
        for (t in extraTags) parts.add(t.toQueryTag())
        ranges?.takeIf { !it.isDefault }?.toQuery()?.takeIf { it.isNotBlank() }?.let(parts::add)
        val finalQuery = parts.joinToString(" ").ifBlank { "-nclientv3" }

        val urlBuilder = "${UrlUtils.apiBaseUrl()}search".toHttpUrl().newBuilder()
            .addQueryParameter("query", finalQuery)
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
        sort.urlAddition?.let { urlBuilder.addQueryParameter("sort", it) }
        return fetchGalleryList(
            url = urlBuilder.build().toString(),
            page = page,
            titleType = titleType,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        )
    }

    suspend fun fetchGalleryDetail(
        id: Int,
        includeRelatedAndFav: Boolean = true,
        allowInteractiveChallenge: Boolean = true,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): GalleryDetail =
        withContext(Dispatchers.IO) {
            val urlBuilder = "${UrlUtils.apiBaseUrl()}galleries/$id".toHttpUrl().newBuilder()
            if (includeRelatedAndFav) {
                urlBuilder.addQueryParameter("include", "comments,related,favorite")
            }
            val body = executeStringGet(
                url = urlBuilder.build().toString(),
                allowInteractiveChallenge = allowInteractiveChallenge,
                priority = priority
            )
            val obj = JSONObject(body)
            if (obj.has("error")) throw IOException(obj.optString("error", "Gallery not found"))
            val relatedArr = obj.optJSONArray("related")
            val shouldHydrateRelated = relatedArr != null && relatedArr.length() > 0 &&
                (tagResolver != null || obj.optJSONArray("tags") != null)
            val detail = parseGalleryDetail(obj, parseRelated = !shouldHydrateRelated)
            if (!shouldHydrateRelated) {
                return@withContext detail
            }
            val hydratedRelated = hydrateSummaryArray(
                arr = relatedArr!!,
                titleType = TitleType.PRETTY,
                seedTags = detail.tags.allTags
            )
            detail.copy(related = hydratedRelated)
        }

    suspend fun requestGalleryArchiveDownloadUrl(
        galleryId: Int,
        formatExtension: String
    ): String? = withContext(Dispatchers.IO) {
        if (galleryId <= 0) return@withContext null
        val fmt = formatExtension.lowercase(java.util.Locale.ROOT)
        if (fmt != "cbz" && fmt != "zip") return@withContext null
        val url = "${UrlUtils.apiBaseUrl()}galleries/$galleryId/download".toHttpUrl().newBuilder()
            .addQueryParameter("format", fmt)
            .build()
        val req = Request.Builder()
            .url(url)
            .tag(InteractiveChallengePolicy::class.java, InteractiveChallengePolicy.BACKGROUND_SILENT)
            .post("".toRequestBody(null))
            .build()
        try {
            executeCall(req).use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body.string()
                if (body.isBlank()) return@use null
                val signedUrl = JSONObject(body).optString("url").trim()
                signedUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchRandomGallery(
        allowInteractiveChallenge: Boolean = true,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): GalleryDetail = withContext(Dispatchers.IO) {
        val randomBody = executeStringGet(
            url = "${UrlUtils.apiBaseUrl()}galleries/random",
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        )
        val id = JSONObject(randomBody).optInt("id", -1)
        if (id <= 0) throw IOException("Random endpoint returned invalid ID")
        fetchGalleryDetail(
            id = id,
            includeRelatedAndFav = true,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        )
    }

    suspend fun setOnlineFavoriteDetailed(
        galleryId: Int,
        favorite: Boolean,
        allowInteractiveChallenge: Boolean = true
    ): FavoriteWriteResult =
        withContext(Dispatchers.IO) {
            val url = "${UrlUtils.apiBaseUrl()}galleries/$galleryId/favorite"
            val req = Request.Builder()
                .url(url)
                .tag(InteractiveChallengePolicy::class.java, InteractiveChallengePolicy.of(allowInteractiveChallenge))
                .apply {
                    if (favorite) post("".toRequestBody(null)) else delete()
                }
                .build()
            executeCall(req).use { resp ->
                val code = resp.code
                val retryAfter = parseRetryAfterSeconds(resp.header("Retry-After"))
                val body = resp.body.string()
                val ok = if (resp.isSuccessful && body.isNotBlank()) {
                    runCatching { JSONObject(body).optBoolean("favorited", favorite) == favorite }.getOrDefault(true)
                } else {
                    false
                }
                FavoriteWriteResult(statusCode = code, ok = ok, retryAfterSeconds = retryAfter)
            }
        }

    suspend fun setOnlineFavorite(
        galleryId: Int,
        favorite: Boolean,
        allowInteractiveChallenge: Boolean = true
    ): Pair<Int, Boolean> {
        val res = setOnlineFavoriteDetailed(galleryId, favorite, allowInteractiveChallenge)
        return res.statusCode to res.ok
    }

    suspend fun fetchRemoteFavoritesPage(
        page: Int,
        allowInteractiveChallenge: Boolean = true
    ): Triple<Int, Int, List<JSONObject>> =
        withContext(Dispatchers.IO) {
            val url = "${UrlUtils.apiBaseUrl()}favorites".toHttpUrl().newBuilder()
                .addQueryParameter("page", page.coerceAtLeast(1).toString())
                .build()
            val req = Request.Builder()
                .url(url)
                .tag(InteractiveChallengePolicy::class.java, InteractiveChallengePolicy.of(allowInteractiveChallenge))
                .get()
                .build()
            executeCall(req).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    throw buildApiException(resp, body)
                }
                val root = JSONObject(body)
                val resultArr = root.optJSONArray("result") ?: JSONArray()
                val items = ArrayList<JSONObject>(resultArr.length())
                for (i in 0 until resultArr.length()) {
                    resultArr.optJSONObject(i)?.let(items::add)
                }
                val numPages = UrlUtils.computePageCount(
                    numPages = root.optInt("num_pages", 0),
                    total = root.optInt("total", 0),
                    perPage = root.optInt("per_page", 25),
                    currentPage = page
                )
                Triple(resp.code, numPages, items)
            }
        }

    suspend fun validateApiKey(candidateKey: String): Boolean = withContext(Dispatchers.IO) {
        val url = "${UrlUtils.apiBaseUrl()}user"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Key ${candidateKey.trim()}")
            .get()
            .build()
        executeCall(req).use { it.isSuccessful }
    }

    suspend fun fetchCaptchaInfo(): CaptchaInfo = withContext(Dispatchers.IO) {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}captcha")
        val obj = JSONObject(body)
        CaptchaInfo(
            provider = obj.optString("provider").trim(),
            siteKey = obj.optString("site_key").trim()
        )
    }

    suspend fun fetchPowChallenge(action: String? = null): PowChallenge = withContext(Dispatchers.IO) {
        val urlBuilder = "${UrlUtils.apiBaseUrl()}pow".toHttpUrl().newBuilder()
        if (!action.isNullOrBlank()) {
            urlBuilder.addQueryParameter("action", action)
        }
        val body = executeStringGet(urlBuilder.build().toString())
        val obj = JSONObject(body)
        PowChallenge(
            challenge = obj.optString("challenge").trim(),
            difficulty = obj.optInt("difficulty", 0)
        )
    }

    suspend fun login(
        username: String,
        password: String,
        powChallenge: String,
        powNonce: String,
        captchaResponse: String
    ): AuthSessionPayload = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("username", username.trim())
            put("password", password)
            put("pow_challenge", powChallenge)
            put("pow_nonce", powNonce)
            put("captcha_response", captchaResponse)
        }
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}auth/login", payload, useAuthClient = true)
        parseAuthSessionPayload(JSONObject(body))
            ?: throw MetaApiException(MetaApiError.ServerError(200, "Invalid login response from server"))
    }

    suspend fun register(
        username: String,
        email: String,
        password: String,
        powChallenge: String,
        powNonce: String,
        captchaResponse: String
    ): AuthSessionPayload = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("username", username.trim())
            put("email", email.trim())
            put("password", password)
            put("pow_challenge", powChallenge)
            put("pow_nonce", powNonce)
            put("captcha_response", captchaResponse)
        }
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}auth/register", payload, useAuthClient = true)
        parseAuthSessionPayload(JSONObject(body))
            ?: throw MetaApiException(MetaApiError.ServerError(200, "Invalid registration response from server"))
    }

    suspend fun refreshSession(refreshToken: String): AuthSessionPayload = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("refresh_token", refreshToken.trim())
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}auth/refresh", payload, useAuthClient = true)
        parseAuthSessionPayload(JSONObject(body))
            ?: throw MetaApiException(MetaApiError.ServerError(200, "Invalid refresh response from server"))
    }

    suspend fun logoutSession(accessToken: String, refreshToken: String): Boolean = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("refresh_token", refreshToken.trim())
        val req = Request.Builder()
            .url("${UrlUtils.apiBaseUrl()}auth/logout")
            .header("Authorization", "User ${accessToken.trim()}")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeCall(req, targetClient = authClient).use { it.isSuccessful }
    }

    suspend fun fetchCurrentUser(allowInteractiveChallenge: Boolean = true): AuthUserInfo = withContext(Dispatchers.IO) {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}user", allowInteractiveChallenge = allowInteractiveChallenge)
        parseAuthUserInfo(JSONObject(body))
    }

    suspend fun fetchActiveSessions(allowInteractiveChallenge: Boolean = true): List<ActiveSessionItem> = withContext(Dispatchers.IO) {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}auth/sessions", allowInteractiveChallenge = allowInteractiveChallenge)
        val arr = JSONArray(body)
        val out = ArrayList<ActiveSessionItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            out.add(
                ActiveSessionItem(
                    id = id,
                    createdAtSeconds = obj.optLong("created_at", 0L),
                    expiresAtSeconds = obj.optLong("expires_at", 0L),
                    ipAddress = obj.optString("ip_address").takeIf { it.isNotBlank() && it != "null" },
                    userAgent = obj.optString("user_agent").takeIf { it.isNotBlank() && it != "null" },
                    current = obj.optBoolean("current", false)
                )
            )
        }
        out
    }

    suspend fun revokeSession(sessionId: String): Boolean = withContext(Dispatchers.IO) {
        val url = "${UrlUtils.apiBaseUrl()}auth/sessions".toHttpUrl().newBuilder()
            .addPathSegment(sessionId.trim())
            .build()
        val req = Request.Builder()
            .url(url)
            .delete()
            .build()
        executeCall(req).use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                throw buildApiException(resp, body)
            }
            true
        }
    }

    suspend fun postComment(
        galleryId: Int,
        commentBody: String,
        powChallenge: String,
        powNonce: String,
        captchaResponse: String?
    ): CommentItem = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("body", commentBody.trim())
            put("pow_challenge", powChallenge)
            put("pow_nonce", powNonce)
            if (!captchaResponse.isNullOrBlank()) {
                put("captcha_response", captchaResponse)
            } else {
                put("captcha_response", JSONObject.NULL)
            }
        }
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}galleries/$galleryId/comments", payload)
        val obj = JSONObject(body)
        val poster = obj.optJSONObject("poster")
        val rawPostDate = obj.optLong("post_date", 0L)
        val postMillis = if (rawPostDate in 1L..9_999_999_999L) rawPostDate * 1000L else rawPostDate
        CommentItem(
            id = obj.optInt("id", 0),
            galleryId = obj.optInt("gallery_id", galleryId),
            posterId = poster?.optInt("id", -1) ?: -1,
            posterUsername = poster?.optString("username").orEmpty().ifBlank { "Anonymous" },
            posterSlug = poster?.optString("slug").orEmpty(),
            posterAvatarUrl = UrlUtils.normalizeAvatarUrl(poster?.optString("avatar_url")),
            isStaff = poster?.optBoolean("is_staff", false) ?: false,
            isSuperuser = poster?.optBoolean("is_superuser", false) ?: false,
            postDateMillis = postMillis,
            body = obj.optString("body").orEmpty()
        )
    }

    suspend fun fetchComments(galleryId: Int, page: Int = 1): CommentsPage = withContext(Dispatchers.IO) {
        val url = "${UrlUtils.apiBaseUrl()}galleries/$galleryId/comments".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .addQueryParameter("per_page", "50")
            .build()
        val body = executeStringGet(url.toString())
        val trimmed = body.trim()
        val arr: JSONArray
        var total = 0
        var totalPages = 1
        if (trimmed.startsWith("[")) {
            arr = JSONArray(trimmed)
            total = arr.length()
        } else {
            val root = JSONObject(trimmed)
            arr = root.optJSONArray("comments") ?: root.optJSONArray("result") ?: JSONArray()
            total = root.optInt("total", arr.length())
            val perPage = root.optInt("per_page", 50)
            totalPages = UrlUtils.computePageCount(root.optInt("num_pages", 0), total, perPage, page)
        }
        val items = ArrayList<CommentItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val poster = obj.optJSONObject("poster")
            val rawPostDate = obj.optLong("post_date", 0L)
            val postMillis = if (rawPostDate in 1L..9_999_999_999L) rawPostDate * 1000L else rawPostDate
            items.add(
                CommentItem(
                    id = obj.optInt("id", i),
                    galleryId = obj.optInt("gallery_id", galleryId),
                    posterId = poster?.optInt("id", -1) ?: -1,
                    posterUsername = poster?.optString("username").orEmpty().ifBlank { "Anonymous" },
                    posterSlug = poster?.optString("slug").orEmpty(),
                    posterAvatarUrl = UrlUtils.normalizeAvatarUrl(poster?.optString("avatar_url")),
                    isStaff = poster?.optBoolean("is_staff", false) ?: false,
                    isSuperuser = poster?.optBoolean("is_superuser", false) ?: false,
                    postDateMillis = postMillis,
                    body = obj.optString("body").orEmpty()
                )
            )
        }
        CommentsPage(items, page, totalPages, total)
    }

    suspend fun fetchCommentCount(galleryId: Int, allowInteractiveChallenge: Boolean = false): Int = withContext(Dispatchers.IO) {
        val body = executeStringGet(
            url = "${UrlUtils.apiBaseUrl()}galleries/$galleryId/comments/count",
            allowInteractiveChallenge = allowInteractiveChallenge
        )
        ApiErrorParser.parseCommentCount(body)
    }

    suspend fun fetchUserProfile(userId: Int, slug: String): UserProfileData = withContext(Dispatchers.IO) {
        val safeSlug = slug.ifBlank { "user" }
        val url = "${UrlUtils.apiBaseUrl()}users".toHttpUrl().newBuilder()
            .addPathSegment(userId.toString())
            .addPathSegment(safeSlug)
            .build()
        val body = executeStringGet(url.toString())
        val root = JSONObject(body)
        val rawJoin = root.optLong("date_joined", root.optLong("join_date", 0L))
        val joinMillis = if (rawJoin in 1L..9_999_999_999L) rawJoin * 1000L else rawJoin

        val favTagsArr = root.optJSONArray("favorite_tags") ?: JSONArray()
        val favTags = ArrayList<Tag>(favTagsArr.length())
        for (i in 0 until favTagsArr.length()) {
            val t = favTagsArr.optJSONObject(i) ?: continue
            favTags.add(
                Tag(
                    id = t.optInt("id", -1),
                    name = t.optString("name"),
                    count = t.optInt("count", 0),
                    type = TagType.fromSingleName(t.optString("type"))
                )
            )
        }

        val favsArr = root.optJSONArray("recent_favorites") ?: JSONArray()
        val recentFavs = ArrayList<RecentFavoriteItem>(favsArr.length())
        for (i in 0 until favsArr.length()) {
            val f = favsArr.optJSONObject(i) ?: continue
            val thumb = extractMediaPath(f, "thumbnail")
            recentFavs.add(
                RecentFavoriteItem(
                    id = f.optInt("id", -1),
                    mediaId = f.optString("media_id").toIntOrNull() ?: f.optInt("media_id", 0),
                    title = extractSummaryTitle(f, TitleType.PRETTY),
                    thumbnailUrl = UrlUtils.resolveV2MediaUrl(thumb, isFullPage = false),
                    pageCount = f.optInt("num_pages", 0)
                )
            )
        }

        val commArr = root.optJSONArray("recent_comments") ?: JSONArray()
        val recentComms = ArrayList<RecentCommentItem>(commArr.length())
        for (i in 0 until commArr.length()) {
            val c = commArr.optJSONObject(i) ?: continue
            val g = c.optJSONObject("gallery")
            val gThumb = g?.let { extractMediaPath(it, "thumbnail") }.orEmpty()
            val rawDate = c.optLong("post_date", 0L)
            val dateMillis = if (rawDate in 1L..9_999_999_999L) rawDate * 1000L else rawDate
            recentComms.add(
                RecentCommentItem(
                    commentId = c.optInt("id", i),
                    galleryId = c.optInt("gallery_id", g?.optInt("id", -1) ?: -1),
                    galleryTitle = g?.let { extractSummaryTitle(it, TitleType.PRETTY) }.orEmpty(),
                    galleryThumbUrl = if (gThumb.isNotBlank()) UrlUtils.resolveV2MediaUrl(gThumb, false) else null,
                    postDateMillis = dateMillis,
                    body = c.optString("body").orEmpty()
                )
            )
        }

        UserProfileData(
            id = root.optInt("id", userId),
            username = root.optString("username").ifBlank { slug },
            slug = root.optString("slug").ifBlank { slug },
            avatarUrl = UrlUtils.normalizeAvatarUrl(root.optString("avatar_url")),
            about = root.optString("about").orEmpty(),
            joinDateMillis = joinMillis,
            isStaff = root.optBoolean("is_staff", false),
            isSuperuser = root.optBoolean("is_superuser", false),
            favoriteTags = favTags,
            recentFavorites = recentFavs,
            recentComments = recentComms
        )
    }

    suspend fun fetchOnlineBlacklistIds(allowInteractiveChallenge: Boolean = false): Set<Int> = withContext(Dispatchers.IO) {
        val body = executeStringGet(
            url = "${UrlUtils.apiBaseUrl()}blacklist",
            allowInteractiveChallenge = allowInteractiveChallenge
        )
        val trimmed = body.trim()
        val ids = HashSet<Int>()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                val elem = arr.opt(i)
                when (elem) {
                    is Int -> ids.add(elem)
                    is JSONObject -> elem.optInt("id", -1).takeIf { it > 0 }?.let(ids::add)
                }
            }
        } else if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            val arr = obj.optJSONArray("blacklisted_tags") ?: obj.optJSONArray("tags") ?: obj.optJSONArray("ids") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val elem = arr.opt(i)
                when (elem) {
                    is Int -> ids.add(elem)
                    is JSONObject -> elem.optInt("id", -1).takeIf { it > 0 }?.let(ids::add)
                }
            }
        }
        ids
    }

    suspend fun updateOnlineBlacklist(tagId: Int, add: Boolean): Boolean = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("added", JSONArray().apply { if (add) put(tagId) })
            put("removed", JSONArray().apply { if (!add) put(tagId) })
        }
        val req = Request.Builder()
            .url("${UrlUtils.apiBaseUrl()}blacklist")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeCall(req).use { resp ->
            resp.isSuccessful && (resp.body.string().contains("true") || resp.code in 200..299)
        }
    }

    suspend fun fetchSignedInIdentity(allowInteractiveChallenge: Boolean = true): AccountIdentity? = withContext(Dispatchers.IO) {
        val user = fetchCurrentUser(allowInteractiveChallenge = allowInteractiveChallenge)
        AccountIdentity(
            username = user.username,
            id = user.id,
            slug = user.slug.ifBlank { user.username },
            avatarUrl = user.avatarUrl
        )
    }

    private suspend fun fetchGalleryList(
        url: String,
        page: Int,
        titleType: TitleType,
        allowInteractiveChallenge: Boolean = true,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): FeedPage =
        withContext(Dispatchers.IO) {
            val body = executeStringGet(
                url = url,
                allowInteractiveChallenge = allowInteractiveChallenge,
                priority = priority
            )
            val root = JSONObject(body)
            val arr = root.optJSONArray("result") ?: JSONArray()
            val list = hydrateSummaryArray(arr, titleType)
            val totalPages = UrlUtils.computePageCount(
                numPages = root.optInt("num_pages", 0),
                total = root.optInt("total", 0),
                perPage = root.optInt("per_page", 25),
                currentPage = page
            )
            FeedPage(list, page, totalPages)
        }

    private suspend fun hydrateSummaryArray(
        arr: JSONArray,
        titleType: TitleType,
        seedTags: Collection<Tag> = emptyList()
    ): List<GallerySummary> {
        val rawItems = ArrayList<JSONObject>(arr.length())
        val seededMap = if (seedTags.isNotEmpty()) {
            HashMap<Int, Tag>(seedTags.size * 2).apply {
                for (t in seedTags) {
                    if (t.id > 0) put(t.id, t)
                }
            }
        } else {
            emptyMap()
        }
        val neededTagIds = LinkedHashSet<Int>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            rawItems.add(item)
            val tagsArr = item.optJSONArray("tags")
            if (tagsArr == null || tagsArr.length() == 0) {
                val idsArr = item.optJSONArray("tag_ids")
                if (idsArr != null) {
                    for (j in 0 until idsArr.length()) {
                        val tid = idsArr.optInt(j, -1)
                        if (tid > 0 && tid !in seededMap) neededTagIds.add(tid)
                    }
                }
            }
        }
        val resolver = tagResolver
        val dbResolved = if (neededTagIds.isNotEmpty() && resolver != null) {
            runSuspendCatching { resolver.invoke(neededTagIds) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val resolvedTagMap = when {
            seededMap.isEmpty() -> dbResolved
            dbResolved.isEmpty() -> seededMap
            else -> HashMap<Int, Tag>(seededMap.size + dbResolved.size).apply {
                putAll(dbResolved)
                putAll(seededMap)
            }
        }
        val list = ArrayList<GallerySummary>(rawItems.size)
        for (item in rawItems) {
            list.add(parseSummaryItem(item, titleType, resolvedTagMap))
        }
        return list
    }

    fun parseSummaryItem(
        obj: JSONObject,
        titleType: TitleType,
        resolvedTagMap: Map<Int, Tag> = emptyMap()
    ): GallerySummary {
        val id = obj.optInt("id", -1)
        val mediaId = obj.optString("media_id").toIntOrNull() ?: obj.optInt("media_id", 0)
        val thumbPath = extractMediaPath(obj, "thumbnail")
        val thumbUrl = if (thumbPath.isNotBlank()) {
            UrlUtils.resolveV2MediaUrl(thumbPath, isFullPage = false)
        } else if (mediaId > 0) {
            "https://${UrlUtils.thumbHost()}/galleries/$mediaId/thumb.jpg"
        } else {
            ""
        }
        val flatTags = parseTagsToList(obj.optJSONArray("tags"))
        val rawTagIds = extractTagIds(obj.optJSONArray("tag_ids"))
        if (flatTags.isEmpty() && rawTagIds.isNotEmpty() && resolvedTagMap.isNotEmpty()) {
            for (tid in rawTagIds) {
                resolvedTagMap[tid]?.let(flatTags::add)
            }
        }
        val titleObj = obj.optJSONObject("title")
        val rawEng = UrlUtils.unescapeUnicode(titleObj?.optString("english").orEmpty().ifBlank { obj.optString("english_title") })
        val rawJp = UrlUtils.unescapeUnicode(titleObj?.optString("japanese").orEmpty().ifBlank { obj.optString("japanese_title") })
        val rawPretty = UrlUtils.unescapeUnicode(titleObj?.optString("pretty").orEmpty().ifBlank { rawEng.ifBlank { rawJp } })

        var hasCreator = false
        for (t in flatTags) {
            if (t.type == TagType.ARTIST || t.type == TagType.GROUP) {
                hasCreator = true
                break
            }
        }
        if (!hasCreator) {
            val bracketTags = parseCreatorBracketFallback(rawEng.ifBlank { rawJp })
            if (bracketTags.isNotEmpty()) {
                flatTags.addAll(bracketTags)
            }
        }
        val tagList = if (flatTags.isEmpty()) TagList() else TagList.fromFlatList(flatTags)
        val lang = tagList.language()
            .takeIf { it != Language.UNKNOWN }
            ?: resolveLanguageFromTagIds(rawTagIds)
            ?: parseLanguageFallback(obj.optString("language"))
        return GallerySummary(
            id = id,
            mediaId = mediaId,
            title = pickDisplayTitle(id, rawPretty, rawEng, rawJp, titleType),
            thumbnailUrl = thumbUrl,
            pageCount = obj.optInt("num_pages", 0),
            language = lang,
            tags = tagList,
            searchTitles = GallerySummary.combineSearchTitles(rawPretty, rawEng, rawJp),
            titlePretty = rawPretty,
            titleEnglish = rawEng,
            titleJapanese = rawJp,
            rawTagIds = if (rawTagIds.isEmpty()) emptySet() else rawTagIds.toSet()
        )
    }

    private fun extractMediaPath(obj: JSONObject, key: String): String {
        val nested = obj.optJSONObject(key)?.optString("path").orEmpty()
        if (nested.isNotBlank()) return nested
        val raw = obj.opt(key)
        return if (raw is String) raw else ""
    }

    private fun extractTagIds(arr: JSONArray?): List<Int> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = ArrayList<Int>(arr.length())
        for (i in 0 until arr.length()) {
            val tid = arr.optInt(i, -1)
            if (tid > 0) out.add(tid)
        }
        return out
    }

    private fun resolveLanguageFromTagIds(tagIds: List<Int>): Language? {
        for (tid in tagIds) {
            when (tid) {
                SpecialTagIds.LANGUAGE_ENGLISH -> return Language.ENGLISH
                SpecialTagIds.LANGUAGE_CHINESE -> return Language.CHINESE
                SpecialTagIds.LANGUAGE_JAPANESE -> return Language.JAPANESE
            }
        }
        return null
    }

    private fun parseCreatorBracketFallback(fullTitle: String): List<Tag> {
        val trimmed = fullTitle.trim()
        if (trimmed.isEmpty()) return emptyList()
        val match = CREATOR_BRACKET_REGEX.find(trimmed) ?: return emptyList()
        val inner = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (inner.isEmpty()) return emptyList()
        val paren = GROUP_ARTIST_PAREN_REGEX.matchEntire(inner)
        if (paren != null) {
            val group = paren.groupValues[1].trim()
            val artist = paren.groupValues[2].trim()
            val out = ArrayList<Tag>(2)
            if (group.isNotEmpty()) out.add(Tag(id = -1001, name = group, type = TagType.GROUP))
            if (artist.isNotEmpty()) out.add(Tag(id = -1002, name = artist, type = TagType.ARTIST))
            return out
        }
        return listOf(Tag(id = -1002, name = inner, type = TagType.ARTIST))
    }

    fun parseGalleryDetail(obj: JSONObject, parseRelated: Boolean = true): GalleryDetail {
        val id = obj.optInt("id", -1)
        val mediaId = obj.optString("media_id").toIntOrNull() ?: obj.optInt("media_id", 0)
        val titleObj = obj.optJSONObject("title")
        val eng = UrlUtils.unescapeUnicode(titleObj?.optString("english").orEmpty().ifBlank { obj.optString("english_title") })
        val jp = UrlUtils.unescapeUnicode(titleObj?.optString("japanese").orEmpty().ifBlank { obj.optString("japanese_title") })
        val pretty = UrlUtils.unescapeUnicode(titleObj?.optString("pretty").orEmpty().ifBlank { eng.ifBlank { jp } })
        val favCount = obj.optInt("num_favorites", 0)
        val rawUpload = obj.optLong("upload_date", 0L)
        val uploadMillis = if (rawUpload in 1L..9_999_999_999L) rawUpload * 1000L else rawUpload
        val coverPath = extractMediaPath(obj, "cover")
        val thumbPath = extractMediaPath(obj, "thumbnail")
        val coverUrl = UrlUtils.resolveV2MediaUrl(coverPath, isFullPage = false)
        val thumbUrl = UrlUtils.resolveV2MediaUrl(thumbPath.ifBlank { coverPath }, isFullPage = false)

        val pagesArr = obj.optJSONArray("pages") ?: JSONArray()
        val pages = ArrayList<Page>(pagesArr.length())
        var maxW = 0
        var maxH = 0
        var minW = Int.MAX_VALUE
        var minH = Int.MAX_VALUE
        for (i in 0 until pagesArr.length()) {
            val pObj = pagesArr.optJSONObject(i) ?: continue
            val pPath = pObj.optString("path")
            val pThumb = pObj.optString("thumbnail")
            val w = pObj.optInt("width", 0)
            val h = pObj.optInt("height", 0)
            if (w > maxW) maxW = w
            if (h > maxH) maxH = h
            if (w > 0 && w < minW) minW = w
            if (h > 0 && h < minH) minH = h
            pages.add(
                Page(
                    index = i,
                    imageUrl = UrlUtils.resolveV2MediaUrl(pPath, isFullPage = true),
                    thumbUrl = if (pThumb.isNotBlank()) UrlUtils.resolveV2MediaUrl(pThumb, isFullPage = false) else null,
                    width = w,
                    height = h
                )
            )
        }
        val tagList = parseTagsArray(obj.optJSONArray("tags"))
        val related = if (parseRelated) {
            val relatedArr = obj.optJSONArray("related")
            if (relatedArr == null || relatedArr.length() == 0) {
                emptyList()
            } else {
                ArrayList<GallerySummary>(relatedArr.length()).apply {
                    for (i in 0 until relatedArr.length()) {
                        relatedArr.optJSONObject(i)?.let { add(parseSummaryItem(it, TitleType.PRETTY)) }
                    }
                }
            }
        } else {
            emptyList()
        }
        val numPages = obj.optInt("num_pages", pages.size).coerceAtLeast(pages.size)
        val isOnlineFav = if (obj.has("is_favorited") && !obj.isNull("is_favorited")) {
            obj.optBoolean("is_favorited", false)
        } else {
            obj.optBoolean("favorited", false)
        }
        val parsedCommentCount = when {
            obj.has("comment_count") && !obj.isNull("comment_count") -> {
                obj.optInt("comment_count", -1).coerceAtLeast(0)
            }
            obj.optJSONArray("comments") != null -> {
                obj.optJSONArray("comments")!!.length()
            }
            else -> -1
        }
        return GalleryDetail(
            id = id,
            mediaId = mediaId,
            titlePretty = pretty,
            titleEnglish = eng,
            titleJapanese = jp,
            favoriteCount = favCount,
            uploadDateMillis = uploadMillis,
            pageCount = numPages,
            coverUrl = coverUrl,
            thumbnailUrl = thumbUrl,
            pages = pages,
            tags = tagList,
            language = tagList.language(),
            related = related,
            onlineFavorite = isOnlineFav,
            commentCount = parsedCommentCount,
            maxSize = Size(maxW, maxH),
            minSize = Size(if (minW == Int.MAX_VALUE) 0 else minW, if (minH == Int.MAX_VALUE) 0 else minH)
        )
    }

    private fun parseTagsToList(arr: JSONArray?): ArrayList<Tag> {
        if (arr == null || arr.length() == 0) return ArrayList(0)
        val list = ArrayList<Tag>(arr.length())
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val name = t.optString("name").trim()
            if (name.isEmpty()) continue
            list.add(
                Tag(
                    id = t.optInt("id", -1),
                    name = name,
                    count = t.optInt("count", 0),
                    type = TagType.fromSingleName(t.optString("type"))
                )
            )
        }
        return list
    }

    private fun parseTagsArray(arr: JSONArray?): TagList {
        val list = parseTagsToList(arr)
        return if (list.isEmpty()) TagList() else TagList.fromFlatList(list)
    }

    private fun pickDisplayTitle(
        id: Int,
        pretty: String,
        eng: String,
        jp: String,
        titleType: TitleType
    ): String {
        val t0: String
        val t1: String
        val t2: String
        when (titleType) {
            TitleType.PRETTY -> {
                t0 = pretty
                t1 = eng
                t2 = jp
            }
            TitleType.ENGLISH -> {
                t0 = eng
                t1 = pretty
                t2 = jp
            }
            TitleType.JAPANESE -> {
                t0 = jp
                t1 = pretty
                t2 = eng
            }
        }
        val s0 = t0.trim()
        if (s0.length > 2) return s0
        val s1 = t1.trim()
        if (s1.length > 2) return s1
        val s2 = t2.trim()
        if (s2.length > 2) return s2
        if (s0.isNotEmpty()) return s0
        if (s1.isNotEmpty()) return s1
        if (s2.isNotEmpty()) return s2
        return "Gallery #$id"
    }

    private fun extractSummaryTitle(obj: JSONObject, titleType: TitleType): String {
        val titleObj = obj.optJSONObject("title")
        val eng = UrlUtils.unescapeUnicode(titleObj?.optString("english").orEmpty().ifBlank { obj.optString("english_title") })
        val jp = UrlUtils.unescapeUnicode(titleObj?.optString("japanese").orEmpty().ifBlank { obj.optString("japanese_title") })
        val pretty = UrlUtils.unescapeUnicode(titleObj?.optString("pretty").orEmpty().ifBlank { eng.ifBlank { jp } })
        return pickDisplayTitle(obj.optInt("id", 0), pretty, eng, jp, titleType)
    }

    private fun parseLanguageFallback(raw: String?): Language = when (raw?.trim()?.lowercase()) {
        "english" -> Language.ENGLISH
        "japanese" -> Language.JAPANESE
        "chinese" -> Language.CHINESE
        else -> Language.UNKNOWN
    }

    private fun isCoalescableGetUrl(url: String): Boolean {
        return !url.contains("/galleries/random") &&
            !url.contains("/api/v2/pow") &&
            !url.contains("/api/v2/captcha")
    }

    private fun incrementWaitersIfAlive(counter: AtomicInteger): Boolean {
        while (true) {
            val cur = counter.get()
            if (cur <= 0) return false
            if (counter.compareAndSet(cur, cur + 1)) return true
        }
    }

    private suspend fun executeStringGetDirect(
        url: String,
        allowInteractiveChallenge: Boolean,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): String {
        if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE) {
            val bucket = NhentaiRateLimitInterceptor.classify("GET", url.toHttpUrl().encodedPath)
            if (bucket != null && !hasSpeculativeHeadroom(bucket)) {
                throw NhentaiRateLimitInterceptor.buildRateLimitedException(
                    isAuthenticated = false,
                    waitSeconds = 1,
                    isLocalSynthetic = true
                )
            }
        }
        val req = Request.Builder()
            .url(url)
            .tag(InteractiveChallengePolicy::class.java, InteractiveChallengePolicy.of(allowInteractiveChallenge))
            .tag(ApiRequestPriority::class.java, priority)
            .get()
            .build()
        return executeCall(req).use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                throw buildApiException(resp, body)
            }
            body
        }
    }

    private fun shouldRetryAfterCoalescedFailure(
        err: Throwable,
        ownerAllowInteractiveChallenge: Boolean,
        ownerPriority: ApiRequestPriority,
        waiterAllowInteractiveChallenge: Boolean,
        waiterPriority: ApiRequestPriority
    ): Boolean {
        if (waiterAllowInteractiveChallenge && !ownerAllowInteractiveChallenge) {
            val isCfOrForbidden = (err is MetaApiException && (err.apiError is MetaApiError.CloudflareChallenge || err.statusCode == 403)) ||
                (err is HttpStatusException && err.code == 403)
            if (isCfOrForbidden) return true
        }
        if (waiterPriority == ApiRequestPriority.FOREGROUND && ownerPriority != ApiRequestPriority.FOREGROUND) {
            val isRateLimited = (err is MetaApiException && (err.apiError is MetaApiError.RateLimited || err.statusCode == 429)) ||
                (err is HttpStatusException && err.code == 429)
            if (isRateLimited) return true
        }
        return false
    }

    private suspend fun executeStringGet(
        url: String,
        allowInteractiveChallenge: Boolean = true,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): String = withContext(Dispatchers.IO) {
        if (!isCoalescableGetUrl(url)) {
            return@withContext executeStringGetDirect(url, allowInteractiveChallenge, priority)
        }
        val key = "$url|cf=${if (allowInteractiveChallenge) 1 else 0}"
        if (allowInteractiveChallenge && inFlightStringGets[key] == null) {
            val silentKey = "$url|cf=0"
            val silentExisting = inFlightStringGets[silentKey]
            if (silentExisting != null && incrementWaitersIfAlive(silentExisting.waiters)) {
                val silentBody = try {
                    silentExisting.deferred.await()
                } catch (ce: CancellationException) {
                    coroutineContext.ensureActive()
                    null
                } catch (err: Throwable) {
                    if (shouldRetryAfterCoalescedFailure(
                            err = err,
                            ownerAllowInteractiveChallenge = silentExisting.allowInteractiveChallenge,
                            ownerPriority = silentExisting.priority,
                            waiterAllowInteractiveChallenge = true,
                            waiterPriority = priority
                        )
                    ) {
                        null
                    } else {
                        throw err
                    }
                } finally {
                    if (silentExisting.waiters.decrementAndGet() <= 0) {
                        inFlightStringGets.remove(silentKey, silentExisting)
                        silentExisting.job?.cancel()
                    }
                }
                if (silentBody != null) {
                    return@withContext silentBody
                }
            }
        } else if (!allowInteractiveChallenge && inFlightStringGets[key] == null) {
            val interactiveKey = "$url|cf=1"
            val interactiveExisting = inFlightStringGets[interactiveKey]
            if (interactiveExisting != null) {
                val interactiveBody = try {
                    interactiveExisting.deferred.await()
                } catch (ce: CancellationException) {
                    coroutineContext.ensureActive()
                    null
                } catch (err: Throwable) {
                    throw err
                }
                if (interactiveBody != null) {
                    return@withContext interactiveBody
                }
            }
        }
        return@withContext awaitOrLaunchSingleFlightGet(
            key = key,
            url = url,
            allowInteractiveChallenge = allowInteractiveChallenge,
            priority = priority
        )
    }

    private suspend fun awaitOrLaunchSingleFlightGet(
        key: String,
        url: String,
        allowInteractiveChallenge: Boolean,
        priority: ApiRequestPriority,
        allowRetryOnCoalescedDegradation: Boolean = true
    ): String {
        var entry: InFlightGet
        var isOwner: Boolean
        while (true) {
            val existing = inFlightStringGets[key]
            if (existing != null) {
                if (incrementWaitersIfAlive(existing.waiters)) {
                    entry = existing
                    isOwner = false
                    break
                }
                inFlightStringGets.remove(key, existing)
                continue
            }
            val created = InFlightGet(
                deferred = CompletableDeferred(),
                allowInteractiveChallenge = allowInteractiveChallenge,
                priority = priority
            )
            val raced = inFlightStringGets.putIfAbsent(key, created)
            if (raced == null) {
                entry = created
                isOwner = true
                break
            }
            if (incrementWaitersIfAlive(raced.waiters)) {
                entry = raced
                isOwner = false
                break
            }
            inFlightStringGets.remove(key, raced)
        }

        if (isOwner) {
            val launched = singleFlightScope.launch {
                try {
                    val body = executeStringGetDirect(url, allowInteractiveChallenge, priority)
                    inFlightStringGets.remove(key, entry)
                    entry.deferred.complete(body)
                } catch (ce: CancellationException) {
                    inFlightStringGets.remove(key, entry)
                    entry.deferred.cancel(ce)
                    throw ce
                } catch (err: Throwable) {
                    inFlightStringGets.remove(key, entry)
                    entry.deferred.completeExceptionally(err)
                } finally {
                    inFlightStringGets.remove(key, entry)
                }
            }
            entry.job = launched
            if (entry.waiters.get() <= 0) {
                inFlightStringGets.remove(key, entry)
                launched.cancel()
            }
        }

        val result: Result<String>? = try {
            Result.success(entry.deferred.await())
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            if (!isOwner && allowRetryOnCoalescedDegradation && shouldRetryAfterCoalescedFailure(
                    err = err,
                    ownerAllowInteractiveChallenge = entry.allowInteractiveChallenge,
                    ownerPriority = entry.priority,
                    waiterAllowInteractiveChallenge = allowInteractiveChallenge,
                    waiterPriority = priority
                )
            ) {
                null
            } else {
                Result.failure<String>(err)
            }
        } finally {
            if (entry.waiters.decrementAndGet() <= 0) {
                inFlightStringGets.remove(key, entry)
                entry.job?.cancel()
            }
        }
        if (result == null) {
            return awaitOrLaunchSingleFlightGet(
                key = key,
                url = url,
                allowInteractiveChallenge = allowInteractiveChallenge,
                priority = priority,
                allowRetryOnCoalescedDegradation = false
            )
        }
        return result.getOrThrow()
    }

    private suspend fun executeJsonPost(
        url: String,
        payload: JSONObject,
        useAuthClient: Boolean = false,
        allowInteractiveChallenge: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .tag(InteractiveChallengePolicy::class.java, InteractiveChallengePolicy.of(allowInteractiveChallenge))
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeCall(req, targetClient = if (useAuthClient) authClient else client).use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                throw buildApiException(resp, body)
            }
            body
        }
    }

    private fun buildApiException(resp: Response, body: String): MetaApiException {
        val parsed = ApiErrorParser.parseHttpError(
            statusCode = resp.code,
            contentType = resp.header("Content-Type"),
            cfMitigatedHeader = resp.header("cf-mitigated"),
            retryAfterHeader = resp.header("Retry-After"),
            body = body
        )
        return MetaApiException(apiError = parsed, statusCode = resp.code)
    }

    suspend fun executeCall(
        request: Request,
        targetClient: OkHttpClient = client
    ): Response = suspendCancellableCoroutine { cont ->
        val call = targetClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isCancelled) {
                    response.close()
                } else {
                    cont.resume(response) { _, value, _ -> value.close() }
                }
            }
        })
    }

    open class HttpStatusException(
        val code: Int,
        message: String,
        val retryAfterHeader: String? = null
    ) : IOException(message)

    class RateLimitException(
        message: String,
        retryAfterHeader: String? = null,
        val retryAfterSeconds: Int? = null
    ) : HttpStatusException(429, message, retryAfterHeader)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val CREATOR_BRACKET_REGEX = Regex("^(?:\\([^)]*\\)\\s*)?\\[([^\\]]+)\\]")
        private val GROUP_ARTIST_PAREN_REGEX = Regex("^(.+?)\\s*\\(([^)]+)\\)$")

        fun parseAuthUserInfo(obj: JSONObject): AuthUserInfo {
            val roles = ArrayList<String>()
            obj.optJSONArray("roles")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(roles::add)
                }
            }
            val permissions = ArrayList<String>()
            obj.optJSONArray("permissions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(permissions::add)
                }
            }
            val username = obj.optString("username").trim()
            val email = if (obj.isNull("email")) null else obj.optString("email").trim().takeIf { it.isNotEmpty() }
            return AuthUserInfo(
                id = obj.optInt("id", -1),
                username = username,
                slug = obj.optString("slug").trim().ifBlank { username },
                avatarUrl = UrlUtils.normalizeAvatarUrl(obj.optString("avatar_url")),
                theme = obj.optString("theme").trim().ifBlank { "black" },
                isStaff = obj.optBoolean("is_staff", false),
                isSuperuser = obj.optBoolean("is_superuser", false),
                about = obj.optString("about").orEmpty(),
                favoriteTags = obj.optString("favorite_tags").orEmpty(),
                email = email,
                roles = roles,
                permissions = permissions
            )
        }

        fun parseAuthSessionPayload(obj: JSONObject): AuthSessionPayload? {
            val accessToken = obj.optString("access_token").trim()
            val refreshToken = obj.optString("refresh_token").trim()
            val userObj = obj.optJSONObject("user") ?: return null
            if (accessToken.isEmpty() || refreshToken.isEmpty()) return null
            return AuthSessionPayload(
                accessToken = accessToken,
                refreshToken = refreshToken,
                user = parseAuthUserInfo(userObj)
            )
        }

        fun parseRetryAfterSeconds(header: String?): Int? {
            return ApiErrorParser.parseRetryAfterSeconds(header)
        }

        fun friendlyErrorMessage(error: Throwable, fallback: String): String {
            if (error is MetaApiException) {
                return error.apiError.userMessage
            }
            if (error is RateLimitException) {
                val secs = error.retryAfterSeconds
                return if (secs != null && secs > 0) {
                    "Rate limited by nhentai — wait ${secs}s and tap Retry."
                } else {
                    "Rate limited by nhentai — wait a moment and tap Retry."
                }
            }
            if (error is HttpStatusException) {
                return when (error.code) {
                    429 -> {
                        val secs = parseRetryAfterSeconds(error.retryAfterHeader)
                        if (secs != null && secs > 0) {
                            "Rate limited by nhentai — wait ${secs}s and tap Retry."
                        } else {
                            "Rate limited by nhentai — wait a moment and tap Retry."
                        }
                    }
                    401 -> "Sign-in required or session expired. Check your account in Settings."
                    403 -> "Access blocked by Cloudflare or region filter. Check your network or VPN."
                    404 -> "This gallery or page could not be found on nhentai."
                    in 500..599 -> "nhentai is temporarily unavailable (HTTP ${error.code}). Tap Retry shortly."
                    else -> "Request failed (HTTP ${error.code}). Check your network or VPN."
                }
            }
            if (error is java.net.UnknownHostException ||
                error is java.net.ConnectException ||
                error is java.net.NoRouteToHostException
            ) {
                return "Cannot reach nhentai. Check your network connection or VPN."
            }
            if (error is java.net.SocketTimeoutException || error is java.io.InterruptedIOException) {
                return "Connection to nhentai timed out. Check your network or VPN."
            }
            if (error is javax.net.ssl.SSLException || error is java.io.EOFException) {
                return "Connection to nhentai was interrupted or blocked. Check your network or VPN."
            }
            val raw = error.message?.trim().orEmpty()
            if (raw.isEmpty() ||
                raw.contains("Unable to resolve host", ignoreCase = true) ||
                raw.contains("Failed to connect", ignoreCase = true) ||
                raw.contains("Chain validation", ignoreCase = true) ||
                raw.contains("Cleartext", ignoreCase = true) ||
                raw.contains("ECONN", ignoreCase = true) ||
                raw.contains("ENET", ignoreCase = true)
            ) {
                return "Cannot reach nhentai. Check your network connection or VPN."
            }
            return raw.ifBlank { fallback }
        }
    }
}
