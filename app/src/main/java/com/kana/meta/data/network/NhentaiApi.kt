package com.kana.meta.data.network

import com.kana.meta.core.model.CommentItem
import com.kana.meta.core.model.FeedPage
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Ranges
import com.kana.meta.core.model.RecentCommentItem
import com.kana.meta.core.model.RecentFavoriteItem
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.SpecialTagIds
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.model.UserProfileData
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.UrlUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import org.jsoup.Jsoup
import java.io.IOException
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

class NhentaiApi(
    private val client: OkHttpClient,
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
            val url = "${UrlUtils.apiBaseUrl()}galleries".toHttpUrl().newBuilder()
                .addQueryParameter("page", page.coerceAtLeast(1).toString())
                .build()
            return fetchGalleryList(url.toString(), page, titleType)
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

        val urlBuilder = "${UrlUtils.apiBaseUrl()}search".toHttpUrl().newBuilder()
            .addQueryParameter("query", finalQuery)
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
        sort.urlAddition?.let { urlBuilder.addQueryParameter("sort", it) }
        return fetchGalleryList(urlBuilder.build().toString(), page, titleType)
    }

    suspend fun fetchGalleryDetail(id: Int, includeRelatedAndFav: Boolean = true): GalleryDetail {
        val urlBuilder = "${UrlUtils.apiBaseUrl()}galleries/$id".toHttpUrl().newBuilder()
        if (includeRelatedAndFav) {
            urlBuilder.addQueryParameter("include", "related,favorite")
        }
        val body = executeStringGet(urlBuilder.build().toString())
        val obj = JSONObject(body)
        if (obj.has("error")) throw IOException(obj.optString("error", "Gallery not found"))
        val detail = parseGalleryDetail(obj)
        val relatedArr = obj.optJSONArray("related")
        if (relatedArr == null || relatedArr.length() == 0 || tagResolver == null) {
            return detail
        }
        val hydratedRelated = hydrateSummaryArray(relatedArr, TitleType.PRETTY)
        return detail.copy(related = hydratedRelated)
    }

    suspend fun fetchRandomGallery(): GalleryDetail {
        val randomBody = executeStringGet("${UrlUtils.apiBaseUrl()}galleries/random")
        val id = JSONObject(randomBody).optInt("id", -1)
        if (id <= 0) throw IOException("Random endpoint returned invalid ID")
        return fetchGalleryDetail(id, includeRelatedAndFav = true)
    }

    suspend fun setOnlineFavorite(galleryId: Int, favorite: Boolean): Pair<Int, Boolean> {
        val url = "${UrlUtils.apiBaseUrl()}galleries/$galleryId/favorite"
        val req = Request.Builder().url(url).apply {
            if (favorite) post("".toRequestBody(null)) else delete()
        }.build()
        return executeCall(req).use { resp ->
            val code = resp.code
            val body = resp.body?.string().orEmpty()
            val ok = if (resp.isSuccessful && body.isNotBlank()) {
                runCatching { JSONObject(body).optBoolean("favorited", favorite) == favorite }.getOrDefault(true)
            } else {
                false
            }
            code to ok
        }
    }

    suspend fun fetchRemoteFavoritesPage(page: Int): Triple<Int, Int, List<JSONObject>> {
        val url = "${UrlUtils.apiBaseUrl()}favorites".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .build()
        val req = Request.Builder().url(url).get().build()
        return executeCall(req).use { resp ->
            if (!resp.isSuccessful) {
                throw HttpStatusException(resp.code, "Favorites page $page failed with ${resp.code}", resp.header("Retry-After"))
            }
            val body = resp.body?.string().orEmpty()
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

    suspend fun validateApiKey(candidateKey: String): Boolean {
        val url = "${UrlUtils.apiBaseUrl()}favorites?page=1"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Key ${candidateKey.trim()}")
            .get()
            .build()
        return executeCall(req).use { it.isSuccessful }
    }

    suspend fun fetchComments(galleryId: Int, page: Int = 1): CommentsPage {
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
        return CommentsPage(items, page, totalPages, total)
    }

    suspend fun fetchCommentCount(galleryId: Int): Int {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}galleries/$galleryId/comments/count")
        val obj = JSONObject(body)
        return obj.optInt("count", obj.optInt("total", 0))
    }

    suspend fun fetchUserProfile(userId: Int, slug: String): UserProfileData {
        val safeSlug = slug.ifBlank { "user" }
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}users/$userId/$safeSlug")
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
            val thumb = f.optString("thumbnail").ifBlank { f.optJSONObject("thumbnail")?.optString("path").orEmpty() }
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
                    body = c.optString("body").orEmpty()
                )
            )
        }

        return UserProfileData(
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

    suspend fun fetchOnlineBlacklistIds(): Set<Int> {
        val body = executeStringGet("${UrlUtils.apiBaseUrl()}blacklist")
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
        return ids
    }

    suspend fun updateOnlineBlacklist(tagId: Int, add: Boolean): Boolean {
        val payload = JSONObject().apply {
            put("added", JSONArray().apply { if (add) put(tagId) })
            put("removed", JSONArray().apply { if (!add) put(tagId) })
        }
        val req = Request.Builder()
            .url("${UrlUtils.apiBaseUrl()}blacklist")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return executeCall(req).use { resp ->
            resp.isSuccessful && (resp.body?.string()?.contains("true") == true || resp.code in 200..299)
        }
    }

    suspend fun scrapeSignedInIdentity(): AccountIdentity? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(UrlUtils.baseUrl()).get().build()
        executeCall(req).use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val html = resp.body?.string().orEmpty()
            if (html.isBlank()) return@withContext null
            val doc = Jsoup.parse(html)
            val username = doc.selectFirst("span.username")?.text()?.trim().orEmpty()
            if (username.isEmpty()) return@withContext null
            val profileHref = doc.selectFirst("a[href*=/users/]")?.attr("href").orEmpty()
            val match = Regex("/users/(\\d+)/([^/?#]+)").find(profileHref)
            val userId = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
            val slug = match?.groupValues?.getOrNull(2).orEmpty().ifBlank { username }
            val avatar = UrlUtils.normalizeAvatarUrl(doc.selectFirst("img.nav-avatar")?.attr("src"))
            AccountIdentity(username, userId, slug, avatar)
        }
    }

    private suspend fun fetchGalleryList(url: String, page: Int, titleType: TitleType): FeedPage {
        val body = executeStringGet(url)
        val root = JSONObject(body)
        val arr = root.optJSONArray("result") ?: JSONArray()
        val list = hydrateSummaryArray(arr, titleType)
        val totalPages = UrlUtils.computePageCount(
            numPages = root.optInt("num_pages", 0),
            total = root.optInt("total", 0),
            perPage = root.optInt("per_page", 25),
            currentPage = page
        )
        return FeedPage(list, page, totalPages)
    }

    private suspend fun hydrateSummaryArray(arr: JSONArray, titleType: TitleType): List<GallerySummary> {
        val rawItems = ArrayList<JSONObject>(arr.length())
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
                        if (tid > 0) neededTagIds.add(tid)
                    }
                }
            }
        }
        val resolver = tagResolver
        val resolvedTagMap = if (neededTagIds.isNotEmpty() && resolver != null) {
            runCatching { resolver.invoke(neededTagIds) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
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
        val thumbPath = obj.optString("thumbnail").ifBlank { obj.optJSONObject("thumbnail")?.optString("path").orEmpty() }
        val thumbUrl = if (thumbPath.isNotBlank()) {
            UrlUtils.resolveV2MediaUrl(thumbPath, isFullPage = false)
        } else if (mediaId > 0) {
            "https://${UrlUtils.thumbHost()}/galleries/$mediaId/thumb.jpg"
        } else {
            ""
        }
        var tagList = parseTagsArray(obj.optJSONArray("tags"))
        val rawTagIds = extractTagIds(obj.optJSONArray("tag_ids"))
        if (tagList.isEmpty() && rawTagIds.isNotEmpty() && resolvedTagMap.isNotEmpty()) {
            val matched = rawTagIds.mapNotNull { resolvedTagMap[it] }
            if (matched.isNotEmpty()) {
                tagList = TagList.fromFlatList(matched)
            }
        }
        val titleObj = obj.optJSONObject("title")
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
        return GallerySummary(
            id = id,
            mediaId = mediaId,
            title = extractSummaryTitle(obj, titleType),
            thumbnailUrl = thumbUrl,
            pageCount = obj.optInt("num_pages", 0),
            language = lang,
            tags = tagList
        )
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

    fun parseGalleryDetail(obj: JSONObject): GalleryDetail {
        val id = obj.optInt("id", -1)
        val mediaId = obj.optString("media_id").toIntOrNull() ?: obj.optInt("media_id", 0)
        val titleObj = obj.optJSONObject("title")
        val eng = UrlUtils.unescapeUnicode(titleObj?.optString("english").orEmpty().ifBlank { obj.optString("english_title") })
        val jp = UrlUtils.unescapeUnicode(titleObj?.optString("japanese").orEmpty().ifBlank { obj.optString("japanese_title") })
        val pretty = UrlUtils.unescapeUnicode(titleObj?.optString("pretty").orEmpty().ifBlank { eng.ifBlank { jp } })
        val favCount = obj.optInt("num_favorites", 0)
        val rawUpload = obj.optLong("upload_date", 0L)
        val uploadMillis = if (rawUpload in 1L..9_999_999_999L) rawUpload * 1000L else rawUpload
        val coverPath = obj.optJSONObject("cover")?.optString("path").orEmpty()
            .ifBlank { obj.optString("cover") }
        val thumbPath = obj.optJSONObject("thumbnail")?.optString("path").orEmpty()
            .ifBlank { obj.optString("thumbnail") }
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
        val relatedArr = obj.optJSONArray("related") ?: JSONArray()
        val related = ArrayList<GallerySummary>(relatedArr.length())
        for (i in 0 until relatedArr.length()) {
            relatedArr.optJSONObject(i)?.let { related.add(parseSummaryItem(it, TitleType.PRETTY)) }
        }
        val numPages = obj.optInt("num_pages", pages.size).coerceAtLeast(pages.size)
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
            onlineFavorite = obj.optBoolean("favorited", false),
            maxSize = Size(maxW, maxH),
            minSize = Size(if (minW == Int.MAX_VALUE) 0 else minW, if (minH == Int.MAX_VALUE) 0 else minH)
        )
    }

    private fun parseTagsArray(arr: JSONArray?): TagList {
        if (arr == null || arr.length() == 0) return TagList()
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
        return TagList.fromFlatList(list)
    }

    private fun extractSummaryTitle(obj: JSONObject, titleType: TitleType): String {
        val titleObj = obj.optJSONObject("title")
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
        val req = Request.Builder().url(url).get().build()
        return executeCall(req).use { resp ->
            if (!resp.isSuccessful) {
                val retryAfter = resp.header("Retry-After")
                if (resp.code == 429) {
                    throw RateLimitException(
                        message = "Rate limited (HTTP 429) for $url",
                        retryAfterHeader = retryAfter,
                        retryAfterSeconds = parseRetryAfterSeconds(retryAfter)
                    )
                }
                throw HttpStatusException(resp.code, "HTTP ${resp.code} for $url", retryAfter)
            }
            resp.body.string()
        }
    }

    suspend fun executeCall(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isCancelled) {
                    response.close()
                } else {
                    cont.resume(response)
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
        private val CREATOR_BRACKET_REGEX = Regex("^(?:\\([^)]*\\)\\s*)?\\[([^\\]]+)\\]")
        private val GROUP_ARTIST_PAREN_REGEX = Regex("^(.+?)\\s*\\(([^)]+)\\)$")

        fun parseRetryAfterSeconds(header: String?): Int? {
            val trimmed = header?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            return trimmed.toIntOrNull()?.takeIf { it > 0 }
        }

        fun friendlyErrorMessage(error: Throwable, fallback: String): String {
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
