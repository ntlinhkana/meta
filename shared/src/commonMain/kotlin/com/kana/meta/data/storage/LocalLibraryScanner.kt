package com.kana.meta.data.storage

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.LocalSortComparators
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.platform.PlatformFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path

class LocalLibraryScanner(
    private val storageTree: StorageTree? = null,
    private val fs: FileSystem = PlatformFs.fileSystem
) {

    suspend fun scanFolder(
        downloadDir: Path = requireNotNull(storageTree) { "StorageTree required for default downloadFolder" }.downloadFolder,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        if (runCatching { fs.metadataOrNull(downloadDir)?.isDirectory != true }.getOrDefault(true)) {
            return@withContext emptyList()
        }
        val dirs = runCatching { fs.list(downloadDir) }.getOrDefault(emptyList())
            .filter { runCatching { fs.metadataOrNull(it)?.isDirectory == true }.getOrDefault(false) }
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
        downloadDirs: List<Path>,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        val seenPaths = LinkedHashSet<String>()
        val results = ArrayList<LocalGalleryItem>()
        for (dir in downloadDirs) {
            if (runCatching { fs.metadataOrNull(dir)?.isDirectory != true }.getOrDefault(true)) continue
            for (item in scanFolder(dir, preferredTitle)) {
                if (seenPaths.add(item.folderPath)) {
                    results.add(item)
                }
            }
        }
        results
    }

    fun parseLocalFolder(folder: Path, preferredTitle: TitleType = TitleType.PRETTY): LocalGalleryItem? {
        if (runCatching { fs.metadataOrNull(folder)?.isDirectory != true }.getOrDefault(true)) return null
        val files = runCatching { fs.list(folder) }.getOrDefault(emptyList())

        var detectedId = -1
        var nomediaFile: Path? = null
        var nomediaSize = 0L
        val pageEntries = ArrayList<Pair<Int, Path>>()

        for (file in files) {
            val meta = runCatching { fs.metadataOrNull(file) }.getOrNull() ?: continue
            if (meta.isDirectory) continue
            val name = file.name
            if (name == ".nomedia") {
                nomediaFile = file
                nomediaSize = meta.size ?: 0L
                continue
            }
            val dotId = StorageTree.parseDotIdFileName(name)
            if (dotId > 0) {
                detectedId = dotId
                continue
            }
            val pageNum = parsePageFileNameFast(name)
            if (pageNum > 0 && (meta.size ?: 0L) > 0L) {
                pageEntries.add(pageNum to file)
            }
        }

        if (pageEntries.isEmpty()) return null
        pageEntries.sortBy { it.first }
        val pages = pageEntries.mapIndexed { idx, (_, file) ->
            val uri = PlatformFs.toFileUri(file)
            Page(
                index = idx,
                imageUrl = uri,
                thumbUrl = uri,
                localPath = file.toString()
            )
        }
        val coverPath = pageEntries.first().second.toString()

        var metaId = detectedId
        var mediaId = 0
        var uploadMillis = 0L
        var favCount = 0
        var titlePretty = folder.name
        var titleEnglish = folder.name
        var titleJapanese = ""
        var tags = TagList()
        var hasNomedia = false

        if (nomediaFile != null && nomediaSize > 2L) {
            runCatching {
                val text = fs.read(nomediaFile) { readUtf8() }.trim()
                val json = MetaJson.parseObjectOrNull(text)
                if (json != null) {
                    val jsonId = json.optInt("id", -1)
                    if (jsonId > 0) metaId = jsonId
                    mediaId = json.optString("media_id").toIntOrNull() ?: json.optInt("media_id", 0)
                    val rawUpload = json.optLong("upload_date", 0L)
                    uploadMillis = if (rawUpload in 1L..9_999_999_999L) rawUpload * 1000L else rawUpload
                    favCount = json.optInt("num_favorites", 0)

                    val titleObj = json.optObject("title")
                    if (titleObj != null) {
                        val p = titleObj.optString("pretty").trim()
                        val e = titleObj.optString("english").trim()
                        val j = titleObj.optString("japanese").trim()
                        if (p.isNotEmpty()) titlePretty = p
                        if (e.isNotEmpty()) titleEnglish = e
                        if (j.isNotEmpty()) titleJapanese = j
                    }

                    val tagArr = json.optArray("tags")
                    if (tagArr != null && tagArr.isNotEmpty()) {
                        val parsedTags = ArrayList<Tag>(tagArr.size)
                        for (i in tagArr.indices) {
                            val obj = tagArr.optObject(i) ?: continue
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
            localFolderPath = folder.toString()
        )

        val resolvedTitle = detail.displayTitle(preferredTitle)
        val firstArtist = tags.forType(TagType.ARTIST).firstOrNull()?.name.orEmpty()
        val firstGroup = tags.forType(TagType.GROUP).firstOrNull()?.name.orEmpty()
        val lastMod = PlatformFs.lastModifiedMillis(folder)
        val effectiveDate = if (lastMod > 0L) lastMod else uploadMillis

        return LocalGalleryItem(
            id = metaId,
            folderPath = folder.toString(),
            folderName = folder.name,
            title = resolvedTitle,
            coverFilePath = coverPath,
            pageFiles = pages,
            uploadDateMillis = uploadMillis,
            lastModifiedMillis = lastMod,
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

    fun writeNomediaMetadata(folder: Path, detail: GalleryDetail) {
        runCatching {
            val root = buildJsonObject {
                put("id", detail.id)
                put("media_id", detail.mediaId.toString())
                put("upload_date", detail.uploadDateMillis / 1000L)
                put("num_favorites", detail.favoriteCount)
                put("num_pages", detail.pageCount)
                put(
                    "title",
                    buildJsonObject {
                        put("pretty", detail.titlePretty)
                        put("english", detail.titleEnglish)
                        put("japanese", detail.titleJapanese)
                    }
                )
                put(
                    "tags",
                    buildJsonArray {
                        for (tag in detail.tags.allTags) {
                            add(
                                buildJsonObject {
                                    put("id", tag.id)
                                    put("name", tag.name)
                                    put("type", tag.type.single)
                                    put("count", tag.count)
                                }
                            )
                        }
                    }
                )
            }
            PlatformFs.atomicWriteBytes(folder / ".nomedia", root.toString().encodeToByteArray())
            if (detail.id > 0) {
                val marker = folder / ".${detail.id}"
                if (!fs.exists(marker)) {
                    fs.write(marker) { }
                }
            }
        }.onFailure { MetaLog.w("Failed writing .nomedia metadata for ${detail.id}", it) }
    }

    fun countOnDiskPages(folder: Path?): Int {
        if (folder == null) return 0
        if (runCatching { fs.metadataOrNull(folder)?.isDirectory != true }.getOrDefault(true)) return 0
        var count = 0
        val children = runCatching { fs.list(folder) }.getOrDefault(emptyList())
        for (f in children) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (!meta.isDirectory && (meta.size ?: 0L) > 0L && parsePageFileNameFast(f.name) > 0) {
                count++
            }
        }
        return count
    }

    companion object {
        fun parsePageFileNameFast(name: String): Int {
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot >= name.length - 1) return -1
            val extLen = name.length - dot - 1
            if (extLen !in 3..4) return -1
            val extValid = when (extLen) {
                3 -> name.regionMatches(dot + 1, "jpg", 0, 3, ignoreCase = true) ||
                    name.regionMatches(dot + 1, "png", 0, 3, ignoreCase = true) ||
                    name.regionMatches(dot + 1, "gif", 0, 3, ignoreCase = true)
                4 -> name.regionMatches(dot + 1, "webp", 0, 4, ignoreCase = true) ||
                    name.regionMatches(dot + 1, "jpeg", 0, 4, ignoreCase = true)
                else -> false
            }
            if (!extValid) return -1
            var value = 0
            var nonZeroDigits = 0
            for (i in 0 until dot) {
                val d = name[i] - '0'
                if (d !in 0..9) return -1
                if (d != 0 || nonZeroDigits > 0) {
                    nonZeroDigits++
                    if (nonZeroDigits > 9) return -1
                }
                value = value * 10 + d
            }
            return if (value > 0) value else -1
        }
    }
}
