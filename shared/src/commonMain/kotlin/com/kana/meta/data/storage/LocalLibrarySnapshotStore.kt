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
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.withLock
import okio.BufferedSink
import okio.BufferedSource
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

data class LocalLibrarySnapshotEntry(
    val dirPath: String,
    val dirMtimeSec: Long,
    val nomediaMtimeSec: Long,
    val galleryId: Int,
    val mediaId: Int,
    val uploadDateMillis: Long,
    val favoriteCount: Int,
    val expectedTotalPages: Int,
    val hasNomediaMetadata: Boolean,
    val titlePretty: String,
    val titleEnglish: String,
    val titleJapanese: String,
    val coverRelativeName: String,
    val pageNumbers: IntArray,
    val pageRelativeNames: List<String>,
    val tags: TagList,
    val totalSizeBytes: Long = 0L,
    val pageWidths: IntArray = IntArray(0),
    val pageHeights: IntArray = IntArray(0)
) {
    fun toLocalGalleryItem(preferredTitle: TitleType): LocalGalleryItem {
        val dir = dirPath.toPath()
        val folderName = dir.name
        val cleanBase = dirPath.trimEnd('/', '\\')
        val pages = ArrayList<Page>(pageRelativeNames.size)
        for (i in pageRelativeNames.indices) {
            val relName = pageRelativeNames[i]
            val pagePath = cleanBase.toPath() / relName
            val absPath = pagePath.toString()
            val fileUri = PlatformFs.toFileUri(pagePath)
            pages.add(
                Page(
                    index = i,
                    imageUrl = fileUri,
                    thumbUrl = fileUri,
                    width = if (i < pageWidths.size) pageWidths[i] else 0,
                    height = if (i < pageHeights.size) pageHeights[i] else 0,
                    localPath = absPath
                )
            )
        }
        val coverPath = if (coverRelativeName.isNotEmpty()) {
            (cleanBase.toPath() / coverRelativeName).toString()
        } else {
            pages.firstOrNull()?.localPath.orEmpty()
        }
        val lang = tags.language()
        val resolvedPageCount = maxOf(expectedTotalPages, pages.size)
        val detail = GalleryDetail(
            id = galleryId,
            mediaId = mediaId,
            titlePretty = titlePretty.ifBlank { folderName },
            titleEnglish = titleEnglish.ifBlank { folderName },
            titleJapanese = titleJapanese,
            favoriteCount = favoriteCount,
            uploadDateMillis = uploadDateMillis,
            pageCount = resolvedPageCount,
            coverUrl = coverPath,
            thumbnailUrl = coverPath,
            pages = pages,
            tags = tags,
            language = lang,
            isLocal = true,
            localFolderPath = dirPath
        )
        val resolvedTitle = detail.displayTitle(preferredTitle)
        val firstArtist = tags.forType(TagType.ARTIST).firstOrNull()?.name.orEmpty()
        val firstGroup = tags.forType(TagType.GROUP).firstOrNull()?.name.orEmpty()
        val dirMtimeMillis = if (dirMtimeSec > 0L) dirMtimeSec * 1000L else 0L
        val effectiveDate = if (dirMtimeMillis > 0L) dirMtimeMillis else uploadDateMillis
        return LocalGalleryItem(
            id = galleryId,
            folderPath = dirPath,
            folderName = folderName,
            title = resolvedTitle,
            coverFilePath = coverPath,
            pageFiles = pages,
            uploadDateMillis = uploadDateMillis,
            lastModifiedMillis = dirMtimeMillis,
            favoriteCount = favoriteCount,
            tags = tags,
            language = lang,
            hasNomediaMetadata = hasNomediaMetadata,
            detail = detail,
            sortTitle = LocalSortComparators.normalizeKey(resolvedTitle),
            sortDateMillis = effectiveDate,
            sortPageCount = pages.size,
            sortArtist = LocalSortComparators.normalizeKey(firstArtist),
            sortGroup = LocalSortComparators.normalizeKey(firstGroup),
            totalSizeBytes = totalSizeBytes
        )
    }

    companion object {
        fun fromItem(
            item: LocalGalleryItem,
            dirMtimeSec: Long,
            nomediaMtimeSec: Long,
            expectedTotalPages: Int
        ): LocalLibrarySnapshotEntry {
            val detail = item.detail
            val pageCount = item.pageFiles.size
            val nums = IntArray(pageCount)
            val widths = IntArray(pageCount)
            val heights = IntArray(pageCount)
            val relNames = ArrayList<String>(pageCount)
            for (i in 0 until pageCount) {
                val p = item.pageFiles[i]
                val path = p.localPath.orEmpty()
                val rel = extractFileName(path)
                val parsed = LocalLibraryScanner.parsePageFileNameFast(rel)
                nums[i] = if (parsed > 0) parsed else i + 1
                widths[i] = p.width
                heights[i] = p.height
                relNames.add(rel)
            }
            val coverRel = extractFileName(item.coverFilePath)
            val resolvedMtimeSec = if (dirMtimeSec > 0L) {
                dirMtimeSec
            } else if (item.lastModifiedMillis > 0L) {
                item.lastModifiedMillis / 1000L
            } else {
                0L
            }
            return LocalLibrarySnapshotEntry(
                dirPath = item.folderPath,
                dirMtimeSec = resolvedMtimeSec,
                nomediaMtimeSec = nomediaMtimeSec,
                galleryId = item.id,
                mediaId = detail?.mediaId ?: 0,
                uploadDateMillis = item.uploadDateMillis,
                favoriteCount = item.favoriteCount,
                expectedTotalPages = maxOf(expectedTotalPages, detail?.pageCount ?: 0, pageCount),
                hasNomediaMetadata = item.hasNomediaMetadata,
                titlePretty = detail?.titlePretty ?: item.title,
                titleEnglish = detail?.titleEnglish ?: item.title,
                titleJapanese = detail?.titleJapanese.orEmpty(),
                coverRelativeName = coverRel,
                pageNumbers = nums,
                pageRelativeNames = relNames,
                tags = item.tags,
                totalSizeBytes = item.totalSizeBytes,
                pageWidths = widths,
                pageHeights = heights
            )
        }

        private fun extractFileName(path: String): String {
            if (path.isEmpty()) return ""
            val slash = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
            return if (slash >= 0 && slash < path.length - 1) path.substring(slash + 1) else path
        }
    }
}

class LocalLibrarySnapshotStore(
    private val snapshotPath: Path,
    private val fs: FileSystem = PlatformFs.fileSystem
) {
    private val ioLock = PlatformLock()

    fun loadEntries(): List<LocalLibrarySnapshotEntry> {
        ioLock.withLock {
            val meta = runCatching { fs.metadataOrNull(snapshotPath) }.getOrNull()
            if (meta == null || !meta.isRegularFile || (meta.size ?: 0L) < 12L) {
                return emptyList()
            }
            return try {
                val parsed = fs.source(snapshotPath).buffer().use { input ->
                    val magic = input.readInt()
                    if (magic != SNAPSHOT_MAGIC) {
                        return@use null
                    }
                    val version = input.readInt()
                    if (version != FORMAT_VERSION) {
                        return@use null
                    }
                    val entryCount = input.readInt()
                    if (entryCount < 0 || entryCount > MAX_ENTRIES) {
                        return@use null
                    }
                    val out = ArrayList<LocalLibrarySnapshotEntry>(entryCount)
                    for (i in 0 until entryCount) {
                        val dirPath = readStringUtf8(input, MAX_STRING_BYTES)
                        val dirMtimeSec = input.readLong()
                        val nomediaMtimeSec = input.readLong()
                        val galleryId = input.readInt()
                        val mediaId = input.readInt()
                        val uploadDateMillis = input.readLong()
                        val favoriteCount = input.readInt()
                        val expectedTotalPages = input.readInt()
                        val hasNomedia = input.readByte().toInt() != 0
                        val titlePretty = readStringUtf8(input, MAX_STRING_BYTES)
                        val titleEnglish = readStringUtf8(input, MAX_STRING_BYTES)
                        val titleJapanese = readStringUtf8(input, MAX_STRING_BYTES)
                        val coverRel = readStringUtf8(input, MAX_FILENAME_BYTES)

                        val pageCount = input.readInt()
                        if (pageCount < 0 || pageCount > MAX_PAGES_PER_ENTRY) {
                            return@use null
                        }
                        val pageNums = IntArray(pageCount)
                        val pageNames = ArrayList<String>(pageCount)
                        for (p in 0 until pageCount) {
                            pageNums[p] = input.readInt()
                            pageNames.add(readStringUtf8(input, MAX_FILENAME_BYTES))
                        }

                        val tagCount = input.readInt()
                        if (tagCount < 0 || tagCount > MAX_TAGS_PER_ENTRY) {
                            return@use null
                        }
                        val tagsList = if (tagCount > 0) {
                            val parsedTags = ArrayList<Tag>(tagCount)
                            for (t in 0 until tagCount) {
                                val tid = input.readInt()
                                val typeId = input.readByte().toInt()
                                val tcount = input.readInt()
                                val tname = readStringUtf8(input, MAX_FILENAME_BYTES)
                                if (tname.isNotEmpty()) {
                                    parsedTags.add(
                                        Tag(
                                            id = tid,
                                            name = tname,
                                            count = tcount,
                                            type = TagType.fromId(typeId),
                                            status = TagStatus.DEFAULT
                                        )
                                    )
                                }
                            }
                            TagList.fromFlatList(parsedTags)
                        } else {
                            TagList()
                        }

                        if (dirPath.isNotEmpty() && pageNames.isNotEmpty()) {
                            out.add(
                                LocalLibrarySnapshotEntry(
                                    dirPath = dirPath,
                                    dirMtimeSec = dirMtimeSec,
                                    nomediaMtimeSec = nomediaMtimeSec,
                                    galleryId = galleryId,
                                    mediaId = mediaId,
                                    uploadDateMillis = uploadDateMillis,
                                    favoriteCount = favoriteCount,
                                    expectedTotalPages = expectedTotalPages,
                                    hasNomediaMetadata = hasNomedia,
                                    titlePretty = titlePretty,
                                    titleEnglish = titleEnglish,
                                    titleJapanese = titleJapanese,
                                    coverRelativeName = coverRel,
                                    pageNumbers = pageNums,
                                    pageRelativeNames = pageNames,
                                    tags = tagsList
                                )
                            )
                        }
                    }
                    val endMagic = input.readInt()
                    if (endMagic != SNAPSHOT_END_MAGIC) {
                        return@use null
                    }
                    out
                }
                if (parsed == null) {
                    discardCorruptLocked()
                    emptyList()
                } else {
                    parsed
                }
            } catch (t: Throwable) {
                MetaLog.w("Discarding corrupt local library snapshot", t)
                discardCorruptLocked()
                emptyList()
            }
        }
    }

    fun saveEntries(entries: List<LocalLibrarySnapshotEntry>) {
        ioLock.withLock {
            val parent = snapshotPath.parent
            if (parent != null && !fs.exists(parent)) {
                runCatching { fs.createDirectories(parent) }
            }
            val tmpPath = (parent?.let { it / "${snapshotPath.name}.tmp" }) ?: "${snapshotPath}.tmp".toPath()
            try {
                fs.sink(tmpPath).buffer().use { out ->
                    out.writeInt(SNAPSHOT_MAGIC)
                    out.writeInt(FORMAT_VERSION)
                    out.writeInt(entries.size)
                    for (entry in entries) {
                        writeStringUtf8(out, entry.dirPath)
                        out.writeLong(entry.dirMtimeSec)
                        out.writeLong(entry.nomediaMtimeSec)
                        out.writeInt(entry.galleryId)
                        out.writeInt(entry.mediaId)
                        out.writeLong(entry.uploadDateMillis)
                        out.writeInt(entry.favoriteCount)
                        out.writeInt(entry.expectedTotalPages)
                        out.writeByte(if (entry.hasNomediaMetadata) 1 else 0)
                        writeStringUtf8(out, entry.titlePretty)
                        writeStringUtf8(out, entry.titleEnglish)
                        writeStringUtf8(out, entry.titleJapanese)
                        writeStringUtf8(out, entry.coverRelativeName)

                        val pCount = minOf(entry.pageRelativeNames.size, entry.pageNumbers.size)
                        out.writeInt(pCount)
                        for (p in 0 until pCount) {
                            out.writeInt(entry.pageNumbers[p])
                            writeStringUtf8(out, entry.pageRelativeNames[p])
                        }

                        val allTags = entry.tags.allTags
                        out.writeInt(allTags.size)
                        for (tag in allTags) {
                            out.writeInt(tag.id)
                            out.writeByte(tag.type.id)
                            out.writeInt(tag.count)
                            writeStringUtf8(out, tag.name)
                        }
                    }
                    out.writeInt(SNAPSHOT_END_MAGIC)
                    out.flush()
                }
                val moved = runCatching {
                    if (fs.exists(snapshotPath)) fs.delete(snapshotPath, mustExist = false)
                    fs.atomicMove(tmpPath, snapshotPath)
                    true
                }.getOrDefault(false)
                if (!moved) {
                    runCatching {
                        fs.copy(tmpPath, snapshotPath)
                        fs.delete(tmpPath, mustExist = false)
                    }
                }
            } catch (t: Throwable) {
                MetaLog.w("Failed saving local library snapshot", t)
                runCatching { fs.delete(tmpPath, mustExist = false) }
            }
        }
    }

    fun clear() {
        ioLock.withLock {
            runCatching { fs.delete(snapshotPath, mustExist = false) }
        }
    }

    private fun discardCorruptLocked() {
        runCatching { fs.delete(snapshotPath, mustExist = false) }
    }

    private fun writeStringUtf8(out: BufferedSink, value: String) {
        if (value.isEmpty()) {
            out.writeInt(0)
            return
        }
        val bytes = value.encodeToByteArray()
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readStringUtf8(input: BufferedSource, maxLen: Int): String {
        val len = input.readInt()
        if (len == 0) return ""
        if (len < 0 || len > maxLen) {
            throw IllegalStateException("Corrupt snapshot string length: $len")
        }
        val bytes = input.readByteArray(len.toLong())
        return bytes.decodeToString()
    }

    companion object {
        const val SNAPSHOT_FILE_NAME: String = "meta_local_library_snapshot.bin"
        private const val SNAPSHOT_MAGIC: Int = 0x4D4C5353
        private const val SNAPSHOT_END_MAGIC: Int = 0x4D4C5345
        private const val FORMAT_VERSION: Int = 1
        private const val MAX_ENTRIES: Int = 100_000
        private const val MAX_PAGES_PER_ENTRY: Int = 32_768
        private const val MAX_TAGS_PER_ENTRY: Int = 4_096
        private const val MAX_STRING_BYTES: Int = 65_536
        private const val MAX_FILENAME_BYTES: Int = 1_024
    }
}
