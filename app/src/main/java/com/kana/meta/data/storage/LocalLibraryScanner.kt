package com.kana.meta.data.storage

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.LocalSortComparators
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.util.MetaLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

class LocalLibraryScanner(private val storageTree: StorageTree? = null) {

    suspend fun scanFolder(
        downloadDir: File = requireNotNull(storageTree) { "StorageTree required for default downloadFolder" }.downloadFolder,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        if (!downloadDir.isDirectory) return@withContext emptyList()
        val dirs = downloadDir.listFiles { file -> file.isDirectory } ?: return@withContext emptyList()
        if (dirs.isEmpty()) return@withContext emptyList()

        val semaphore = Semaphore(4)
        coroutineScope {
            dirs.map { dir ->
                async {
                    semaphore.withPermit {
                        parseLocalFolder(dir, preferredTitle)
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun scanDirectories(
        downloadDirs: List<File>,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        val seenPaths = LinkedHashSet<String>()
        val results = ArrayList<LocalGalleryItem>()
        for (dir in downloadDirs) {
            if (!dir.isDirectory) continue
            for (item in scanFolder(dir, preferredTitle)) {
                if (seenPaths.add(item.folderPath)) {
                    results.add(item)
                }
            }
        }
        results
    }

    fun parseLocalFolder(folder: File, preferredTitle: TitleType = TitleType.PRETTY): LocalGalleryItem? {
        if (!folder.isDirectory) return null
        val files = folder.listFiles() ?: return null

        var detectedId = -1
        var nomediaFile: File? = null
        val pageEntries = mutableListOf<Pair<Int, File>>()

        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (name == ".nomedia") {
                nomediaFile = file
                continue
            }
            val idMatch = OnboardingDefaults.ID_FILE_REGEX.matchEntire(name)
            if (idMatch != null) {
                idMatch.groupValues[1].toIntOrNull()?.let { detectedId = it }
                continue
            }
            val pageMatch = OnboardingDefaults.PAGE_FILE_REGEX.matchEntire(name)
            if (pageMatch != null) {
                val pageNum = pageMatch.groupValues[1].toIntOrNull()
                if (pageNum != null && pageNum > 0 && file.length() > 0L) {
                    pageEntries.add(pageNum to file)
                }
            }
        }

        if (pageEntries.isEmpty()) return null
        pageEntries.sortBy { it.first }
        val pages = pageEntries.mapIndexed { idx, (_, file) ->
            Page(
                index = idx,
                imageUrl = file.toURI().toString(),
                thumbUrl = file.toURI().toString(),
                localPath = file.absolutePath
            )
        }
        val coverPath = pageEntries.first().second.absolutePath

        var metaId = detectedId
        var mediaId = 0
        var uploadMillis = 0L
        var favCount = 0
        var titlePretty = folder.name
        var titleEnglish = folder.name
        var titleJapanese = ""
        var tags = TagList()
        var hasNomedia = false

        if (nomediaFile != null && nomediaFile.length() > 2L) {
            runCatching {
                val text = nomediaFile.readText(StandardCharsets.UTF_8).trim()
                if (text.startsWith("{")) {
                    val json = JSONObject(text)
                    val jsonId = json.optInt("id", -1)
                    if (jsonId > 0) metaId = jsonId
                    mediaId = json.optString("media_id").toIntOrNull() ?: json.optInt("media_id", 0)
                    val rawUpload = json.optLong("upload_date", 0L)
                    uploadMillis = if (rawUpload in 1L..9_999_999_999L) rawUpload * 1000L else rawUpload
                    favCount = json.optInt("num_favorites", 0)

                    val titleObj = json.optJSONObject("title")
                    if (titleObj != null) {
                        val p = titleObj.optString("pretty").trim()
                        val e = titleObj.optString("english").trim()
                        val j = titleObj.optString("japanese").trim()
                        if (p.isNotEmpty()) titlePretty = p
                        if (e.isNotEmpty()) titleEnglish = e
                        if (j.isNotEmpty()) titleJapanese = j
                    }

                    val tagArr = json.optJSONArray("tags")
                    if (tagArr != null && tagArr.length() > 0) {
                        val parsedTags = ArrayList<Tag>(tagArr.length())
                        for (i in 0 until tagArr.length()) {
                            val obj = tagArr.optJSONObject(i) ?: continue
                            val tid = obj.optInt("id", -1)
                            val tname = obj.optString("name").trim()
                            if (tname.isEmpty()) continue
                            val ttype = TagType.fromSingleName(obj.optString("type"))
                            val tcount = obj.optInt("count", 0)
                            parsedTags.add(Tag(tid, tname, tcount, ttype, TagStatus.DEFAULT))
                        }
                        tags = TagList.fromFlatList(parsedTags)
                    }
                    hasNomedia = true
                }
            }.onFailure { MetaLog.w("Failed parsing .nomedia in ${folder.name}", it) }
        }

        val lang = tags.language()
        val detail = GalleryDetail(
            id = metaId,
            mediaId = mediaId,
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            titleJapanese = titleJapanese,
            favoriteCount = favCount,
            uploadDateMillis = uploadMillis,
            pageCount = pages.size,
            coverUrl = coverPath,
            thumbnailUrl = coverPath,
            pages = pages,
            tags = tags,
            language = lang,
            isLocal = true,
            localFolderPath = folder.absolutePath
        )

        val resolvedTitle = detail.displayTitle(preferredTitle)
        val firstArtist = tags.forType(TagType.ARTIST).firstOrNull()?.name.orEmpty()
        val firstGroup = tags.forType(TagType.GROUP).firstOrNull()?.name.orEmpty()
        val effectiveDate = if (folder.lastModified() > 0L) folder.lastModified() else uploadMillis

        return LocalGalleryItem(
            id = metaId,
            folderPath = folder.absolutePath,
            folderName = folder.name,
            title = resolvedTitle,
            coverFilePath = coverPath,
            pageFiles = pages,
            uploadDateMillis = uploadMillis,
            lastModifiedMillis = folder.lastModified(),
            favoriteCount = favCount,
            tags = tags,
            language = lang,
            hasNomediaMetadata = hasNomedia,
            detail = detail,
            sortTitle = LocalSortComparators.normalizeKey(resolvedTitle),
            sortDateMillis = effectiveDate,
            sortPageCount = pages.size,
            sortArtist = LocalSortComparators.normalizeKey(firstArtist),
            sortGroup = LocalSortComparators.normalizeKey(firstGroup)
        )
    }

    fun writeNomediaMetadata(folder: File, detail: GalleryDetail) {
        runCatching {
            val root = JSONObject().apply {
                put("id", detail.id)
                put("media_id", detail.mediaId.toString())
                put("upload_date", detail.uploadDateMillis / 1000L)
                put("num_favorites", detail.favoriteCount)
                put("num_pages", detail.pageCount)
                put(
                    "title",
                    JSONObject().apply {
                        put("pretty", detail.titlePretty)
                        put("english", detail.titleEnglish)
                        put("japanese", detail.titleJapanese)
                    }
                )
                val tagsJson = JSONArray()
                for (tag in detail.tags.allTags) {
                    tagsJson.put(
                        JSONObject().apply {
                            put("id", tag.id)
                            put("name", tag.name)
                            put("type", tag.type.single)
                            put("count", tag.count)
                        }
                    )
                }
                put("tags", tagsJson)
            }
            val nomedia = File(folder, ".nomedia")
            nomedia.writeText(root.toString(), StandardCharsets.UTF_8)
            if (detail.id > 0) {
                File(folder, ".${detail.id}").createNewFile()
            }
        }.onFailure { MetaLog.w("Failed writing .nomedia metadata for ${detail.id}", it) }
    }

    fun countOnDiskPages(folder: File?): Int {
        if (folder == null || !folder.isDirectory) return 0
        return folder.listFiles()?.count {
            it.isFile && it.length() > 0L && OnboardingDefaults.PAGE_FILE_REGEX.matches(it.name)
        } ?: 0
    }
}
