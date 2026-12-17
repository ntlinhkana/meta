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
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.hasKey
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okio.IOException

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

class NhentaiApi(
    private val httpProvider: HttpClientProvider,
    private val tagResolver: (suspend (Collection<Int>) -> Map<Int, Tag>)? = null
) {
    suspend fun fetchHomeFeed(
        page: Int,
        sort: SortType,
        feedLanguage: Language,
        globalTags: List<Tag>,
        titleType: TitleType
    ): FeedPage {
        val clauses = mutableListOf<String>()
        feedLanguage.queryTag?.let(clauses::add)
        for (t in globalTags) clauses.add(t.toQueryTag())

        if (sort == SortType.RECENT_ALL_TIME && clauses.isEmpty()) {
            val url = buildUrl("${UrlUtils.apiBaseUrl()}galleries") {
                parameters.append("page", page.coerceAtLeast(1).toString())
            }
            return fetchGalleryList(url, page, titleType)
        }
        val query = if (clauses.isEmpty()) "-nclientv3" else clauses.joinToString(" ")
        return searchGalleries(query, page, sort, titleType)
    }

    suspend fun searchGalleries(
        rawQuery: String,
        page: Int,
        sort: SortType,
        titleType: TitleType,
        extraTags: List<Tag> = emptyList(),
        ranges: Ranges? = null
    ): FeedPage {
        val parts = mutableListOf<String>()
        val trimmed = FormattingUtils.cleanLegacySearchHistoryEntry(rawQuery)
        if (trimmed.isNotEmpty()) parts.add(trimmed)
        for (t in extraTags) parts.add(t.toQueryTag())
        ranges?.takeIf { !it.isDefault }?.toQuery()?.takeIf { it.isNotBlank() }?.let(parts::add)
        val finalQuery = parts.joinToString(" ").ifBlank { "-nclientv3" }

        val url = buildUrl("${UrlUtils.apiBaseUrl()}search") {
            parameters.append("query", finalQuery)
            parameters.append("page", page.coerceAtLeast(1).toString())
            sort.urlAddition?.let { parameters.append("sort", it) }
        }
        return fetchGalleryList(url, page, titleType)
    }

    suspend fun fetchGalleryDetail(id: Int, includeRelatedAndFav: Boolean = true): GalleryDetail {
        val url = buildUrl("${UrlUtils.apiBaseUrl()}galleries/$id") {
            if (includeRelatedAndFav) {
                parameters.append("include", "comments,related,favorite")
            }
        }
        val body = executeStringGet(url)
        val obj = MetaJson.parseObjectOrNull(body) ?: throw IOException("Invalid gallery detail JSON")
        if (obj.hasKey("error")) throw IOException(obj.optString("error", "Gallery not found"))
        val detail = parseGalleryDetail(obj)
        val relatedArr = obj.optArray("related")
        if (relatedArr == null || relatedArr.isEmpty() || tagResolver == null) {
            return detail
        }
        val hydratedRelated = hydrateSummaryArray(relatedArr, TitleType.PRETTY, seedTags = detail.tags.allTags)
        return detail.copy(related = hydratedRelated)
    }

    suspend fun requestGalleryArchiveDownloadUrl(
        galleryId: Int,
        formatExtension: String
    ): String? {
        if (galleryId <= 0) return null
        val fmt = formatExtension.trim().lowercase()
        if (fmt != "cbz" && fmt != "zip") return null
        val url = buildUrl("${UrlUtils.apiBaseUrl()}galleries/$galleryId/download") {
            parameters.append("format", fmt)
        }
        return try {
            val resp = httpProvider.executeApiRequest(
                method = HttpMethod.Post,
                url = url,
                jsonBody = null,
                allowRetry = false,
                allowInteractiveChallenge = false
            )
            if (resp.statusCode !in 200..299 || resp.bodyText.isBlank()) return null
            val signedUrl = MetaJson.parseObjectOrNull(resp.bodyText)?.optString("url")?.trim().orEmpty()
            signedUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchRandomGallery(): GalleryDetail {
        val randomBody = executeStringGet("${UrlUtils.apiBaseUrl()}galleries/random")
        val id = MetaJson.parseObjectOrNull(randomBody)?.optInt("id", -1) ?: -1
        if (id <= 0) throw IOException("Random endpoint returned invalid ID")
        return fetchGalleryDetail(id, includeRelatedAndFav = true)
    }

    suspend fun setOnlineFavorite(galleryId: Int, favorite: Boolean): Pair<Int, Boolean> {
        val url = "${UrlUtils.apiBaseUrl()}galleries/$galleryId/favorite"
        val resp = httpProvider.executeApiRequest(
            method = if (favorite) HttpMethod.Post else HttpMethod.Delete,
            url = url,
            jsonBody = null,
            allowRetry = false
        )
        val code = resp.statusCode
        val body = resp.bodyText
        val ok = if (code in 200..299 && body.isNotBlank()) {
            MetaJson.parseObjectOrNull(body)?.optBoolean("favorited", favorite) == favorite
        } else {
            code in 200..299
        }
        return code to ok
    }

    suspend fun fetchRemoteFavoritesPage(page: Int): Triple<Int, Int, List<JsonObject>> {
        val url = buildUrl("${UrlUtils.apiBaseUrl()}favorites") {
            parameters.append("page", page.coerceAtLeast(1).toString())
        }
        val resp = httpProvider.executeApiRequest(method = HttpMethod.Get, url = url)
        val body = resp.bodyText
        if (resp.statusCode !in 200..299) {
            throw buildApiException(resp, body)
        }
        val root = MetaJson.parseObjectOrNull(body) ?: JsonObject(emptyMap())
        val resultArr = root.optArray("result") ?: JsonArray(emptyList())
        val items = ArrayList<JsonObject>(resultArr.size)
        for (i in resultArr.indices) {
            resultArr.optObject(i)?.let(items::add)
        }
        val numPages = UrlUtils.computePageCount(
            numPages = root.optInt("num_pages", 0),
            total = root.optInt("total", 0),
            perPage = root.optInt("per_page", 25),
            currentPage = page
        )
        return Triple(resp.statusCode, numPages, items)
    }

    suspend fun validateApiKey(candidateKey: String): Boolean {
        val url = "${UrlUtils.apiBaseUrl()}user"
        val resp = httpProvider.executeApiRequest(
            overrideAuthHeader = "Key ${candidateKey.trim()}",
            method = HttpMethod.Get,
            url = url,
            allowRetry = false
        )
        return resp.statusCode in 200..299
    }

    suspend fun fetchCaptchaInfo(): CaptchaInfo {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}captcha")
        val obj = MetaJson.parseObjectOrNull(body) ?: JsonObject(emptyMap())
        return CaptchaInfo(
            provider = obj.optString("provider").trim(),
            siteKey = obj.optString("site_key").trim()
        )
    }

    suspend fun fetchPowChallenge(action: String? = null): PowChallenge {
        val url = buildUrl("${UrlUtils.apiBaseUrl()}pow") {
            if (!action.isNullOrBlank()) {
                parameters.append("action", action)
            }
        }
        val body = executeStringGet(url)
        val obj = MetaJson.parseObjectOrNull(body) ?: JsonObject(emptyMap())
        return PowChallenge(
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
    ): AuthSessionPayload {
        val payload = buildJsonObject {
            put("username", username.trim())
            put("password", password)
            put("pow_challenge", powChallenge)
            put("pow_nonce", powNonce)
            put("captcha_response", captchaResponse)
        }
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}auth/login", payload, useAuthClient = true)
        return MetaJson.parseObjectOrNull(body)?.let(::parseAuthSessionPayload)
            ?: throw MetaApiException(MetaApiError.ServerError(200, "Invalid login response from server"))
    }

    suspend fun register(
        username: String,
        email: String,
        password: String,
        powChallenge: String,
        powNonce: String,
        captchaResponse: String
    ): AuthSessionPayload {
        val payload = buildJsonObject {
            put("username", username.trim())
            put("email", email.trim())
            put("password", password)
            put("pow_challenge", powChallenge)
            put("pow_nonce", powNonce)
            put("captcha_response", captchaResponse)
        }
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}auth/register", payload, useAuthClient = true)
        return MetaJson.parseObjectOrNull(body)?.let(::parseAuthSessionPayload)
            ?: throw MetaApiException(MetaApiError.ServerError(200, "Invalid registration response from server"))
    }

    suspend fun refreshSession(refreshToken: String): AuthSessionPayload {
        val payload = buildJsonObject { put("refresh_token", refreshToken.trim()) }
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}auth/refresh", payload, useAuthClient = true)
        return MetaJson.parseObjectOrNull(body)?.let(::parseAuthSessionPayload)
            ?: throw MetaApiException(MetaApiError.ServerError(200, "Invalid refresh response from server"))
    }

    suspend fun logoutSession(accessToken: String, refreshToken: String): Boolean {
        val payload = buildJsonObject { put("refresh_token", refreshToken.trim()) }
        val resp = httpProvider.executeApiRequest(
            useAuthClient = true,
            overrideAuthHeader = "User ${accessToken.trim()}",
            method = HttpMethod.Post,
            url = "${UrlUtils.apiBaseUrl()}auth/logout",
            jsonBody = payload.toString(),
            allowRetry = false
        )
        return resp.statusCode in 200..299
    }

    suspend fun fetchCurrentUser(): AuthUserInfo {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}user")
        val obj = MetaJson.parseObjectOrNull(body) ?: JsonObject(emptyMap())
        return parseAuthUserInfo(obj)
    }

    suspend fun fetchActiveSessions(): List<ActiveSessionItem> {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}auth/sessions")
        val arr = MetaJson.parseArrayOrNull(body) ?: JsonArray(emptyList())
        val out = ArrayList<ActiveSessionItem>(arr.size)
        for (i in arr.indices) {
            val obj = arr.optObject(i) ?: continue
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
        return out
    }

    suspend fun revokeSession(sessionId: String): Boolean {
        val resp = httpProvider.executeApiRequest(
            method = HttpMethod.Delete,
            url = "${UrlUtils.apiBaseUrl()}auth/sessions/${sessionId.trim()}",
            allowRetry = false
        )
        val body = resp.bodyText
        if (resp.statusCode !in 200..299) {
            throw buildApiException(resp, body)
        }
        return true
    }

    suspend fun postComment(
        galleryId: Int,
        commentBody: String,
        powChallenge: String,
        powNonce: String,
        captchaResponse: String?
    ): CommentItem {
        val payload = buildJsonObject {
            put("body", commentBody.trim())
            put("pow_challenge", powChallenge)
            put("pow_nonce", powNonce)
            if (!captchaResponse.isNullOrBlank()) {
                put("captcha_response", captchaResponse)
            } else {
                put("captcha_response", JsonNull)
            }
        }
        val body = executeJsonPost("${UrlUtils.apiBaseUrl()}galleries/$galleryId/comments", payload)
        val obj = MetaJson.parseObjectOrNull(body) ?: JsonObject(emptyMap())
        val poster = obj.optObject("poster")
        val rawPostDate = obj.optLong("post_date", 0L)
        val postMillis = if (rawPostDate in 1L..9_999_999_999L) rawPostDate * 1000L else rawPostDate
        return CommentItem(
            id = obj.optInt("id", 0),
            galleryId = obj.optInt("gallery_id", galleryId),
            posterId = poster?.optInt("id", -1) ?: -1,
            posterUsername = poster?.optString("username").orEmpty().ifBlank { "Anonymous" },
            posterSlug = poster?.optString("slug").orEmpty(),
            posterAvatarUrl = UrlUtils.normalizeAvatarUrl(poster?.optString("avatar_url")),
            isStaff = poster?.optBoolean("is_staff", false) ?: false,
            isSuperuser = poster?.optBoolean("is_superuser", false) ?: false,
            postDateMillis = postMillis,
            body = obj.optString("body")
        )
    }

    suspend fun fetchComments(galleryId: Int, page: Int = 1): CommentsPage {
        val url = buildUrl("${UrlUtils.apiBaseUrl()}galleries/$galleryId/comments") {
            parameters.append("page", page.coerceAtLeast(1).toString())
            parameters.append("per_page", "50")
        }
        val body = executeStringGet(url)
        val trimmed = body.trim()
        val arr: JsonArray
        var total = 0
        var totalPages = 1
        if (trimmed.startsWith("[")) {
            arr = MetaJson.parseArrayOrNull(trimmed) ?: JsonArray(emptyList())
            total = arr.size
        } else {
            val root = MetaJson.parseObjectOrNull(trimmed) ?: JsonObject(emptyMap())
            arr = root.optArray("comments") ?: root.optArray("result") ?: JsonArray(emptyList())
            total = root.optInt("total", arr.size)
            val perPage = root.optInt("per_page", 50)
            totalPages = UrlUtils.computePageCount(root.optInt("num_pages", 0), total, perPage, page)
        }
        val items = ArrayList<CommentItem>(arr.size)
        for (i in arr.indices) {
            val obj = arr.optObject(i) ?: continue
            val poster = obj.optObject("poster")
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
                    body = obj.optString("body")
                )
            )
        }
        return CommentsPage(items, page, totalPages, total)
    }

    suspend fun fetchCommentCount(galleryId: Int): Int {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}galleries/$galleryId/comments/count")
        return ApiErrorParser.parseCommentCount(body)
    }

    suspend fun fetchUserProfile(userId: Int, slug: String): UserProfileData {
        val safeSlug = slug.ifBlank { "user" }
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}users/$userId/$safeSlug")
        val root = MetaJson.parseObjectOrNull(body) ?: JsonObject(emptyMap())
        val rawJoin = root.optLong("date_joined", root.optLong("join_date", 0L))
        val joinMillis = if (rawJoin in 1L..9_999_999_999L) rawJoin * 1000L else rawJoin

        val favTagsArr = root.optArray("favorite_tags") ?: JsonArray(emptyList())
        val favTags = ArrayList<Tag>(favTagsArr.size)
        for (i in favTagsArr.indices) {
            val t = favTagsArr.optObject(i) ?: continue
            favTags.add(
                Tag(
                    id = t.optInt("id", -1),
                    name = t.optString("name"),
                    count = t.optInt("count", 0),
                    type = TagType.fromSingleName(t.optString("type"))
                )
            )
        }

        val favsArr = root.optArray("recent_favorites") ?: JsonArray(emptyList())
        val recentFavs = ArrayList<RecentFavoriteItem>(favsArr.size)
        for (i in favsArr.indices) {
            val f = favsArr.optObject(i) ?: continue
            val thumb = f.optString("thumbnail").ifBlank { f.optObject("thumbnail")?.optString("path").orEmpty() }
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

        val commArr = root.optArray("recent_comments") ?: JsonArray(emptyList())
        val recentComms = ArrayList<RecentCommentItem>(commArr.size)
        for (i in commArr.indices) {
            val c = commArr.optObject(i) ?: continue
            val g = c.optObject("gallery")
            val gThumb = g?.optString("thumbnail").orEmpty()
            val rawDate = c.optLong("post_date", 0L)
            val dateMillis = if (rawDate in 1L..9_999_999_999L) rawDate * 1000L else rawDate
            recentComms.add(
                RecentCommentItem(
                    commentId = c.optInt("id", i),
                    galleryId = c.optInt("gallery_id", g?.optInt("id", -1) ?: -1),
                    galleryTitle = g?.let { extractSummaryTitle(it, TitleType.PRETTY) }.orEmpty(),
                    galleryThumbUrl = if (gThumb.isNotBlank()) UrlUtils.resolveV2MediaUrl(gThumb, false) else null,
                    postDateMillis = dateMillis,
                    body = c.optString("body")
                )
            )
        }

        return UserProfileData(
            id = root.optInt("id", userId),
            username = root.optString("username").ifBlank { slug },
            slug = root.optString("slug").ifBlank { slug },
            avatarUrl = UrlUtils.normalizeAvatarUrl(root.optString("avatar_url")),
            about = root.optString("about"),
            joinDateMillis = joinMillis,
            isStaff = root.optBoolean("is_staff", false),
            isSuperuser = root.optBoolean("is_superuser", false),
            favoriteTags = favTags,
            recentFavorites = recentFavs,
            recentComments = recentComms
        )
    }

    suspend fun fetchOnlineBlacklistIds(): Set<Int> {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}blacklist")
        val trimmed = body.trim()
        val ids = HashSet<Int>()
        val arr = if (trimmed.startsWith("[")) {
            MetaJson.parseArrayOrNull(trimmed)
        } else {
            val obj = MetaJson.parseObjectOrNull(trimmed)
            obj?.optArray("blacklisted_tags") ?: obj?.optArray("tags") ?: obj?.optArray("ids")
        } ?: return ids
        for (elem in arr) {
            when (elem) {
                is JsonPrimitive -> elem.intOrNull?.takeIf { it > 0 }?.let(ids::add)
                is JsonObject -> elem.optInt("id", -1).takeIf { it > 0 }?.let(ids::add)
                else -> Unit
            }
        }
        return ids
    }

    suspend fun updateOnlineBlacklist(tagId: Int, add: Boolean): Boolean {
        val payload = buildJsonObject {
            put("added", buildJsonArray { if (add) add(JsonPrimitive(tagId)) })
            put("removed", buildJsonArray { if (!add) add(JsonPrimitive(tagId)) })
        }
        val resp = httpProvider.executeApiRequest(
            method = HttpMethod.Post,
            url = "${UrlUtils.apiBaseUrl()}blacklist",
            jsonBody = payload.toString(),
            allowRetry = false
        )
        return resp.statusCode in 200..299
    }

    suspend fun fetchSignedInIdentity(): AccountIdentity? = withContext(Dispatchers.IO) {
        val user = fetchCurrentUser()
        AccountIdentity(
            username = user.username,
            id = user.id,
            slug = user.slug.ifBlank { user.username },
            avatarUrl = user.avatarUrl
        )
    }

    private suspend fun fetchGalleryList(url: String, page: Int, titleType: TitleType): FeedPage {
        val body = executeStringGet(url)
        val root = MetaJson.parseObjectOrNull(body) ?: JsonObject(emptyMap())
        val arr = root.optArray("result") ?: JsonArray(emptyList())
        val list = hydrateSummaryArray(arr, titleType)
        val totalPages = UrlUtils.computePageCount(
            numPages = root.optInt("num_pages", 0),
            total = root.optInt("total", 0),
            perPage = root.optInt("per_page", 25),
            currentPage = page
        )
        return FeedPage(list, page, totalPages)
    }

    private suspend fun hydrateSummaryArray(
        arr: JsonArray,
        titleType: TitleType,
        seedTags: Collection<Tag> = emptyList()
    ): List<GallerySummary> {
        val rawItems = ArrayList<JsonObject>(arr.size)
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
        for (i in arr.indices) {
            val item = arr.optObject(i) ?: continue
            rawItems.add(item)
            val tagsArr = item.optArray("tags")
            if (tagsArr == null || tagsArr.isEmpty()) {
                val idsArr = item.optArray("tag_ids")
                if (idsArr != null) {
                    for (j in idsArr.indices) {
                        val tid = idsArr.optInt(j, -1)
                        if (tid > 0 && tid !in seededMap) neededTagIds.add(tid)
                    }
                }
            }
        }
        val resolver = tagResolver
        val dbResolved = if (neededTagIds.isNotEmpty() && resolver != null) {
            runCatching { resolver.invoke(neededTagIds) }.getOrDefault(emptyMap())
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
        obj: JsonObject,
        titleType: TitleType,
        resolvedTagMap: Map<Int, Tag> = emptyMap()
    ): GallerySummary {
        val id = obj.optInt("id", -1)
        val mediaId = obj.optString("media_id").toIntOrNull() ?: obj.optInt("media_id", 0)
        val thumbPath = obj.optString("thumbnail").ifBlank { obj.optObject("thumbnail")?.optString("path").orEmpty() }
        val thumbUrl = if (thumbPath.isNotBlank()) {
            UrlUtils.resolveV2MediaUrl(thumbPath, isFullPage = false)
        } else if (mediaId > 0) {
            "https://${UrlUtils.thumbHost()}/galleries/$mediaId/thumb.jpg"
        } else {
            ""
        }
        var tagList = parseTagsArray(obj.optArray("tags"))
        val rawTagIds = extractTagIds(obj.optArray("tag_ids"))
        if (tagList.isEmpty() && rawTagIds.isNotEmpty() && resolvedTagMap.isNotEmpty()) {
            val matched = rawTagIds.mapNotNull { resolvedTagMap[it] }
            if (matched.isNotEmpty()) {
                tagList = TagList.fromFlatList(matched)
            }
        }
        val titleObj = obj.optObject("title")
        val rawPretty = UrlUtils.unescapeUnicode(titleObj?.optString("pretty").orEmpty().ifBlank { obj.optString("title_pretty") })
        val rawEng = UrlUtils.unescapeUnicode(titleObj?.optString("english").orEmpty().ifBlank { obj.optString("english_title") })
        val rawJp = UrlUtils.unescapeUnicode(titleObj?.optString("japanese").orEmpty().ifBlank { obj.optString("japanese_title") })
        if (tagList.forType(TagType.ARTIST).isEmpty() && tagList.forType(TagType.GROUP).isEmpty()) {
            val bracketTags = parseCreatorBracketFallback(rawEng.ifBlank { rawJp })
            if (bracketTags.isNotEmpty()) {
                tagList = TagList.fromFlatList(tagList.allTags + bracketTags)
            }
        }
        val lang = tagList.language()
            .takeIf { it != Language.UNKNOWN }
            ?: resolveLanguageFromTagIds(rawTagIds)
            ?: parseLanguageFallback(obj.optString("language"))
        val summaryTagIds = if (rawTagIds.isNotEmpty()) {
            rawTagIds.toSet()
        } else if (tagList.allTags.isNotEmpty()) {
            tagList.allTags.mapTo(HashSet(tagList.allTags.size * 2)) { it.id }
        } else {
            emptySet()
        }
        return GallerySummary(
            id = id,
            mediaId = mediaId,
            title = extractSummaryTitle(obj, titleType),
            thumbnailUrl = thumbUrl,
            pageCount = obj.optInt("num_pages", 0),
            language = lang,
            tags = tagList,
            searchTitles = GallerySummary.combineSearchTitles(rawPretty, rawEng, rawJp),
            titlePretty = rawPretty,
            titleEnglish = rawEng,
            titleJapanese = rawJp,
            rawTagIds = summaryTagIds
        )
    }

    fun parseGalleryDetail(obj: JsonObject): GalleryDetail {
        val id = obj.optInt("id", -1)
        val mediaId = obj.optString("media_id").toIntOrNull() ?: obj.optInt("media_id", 0)
        val titleObj = obj.optObject("title")
        val eng = UrlUtils.unescapeUnicode(titleObj?.optString("english").orEmpty().ifBlank { obj.optString("english_title") })
        val jp = UrlUtils.unescapeUnicode(titleObj?.optString("japanese").orEmpty().ifBlank { obj.optString("japanese_title") })
        val pretty = UrlUtils.unescapeUnicode(titleObj?.optString("pretty").orEmpty().ifBlank { eng.ifBlank { jp } })
        val favCount = obj.optInt("num_favorites", 0)
        val rawUpload = obj.optLong("upload_date", 0L)
        val uploadMillis = if (rawUpload in 1L..9_999_999_999L) rawUpload * 1000L else rawUpload
        val coverPath = obj.optObject("cover")?.optString("path").orEmpty()
            .ifBlank { obj.optString("cover") }
        val thumbPath = obj.optObject("thumbnail")?.optString("path").orEmpty()
            .ifBlank { obj.optString("thumbnail") }
        val coverUrl = UrlUtils.resolveV2MediaUrl(coverPath, isFullPage = false)
        val thumbUrl = UrlUtils.resolveV2MediaUrl(thumbPath.ifBlank { coverPath }, isFullPage = false)

        val pagesArr = obj.optArray("pages") ?: JsonArray(emptyList())
        val pages = ArrayList<Page>(pagesArr.size)
        var maxW = 0
        var maxH = 0
        var minW = Int.MAX_VALUE
        var minH = Int.MAX_VALUE
        for (i in pagesArr.indices) {
            val pObj = pagesArr.optObject(i) ?: continue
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
        val tagList = parseTagsArray(obj.optArray("tags"))
        val relatedArr = obj.optArray("related") ?: JsonArray(emptyList())
        val related = ArrayList<GallerySummary>(relatedArr.size)
        for (i in relatedArr.indices) {
            relatedArr.optObject(i)?.let { related.add(parseSummaryItem(it, TitleType.PRETTY)) }
        }
        val numPages = obj.optInt("num_pages", pages.size).coerceAtLeast(pages.size)
        val isOnlineFav = if (obj.hasKey("is_favorited") && obj["is_favorited"] !is kotlinx.serialization.json.JsonNull) {
            obj.optBoolean("is_favorited", false)
        } else {
            obj.optBoolean("favorited", false)
        }
        val parsedCommentCount = when {
            obj.hasKey("num_comments") && obj["num_comments"] !is kotlinx.serialization.json.JsonNull -> {
                obj.optInt("num_comments", -1).coerceAtLeast(0)
            }
            obj.hasKey("comment_count") && obj["comment_count"] !is kotlinx.serialization.json.JsonNull -> {
                obj.optInt("comment_count", -1).coerceAtLeast(0)
            }
            obj.optArray("comments") != null -> {
                obj.optArray("comments")!!.size
            }
            obj.optObject("comments") != null -> {
                obj.optObject("comments")!!.optInt("total", -1).coerceAtLeast(0)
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

    private fun extractTagIds(arr: JsonArray?): List<Int> {
        if (arr == null || arr.isEmpty()) return emptyList()
        val out = ArrayList<Int>(arr.size)
        for (i in arr.indices) {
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

    private fun parseTagsArray(arr: JsonArray?): TagList {
        if (arr == null || arr.isEmpty()) return TagList()
        val list = ArrayList<Tag>(arr.size)
        for (i in arr.indices) {
            val t = arr.optObject(i) ?: continue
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
        return TagList.fromFlatList(list)
    }

    private fun extractSummaryTitle(obj: JsonObject, titleType: TitleType): String {
        val titleObj = obj.optObject("title")
        val eng = UrlUtils.unescapeUnicode(titleObj?.optString("english").orEmpty().ifBlank { obj.optString("english_title") })
        val jp = UrlUtils.unescapeUnicode(titleObj?.optString("japanese").orEmpty().ifBlank { obj.optString("japanese_title") })
        val pretty = UrlUtils.unescapeUnicode(titleObj?.optString("pretty").orEmpty().ifBlank { eng.ifBlank { jp } })
        val order = when (titleType) {
            TitleType.PRETTY -> listOf(pretty, eng, jp)
            TitleType.ENGLISH -> listOf(eng, pretty, jp)
            TitleType.JAPANESE -> listOf(jp, pretty, eng)
        }
        return order.firstOrNull { it.trim().length > 2 }?.trim()
            ?: order.firstOrNull { it.isNotBlank() }?.trim()
            ?: "Gallery #${obj.optInt("id", 0)}"
    }

    private fun parseLanguageFallback(raw: String?): Language = when (raw?.trim()?.lowercase()) {
        "english" -> Language.ENGLISH
        "japanese" -> Language.JAPANESE
        "chinese" -> Language.CHINESE
        else -> Language.UNKNOWN
    }

    private suspend fun executeStringGet(url: String): String {
        val resp = httpProvider.executeApiRequest(method = HttpMethod.Get, url = url)
        val body = resp.bodyText
        if (resp.statusCode !in 200..299) {
            throw buildApiException(resp, body)
        }
        return body
    }

    private suspend fun executeJsonPost(
        url: String,
        payload: JsonObject,
        useAuthClient: Boolean = false
    ): String {
        val resp = httpProvider.executeApiRequest(
            useAuthClient = useAuthClient,
            method = HttpMethod.Post,
            url = url,
            jsonBody = payload.toString(),
            allowRetry = false
        )
        val body = resp.bodyText
        if (resp.statusCode !in 200..299) {
            throw buildApiException(resp, body)
        }
        return body
    }

    private fun buildApiException(resp: ApiHttpResult, body: String): MetaApiException {
        val parsed = ApiErrorParser.parseHttpError(
            statusCode = resp.statusCode,
            contentType = resp.headers[HttpHeaders.ContentType],
            cfMitigatedHeader = resp.headers["cf-mitigated"],
            retryAfterHeader = resp.headers[HttpHeaders.RetryAfter],
            body = body
        )
        return MetaApiException(apiError = parsed, statusCode = resp.statusCode)
    }

    private fun buildUrl(base: String, configure: URLBuilder.() -> Unit): String {
        return URLBuilder(base).apply(configure).buildString()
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
        private val CREATOR_BRACKET_REGEX = Regex("^(?:\\([^)]*\\)\\s*)?\\[([^\\]]+)\\]")
        private val GROUP_ARTIST_PAREN_REGEX = Regex("^(.+?)\\s*\\(([^)]+)\\)$")

        fun parseAuthUserInfo(obj: JsonObject): AuthUserInfo {
            val roles = ArrayList<String>()
            obj.optArray("roles")?.let { arr ->
                for (i in arr.indices) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(roles::add)
                }
            }
            val permissions = ArrayList<String>()
            obj.optArray("permissions")?.let { arr ->
                for (i in arr.indices) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(permissions::add)
                }
            }
            val username = obj.optString("username").trim()
            val email = obj.optString("email").trim().takeIf { it.isNotEmpty() && it != "null" }
            return AuthUserInfo(
                id = obj.optInt("id", -1),
                username = username,
                slug = obj.optString("slug").trim().ifBlank { username },
                avatarUrl = UrlUtils.normalizeAvatarUrl(obj.optString("avatar_url")),
                theme = obj.optString("theme").trim().ifBlank { "black" },
                isStaff = obj.optBoolean("is_staff", false),
                isSuperuser = obj.optBoolean("is_superuser", false),
                about = obj.optString("about"),
                favoriteTags = obj.optString("favorite_tags"),
                email = email,
                roles = roles,
                permissions = permissions
            )
        }

        fun parseAuthSessionPayload(obj: JsonObject): AuthSessionPayload? {
            val accessToken = obj.optString("access_token").trim()
            val refreshToken = obj.optString("refresh_token").trim()
            val userObj = obj.optObject("user") ?: return null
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
                    "Rate limited by nhentai — please wait ${secs}s and tap Retry."
                } else {
                    "Rate limited by nhentai — please wait a moment and tap Retry."
                }
            }
            if (error is HttpStatusException && error.code == 429) {
                val secs = parseRetryAfterSeconds(error.retryAfterHeader)
                return if (secs != null && secs > 0) {
                    "Rate limited by nhentai — please wait ${secs}s and tap Retry."
                } else {
                    "Rate limited by nhentai — please wait a moment and tap Retry."
                }
            }
            return error.message?.takeIf { it.isNotBlank() } ?: fallback
        }
    }
}
