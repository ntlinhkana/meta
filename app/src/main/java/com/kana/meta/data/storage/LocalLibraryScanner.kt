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
import com.kana.meta.core.util.MetaLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

class LocalLibraryScanner(private val storageTree: StorageTree? = null) {

    private data class FolderCacheKey(
        val folderPath: String,
        val preferredTitle: TitleType
    )

    private class CachedFolderEntry(
        val folderMtime: Long,
        val nomediaMtime: Long,
        val nomediaLength: Long,
        val item: LocalGalleryItem
    )

    private val cacheLock = Any()
    private val folderCache = object : LinkedHashMap<FolderCacheKey, CachedFolderEntry>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FolderCacheKey, CachedFolderEntry>?): Boolean {
            return size > MAX_CACHED_FOLDERS
        }
    }

    fun invalidateCache(folderPath: String? = null) {
        synchronized(cacheLock) {
            if (folderPath == null) {
                folderCache.clear()
            } else {
                val iter = folderCache.entries.iterator()
                while (iter.hasNext()) {
                    if (iter.next().key.folderPath == folderPath) {
                        iter.remove()
                    }
                }
            }
        }
    }

    suspend fun scanFolder(
        downloadDir: File = requireNotNull(storageTree) { "StorageTree required for default downloadFolder" }.downloadFolder,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        if (!downloadDir.isDirectory) return@withContext emptyList()
        val dirs = downloadDir.listFiles { file -> file.isDirectory } ?: return@withContext emptyList()
        if (dirs.isEmpty()) return@withContext emptyList()

        val results = arrayOfNulls<LocalGalleryItem>(dirs.size)
        val workerCount = minOf(SCAN_WORKERS, dirs.size)
        if (workerCount <= 1) {
            for (i in dirs.indices) {
                results[i] = parseLocalFolder(dirs[i], preferredTitle)
            }
        } else {
            val cursor = AtomicInteger(0)
            coroutineScope {
                val jobs = ArrayList<kotlinx.coroutines.Job>(workerCount)
                repeat(workerCount) {
                    jobs.add(
                        launch {
                            while (true) {
                                val index = cursor.getAndIncrement()
                                if (index >= dirs.size) break
                                results[index] = parseLocalFolder(dirs[index], preferredTitle)
                            }
                        }
                    )
                }
                jobs.joinAll()
            }
        }
        val out = ArrayList<LocalGalleryItem>(dirs.size)
        for (item in results) {
            if (item != null) out.add(item)
        }
        out
    }

    suspend fun scanDirectories(
        downloadDirs: List<File>,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        val seenPaths = LinkedHashSet<String>()
        val results = ArrayList<LocalGalleryItem>()
        val idToResultIndex = HashMap<Int, Int>()
        for (dir in downloadDirs) {
            val readable = runCatching { dir.isDirectory && dir.canRead() }.getOrDefault(false)
            if (!readable) continue
            for (item in scanFolder(dir, preferredTitle)) {
                val canonicalPath = runCatching { File(item.folderPath).canonicalPath }.getOrElse { item.folderPath }
                if (!seenPaths.add(canonicalPath)) continue
                if (item.id > 0) {
                    val existingIdx = idToResultIndex[item.id]
                    if (existingIdx != null) {
                        val existing = results[existingIdx]
                        if (item.pageFiles.size > existing.pageFiles.size ||
                            (item.pageFiles.size == existing.pageFiles.size && item.hasNomediaMetadata && !existing.hasNomediaMetadata)
                        ) {
                            results[existingIdx] = item
                        }
                    } else {
                        idToResultIndex[item.id] = results.size
                        results.add(item)
                    }
                } else {
                    results.add(item)
                }
            }
        }
        results
    }

    fun parseLocalFolder(folder: File, preferredTitle: TitleType = TitleType.PRETTY): LocalGalleryItem? {
        if (!folder.isDirectory) return null
        val folderPath = folder.absolutePath
        val folderMtime = folder.lastModified()
        val nomediaCandidate = File(folder, ".nomedia")
        val nomediaMtime = if (nomediaCandidate.isFile) nomediaCandidate.lastModified() else 0L
        val nomediaLength = if (nomediaMtime > 0L) nomediaCandidate.length() else 0L
        val cacheKey = FolderCacheKey(folderPath, preferredTitle)
        if (folderMtime > 0L) {
            val cached = synchronized(cacheLock) { folderCache[cacheKey] }
            if (cached != null &&
                cached.folderMtime == folderMtime &&
                cached.nomediaMtime == nomediaMtime &&
                cached.nomediaLength == nomediaLength
            ) {
                return cached.item
            }
        }

        val files = folder.listFiles() ?: return null

        var detectedId = -1
        var nomediaFile: File? = null
        val pageNums = ArrayList<Int>(files.size)
        val pageFiles = ArrayList<File>(files.size)

        for (file in files) {
            val name = file.name
            if (name == ".nomedia") {
                if (file.isFile) nomediaFile = file
                continue
            }
            val parsedId = parseIdMarker(name)
            if (parsedId > 0) {
                if (file.isFile) detectedId = parsedId
                continue
            }
            val pageNum = parsePageNumber(name)
            if (pageNum > 0 && file.isFile && file.length() > 0L) {
                pageNums.add(pageNum)
                pageFiles.add(file)
            }
        }

        val count = pageNums.size
        if (count == 0) return null

        val order = IntArray(count) { it }
        sortPageIndices(order, pageNums)

        val pages = ArrayList<Page>(count)
        for (idx in 0 until count) {
            val file = pageFiles[order[idx]]
            val absPath = file.absolutePath
            val fileUri = fileUrlFromPath(absPath)
            pages.add(
                Page(
                    index = idx,
                    imageUrl = fileUri,
                    thumbUrl = fileUri,
                    localPath = absPath
                )
            )
        }
        val coverPath = pages[0].localPath!!

        var metaId = detectedId
        var mediaId = 0
        var uploadMillis = 0L
        var favCount = 0
        val folderName = folder.name
        var titlePretty = folderName
        var titleEnglish = folderName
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
            }.onFailure { MetaLog.w("Failed parsing .nomedia in $folderName", it) }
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
            localFolderPath = folderPath
        )

        val resolvedTitle = detail.displayTitle(preferredTitle)
        val firstArtist = tags.forType(TagType.ARTIST).firstOrNull()?.name.orEmpty()
        val firstGroup = tags.forType(TagType.GROUP).firstOrNull()?.name.orEmpty()
        val effectiveDate = if (folderMtime > 0L) folderMtime else uploadMillis

        val item = LocalGalleryItem(
            id = metaId,
            folderPath = folderPath,
            folderName = folderName,
            title = resolvedTitle,
            coverFilePath = coverPath,
            pageFiles = pages,
            uploadDateMillis = uploadMillis,
            lastModifiedMillis = folderMtime,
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
        if (folderMtime > 0L) {
            synchronized(cacheLock) {
                folderCache[cacheKey] = CachedFolderEntry(
                    folderMtime = folderMtime,
                    nomediaMtime = nomediaMtime,
                    nomediaLength = nomediaLength,
                    item = item
                )
            }
        }
        return item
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
            invalidateCache(folder.absolutePath)
            storageTree?.invalidateDirectoryCache(folder.parentFile)
        }.onFailure { MetaLog.w("Failed writing .nomedia metadata for ${detail.id}", it) }
    }

    fun countOnDiskPages(folder: File?): Int {
        if (folder == null || !folder.isDirectory) return 0
        val files = folder.listFiles() ?: return 0
        var count = 0
        for (file in files) {
            if (parsePageNumber(file.name) > 0 && file.isFile && file.length() > 0L) {
                count++
            }
        }
        return count
    }

    private fun sortPageIndices(order: IntArray, pageNums: ArrayList<Int>) {
        val n = order.size
        if (n <= 1) return
        var sorted = true
        for (i in 1 until n) {
            if (pageNums[order[i]] < pageNums[order[i - 1]]) {
                sorted = false
                break
            }
        }
        if (sorted) return
        if (n <= 32) {
            for (i in 1 until n) {
                val keyIdx = order[i]
                val keyVal = pageNums[keyIdx]
                var j = i - 1
                while (j >= 0 && pageNums[order[j]] > keyVal) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = keyIdx
            }
            return
        }
        val packed = LongArray(n) { i ->
            (pageNums[i].toLong() shl 32) or (i.toLong() and 0xFFFF_FFFFL)
        }
        java.util.Arrays.sort(packed)
        for (i in 0 until n) {
            order[i] = (packed[i] and 0xFFFF_FFFFL).toInt()
        }
    }

    companion object {
        private const val SCAN_WORKERS = 4
        private const val MAX_CACHED_FOLDERS = 512

        internal fun parseIdMarker(name: String): Int {
            val len = name.length
            if (len < 2 || len > 10 || name[0] != '.') return -1
            var value = 0
            for (i in 1 until len) {
                val digit = name[i].code - '0'.code
                if (digit !in 0..9) return -1
                if (value > (Int.MAX_VALUE - digit) / 10) return -1
                value = value * 10 + digit
            }
            return if (value > 0) value else -1
        }

        internal fun parsePageNumber(name: String): Int {
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot >= name.length - 1) return -1
            if (!isSupportedImageExt(name, dot + 1)) return -1
            if (dot > 9) return -1
            var value = 0
            for (i in 0 until dot) {
                val digit = name[i].code - '0'.code
                if (digit !in 0..9) return -1
                value = value * 10 + digit
            }
            return if (value > 0) value else -1
        }

        private fun isSupportedImageExt(name: String, extStart: Int): Boolean {
            val extLen = name.length - extStart
            return when (extLen) {
                3 -> matchesIgnoreCase3(name, extStart, 'j', 'p', 'g') ||
                    matchesIgnoreCase3(name, extStart, 'p', 'n', 'g') ||
                    matchesIgnoreCase3(name, extStart, 'g', 'i', 'f')
                4 -> matchesIgnoreCase4(name, extStart, 'w', 'e', 'b', 'p') ||
                    matchesIgnoreCase4(name, extStart, 'j', 'p', 'e', 'g')
                else -> false
            }
        }

        private fun matchesIgnoreCase3(s: String, off: Int, c0: Char, c1: Char, c2: Char): Boolean {
            return asciiLower(s[off]) == c0 &&
                asciiLower(s[off + 1]) == c1 &&
                asciiLower(s[off + 2]) == c2
        }

        private fun matchesIgnoreCase4(s: String, off: Int, c0: Char, c1: Char, c2: Char, c3: Char): Boolean {
            return asciiLower(s[off]) == c0 &&
                asciiLower(s[off + 1]) == c1 &&
                asciiLower(s[off + 2]) == c2 &&
                asciiLower(s[off + 3]) == c3
        }

        private fun asciiLower(c: Char): Char {
            return if (c in 'A'..'Z') (c.code + 32).toChar() else c
        }

        internal fun fileUrlFromPath(absolutePath: String): String {
            val normalized = if (File.separatorChar == '\\') {
                absolutePath.replace('\\', '/')
            } else {
                absolutePath
            }
            val needsLeadingSlash = normalized.isEmpty() || normalized[0] != '/'
            var needsEncode = false
            for (i in normalized.indices) {
                val c = normalized[i]
                if (c <= ' ' || c == '%' || c == '#' || c == '?' || c == '[' || c == ']') {
                    needsEncode = true
                    break
                }
            }
            if (!needsEncode) {
                return if (needsLeadingSlash) "file:///$normalized" else "file://$normalized"
            }
            val sb = StringBuilder(normalized.length + 16)
            sb.append(if (needsLeadingSlash) "file:///" else "file://")
            for (i in normalized.indices) {
                val c = normalized[i]
                when (c) {
                    ' ' -> sb.append("%20")
                    '%' -> sb.append("%25")
                    '#' -> sb.append("%23")
                    '?' -> sb.append("%3F")
                    '[' -> sb.append("%5B")
                    ']' -> sb.append("%5D")
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }
    }
}
