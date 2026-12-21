package com.kana.meta.data.storage

import android.content.Context
import android.os.SystemClock
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.Size
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.LocalSortComparators
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.cache.MetaLz4Codec
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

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
        val dir = File(dirPath)
        val containerFormat = ArchiveDocumentEngine.detectContainerFormat(dirPath)
        val folderName = if (containerFormat.isArchiveFile) dir.nameWithoutExtension.ifBlank { dir.name } else dir.name
        val cleanBase = dirPath.trimEnd('/', '\\')
        val sep = File.separatorChar
        val pages = ArrayList<Page>(pageRelativeNames.size)
        var maxW = 0
        var maxH = 0
        var minW = Int.MAX_VALUE
        var minH = Int.MAX_VALUE
        var hasDims = false
        for (i in pageRelativeNames.indices) {
            val relName = pageRelativeNames[i]
            val w = if (i < pageWidths.size) pageWidths[i].coerceAtLeast(0) else 0
            val h = if (i < pageHeights.size) pageHeights[i].coerceAtLeast(0) else 0
            if (w > 0 && h > 0) {
                hasDims = true
                if (w > maxW) maxW = w
                if (h > maxH) maxH = h
                if (w < minW) minW = w
                if (h < minH) minH = h
            }
            when (containerFormat) {
                LocalContainerFormat.FOLDER -> {
                    val absPath = "$cleanBase$sep$relName"
                    val fileUri = LocalLibraryScanner.fileUrlFromPath(absPath)
                    pages.add(
                        Page(
                            index = i,
                            imageUrl = fileUri,
                            thumbUrl = fileUri,
                            width = w,
                            height = h,
                            localPath = absPath
                        )
                    )
                }
                LocalContainerFormat.CBZ, LocalContainerFormat.ZIP -> {
                    val archiveUri = ArchivePageUri.forZipEntry(dirPath, relName)
                    pages.add(
                        Page(
                            index = i,
                            imageUrl = archiveUri,
                            thumbUrl = archiveUri,
                            width = w,
                            height = h,
                            localPath = archiveUri
                        )
                    )
                }
                LocalContainerFormat.PDF -> {
                    val pageZero = relName.toIntOrNull() ?: i
                    val archiveUri = ArchivePageUri.forPdfPage(dirPath, pageZero)
                    pages.add(
                        Page(
                            index = i,
                            imageUrl = archiveUri,
                            thumbUrl = archiveUri,
                            width = w,
                            height = h,
                            localPath = archiveUri
                        )
                    )
                }
            }
        }
        val coverPath = when (containerFormat) {
            LocalContainerFormat.FOLDER -> {
                if (coverRelativeName.isNotEmpty()) {
                    "$cleanBase$sep$coverRelativeName"
                } else {
                    pages.firstOrNull()?.localPath.orEmpty()
                }
            }
            LocalContainerFormat.CBZ, LocalContainerFormat.ZIP, LocalContainerFormat.PDF -> {
                val cachedCover = coverRelativeName.takeIf { it.isNotEmpty() && File(it).isFile }
                cachedCover ?: pages.firstOrNull()?.imageUrl.orEmpty()
            }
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
            localFolderPath = dirPath,
            maxSize = if (hasDims) Size(maxW, maxH) else Size(),
            minSize = if (hasDims) Size(minW, minH) else Size()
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
            totalSizeBytes = totalSizeBytes,
            containerFormat = containerFormat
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
            val isArchive = item.containerFormat.isArchiveFile
            val pageCount = item.pageFiles.size
            val nums = IntArray(pageCount)
            val widths = IntArray(pageCount)
            val heights = IntArray(pageCount)
            val relNames = ArrayList<String>(pageCount)
            for (i in 0 until pageCount) {
                val p = item.pageFiles[i]
                val path = p.localPath.orEmpty()
                val parsedUri = if (isArchive) ArchivePageUri.parse(path.ifEmpty { p.imageUrl }) else null
                val rel = when (parsedUri) {
                    is ParsedArchiveUri.ZipEntryRef -> parsedUri.entryName
                    is ParsedArchiveUri.PdfPageRef -> parsedUri.pageZeroBased.toString()
                    null -> extractFileName(path)
                }
                val parsed = if (isArchive) i + 1 else LocalLibraryScanner.parsePageNumber(rel)
                nums[i] = if (parsed > 0) parsed else i + 1
                widths[i] = p.width.coerceIn(0, 65535)
                heights[i] = p.height.coerceIn(0, 65535)
                relNames.add(rel)
            }
            val coverRel = if (isArchive) {
                if (ArchivePageUri.isArchiveUri(item.coverFilePath)) "" else item.coverFilePath
            } else {
                extractFileName(item.coverFilePath)
            }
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
    private val snapshotFile: File
) {
    constructor(appContext: Context) : this(File(appContext.filesDir, SNAPSHOT_FILE_NAME))

    private val ioLock = Any()

    fun loadEntries(): List<LocalLibrarySnapshotEntry> {
        synchronized(ioLock) {
            val fileLen = if (snapshotFile.isFile) snapshotFile.length() else -1L
            if (fileLen < 12L || fileLen > MAX_SNAPSHOT_FILE_BYTES) {
                if (fileLen > MAX_SNAPSHOT_FILE_BYTES) {
                    MetaLog.w("LocalLibrary", "Snapshot file exceeds max size ($fileLen B); discarding")
                    discardCorruptLocked()
                } else {
                    MetaLog.i("LocalLibrary", "Snapshot file absent or empty on load (bytes=$fileLen)")
                }
                return emptyList()
            }
            val startMs = SystemClock.elapsedRealtime()
            return try {
                val rawFileBytes = snapshotFile.readBytes()
                val decodedBytes = MetaLz4Codec.decompressAuto(rawFileBytes) ?: run {
                    MetaLog.w("LocalLibrary", "Snapshot LZ4 decompression returned null (rawBytes=${rawFileBytes.size}); discarding")
                    discardCorruptLocked()
                    return emptyList()
                }
                if (decodedBytes.size < 12) {
                    MetaLog.w("LocalLibrary", "Snapshot decoded payload too short (${decodedBytes.size}B); discarding")
                    discardCorruptLocked()
                    return emptyList()
                }
                DataInputStream(ByteArrayInputStream(decodedBytes)).use { input ->
                    val magic = input.readInt()
                    if (magic != SNAPSHOT_MAGIC) {
                        MetaLog.w("LocalLibrary", "Snapshot header magic mismatch (0x${Integer.toHexString(magic)}); discarding")
                        discardCorruptLocked()
                        return emptyList()
                    }
                    val version = input.readInt()
                    if (version != FORMAT_VERSION_V1 && version != FORMAT_VERSION) {
                        MetaLog.w("LocalLibrary", "Unsupported snapshot version ($version); discarding")
                        discardCorruptLocked()
                        return emptyList()
                    }
                    val entryCount = input.readInt()
                    if (entryCount < 0 || entryCount > MAX_ENTRIES) {
                        MetaLog.w("LocalLibrary", "Invalid snapshot entryCount ($entryCount); discarding")
                        discardCorruptLocked()
                        return emptyList()
                    }
                    val out = ArrayList<LocalLibrarySnapshotEntry>(entryCount.coerceAtMost(4096))
                    for (i in 0 until entryCount) {
                        val dirPath = readString(input, MAX_STRING_BYTES)
                        val dirMtimeSec = input.readLong()
                        val nomediaMtimeSec = input.readLong()
                        val totalSizeBytes = if (version >= FORMAT_VERSION) input.readLong().coerceAtLeast(0L) else 0L
                        val galleryId = input.readInt()
                        val mediaId = input.readInt()
                        val uploadDateMillis = input.readLong()
                        val favoriteCount = input.readInt()
                        val expectedTotalPages = input.readInt()
                        val hasNomedia = input.readByte().toInt() != 0
                        val titlePretty = readString(input, MAX_STRING_BYTES)
                        val titleEnglish = readString(input, MAX_STRING_BYTES)
                        val titleJapanese = readString(input, MAX_STRING_BYTES)
                        val coverRel = readString(input, MAX_FILENAME_BYTES)

                        val pageCount = input.readInt()
                        if (pageCount < 0 || pageCount > MAX_PAGES_PER_ENTRY) {
                            discardCorruptLocked()
                            return emptyList()
                        }
                        val pageNums = IntArray(pageCount)
                        val pageWidths = IntArray(pageCount)
                        val pageHeights = IntArray(pageCount)
                        val pageNames = ArrayList<String>(pageCount.coerceAtMost(1024))
                        for (p in 0 until pageCount) {
                            pageNums[p] = input.readInt()
                            if (version >= FORMAT_VERSION) {
                                pageWidths[p] = input.readUnsignedShort()
                                pageHeights[p] = input.readUnsignedShort()
                            }
                            pageNames.add(readString(input, MAX_FILENAME_BYTES))
                        }

                        val tagCount = input.readInt()
                        if (tagCount < 0 || tagCount > MAX_TAGS_PER_ENTRY) {
                            discardCorruptLocked()
                            return emptyList()
                        }
                        val tagsList = if (tagCount > 0) {
                            val parsed = ArrayList<Tag>(tagCount)
                            for (t in 0 until tagCount) {
                                val tid = input.readInt()
                                val typeId = input.readByte().toInt()
                                val tcount = input.readInt()
                                val tname = readString(input, MAX_FILENAME_BYTES)
                                if (tname.isNotEmpty()) {
                                    parsed.add(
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
                            TagList.fromFlatList(parsed)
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
                                    tags = tagsList,
                                    totalSizeBytes = totalSizeBytes,
                                    pageWidths = pageWidths,
                                    pageHeights = pageHeights
                                )
                            )
                        }
                    }
                    val endMagic = input.readInt()
                    if (endMagic != SNAPSHOT_END_MAGIC) {
                        MetaLog.w("LocalLibrary", "Snapshot footer magic mismatch (0x${Integer.toHexString(endMagic)}); discarding")
                        discardCorruptLocked()
                        return emptyList()
                    }
                    val elapsedMs = SystemClock.elapsedRealtime() - startMs
                    MetaLog.i(
                        "LocalLibrary",
                        "Loaded snapshot v$version: entries=${out.size}/$entryCount, fileBytes=${rawFileBytes.size}, decodedBytes=${decodedBytes.size}, ${elapsedMs}ms"
                    )
                    out
                }
            } catch (t: Throwable) {
                MetaLog.w("LocalLibrary", "Discarding corrupt local library snapshot", t)
                discardCorruptLocked()
                emptyList()
            }
        }
    }

    fun saveEntries(entries: List<LocalLibrarySnapshotEntry>) {
        synchronized(ioLock) {
            val parent = snapshotFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmpFile = File(snapshotFile.parentFile, "${snapshotFile.name}.tmp")
            try {
                val rawBuffer = ByteArrayOutputStream(maxOf(4096, entries.size * 384))
                val utf8Scratch = ByteArray(4096)
                DataOutputStream(rawBuffer).use { out ->
                    out.writeInt(SNAPSHOT_MAGIC)
                    out.writeInt(FORMAT_VERSION)
                    out.writeInt(entries.size)
                    for (entry in entries) {
                        writeString(out, entry.dirPath, MAX_STRING_BYTES, utf8Scratch)
                        out.writeLong(entry.dirMtimeSec)
                        out.writeLong(entry.nomediaMtimeSec)
                        out.writeLong(entry.totalSizeBytes.coerceAtLeast(0L))
                        out.writeInt(entry.galleryId)
                        out.writeInt(entry.mediaId)
                        out.writeLong(entry.uploadDateMillis)
                        out.writeInt(entry.favoriteCount)
                        out.writeInt(entry.expectedTotalPages)
                        out.writeByte(if (entry.hasNomediaMetadata) 1 else 0)
                        writeString(out, entry.titlePretty, MAX_STRING_BYTES, utf8Scratch)
                        writeString(out, entry.titleEnglish, MAX_STRING_BYTES, utf8Scratch)
                        writeString(out, entry.titleJapanese, MAX_STRING_BYTES, utf8Scratch)
                        writeString(out, entry.coverRelativeName, MAX_FILENAME_BYTES, utf8Scratch)

                        val pCount = minOf(entry.pageRelativeNames.size, entry.pageNumbers.size, MAX_PAGES_PER_ENTRY)
                        out.writeInt(pCount)
                        for (p in 0 until pCount) {
                            out.writeInt(entry.pageNumbers[p])
                            val w = if (p < entry.pageWidths.size) entry.pageWidths[p].coerceIn(0, 65535) else 0
                            val h = if (p < entry.pageHeights.size) entry.pageHeights[p].coerceIn(0, 65535) else 0
                            out.writeShort(w)
                            out.writeShort(h)
                            writeString(out, entry.pageRelativeNames[p], MAX_FILENAME_BYTES, utf8Scratch)
                        }

                        val allTags = entry.tags.allTags
                        val tCount = minOf(allTags.size, MAX_TAGS_PER_ENTRY)
                        out.writeInt(tCount)
                        for (t in 0 until tCount) {
                            val tag = allTags[t]
                            out.writeInt(tag.id)
                            out.writeByte(tag.type.id)
                            out.writeInt(tag.count)
                            writeString(out, tag.name, MAX_FILENAME_BYTES, utf8Scratch)
                        }
                    }
                    out.writeInt(SNAPSHOT_END_MAGIC)
                    out.flush()
                }
                val rawBytes = rawBuffer.toByteArray()
                val compressedPayload = MetaLz4Codec.compressFrame(rawBytes)
                FileOutputStream(tmpFile).use { fos ->
                    val fileOut = BufferedOutputStream(fos, 32768)
                    fileOut.write(compressedPayload)
                    fileOut.flush()
                    runCatching { fos.fd.sync() }
                }
                if (!tmpFile.renameTo(snapshotFile)) {
                    if (snapshotFile.exists()) {
                        snapshotFile.delete()
                    }
                    if (!tmpFile.renameTo(snapshotFile)) {
                        tmpFile.copyTo(snapshotFile, overwrite = true)
                        tmpFile.delete()
                    }
                }
                MetaLog.i(
                    "LocalLibrary",
                    "Saved snapshot v$FORMAT_VERSION: entries=${entries.size}, rawBytes=${rawBytes.size}, fileBytes=${snapshotFile.length()}"
                )
            } catch (t: Throwable) {
                MetaLog.w("LocalLibrary", "Failed saving local library snapshot", t)
                runCatching { tmpFile.delete() }
            }
        }
    }

    fun clear() {
        synchronized(ioLock) {
            runCatching { snapshotFile.delete() }
        }
    }

    fun snapshotFileSizeBytes(): Long {
        return synchronized(ioLock) {
            if (snapshotFile.isFile) snapshotFile.length() else 0L
        }
    }

    private fun discardCorruptLocked() {
        runCatching { snapshotFile.delete() }
    }

    private fun writeString(out: DataOutputStream, value: String, maxBytes: Int, scratch: ByteArray) {
        if (value.isEmpty()) {
            out.writeInt(0)
            return
        }
        val strLen = value.length
        if (strLen * 3 <= scratch.size && strLen * 3 <= maxBytes) {
            var pos = 0
            var i = 0
            while (i < strLen) {
                val ch = value[i].code
                if (ch < 0x80) {
                    scratch[pos++] = ch.toByte()
                    i++
                } else if (ch < 0x800) {
                    scratch[pos++] = (0xC0 or (ch ushr 6)).toByte()
                    scratch[pos++] = (0x80 or (ch and 0x3F)).toByte()
                    i++
                } else if (ch in 0xD800..0xDBFF && i + 1 < strLen) {
                    val low = value[i + 1].code
                    if (low in 0xDC00..0xDFFF) {
                        val cp = 0x10000 + ((ch - 0xD800) shl 10) + (low - 0xDC00)
                        if (pos + 4 > scratch.size) break
                        scratch[pos++] = (0xF0 or (cp ushr 18)).toByte()
                        scratch[pos++] = (0x80 or ((cp ushr 12) and 0x3F)).toByte()
                        scratch[pos++] = (0x80 or ((cp ushr 6) and 0x3F)).toByte()
                        scratch[pos++] = (0x80 or (cp and 0x3F)).toByte()
                        i += 2
                    } else {
                        scratch[pos++] = 0x3F
                        i++
                    }
                } else {
                    scratch[pos++] = (0xE0 or (ch ushr 12)).toByte()
                    scratch[pos++] = (0x80 or ((ch ushr 6) and 0x3F)).toByte()
                    scratch[pos++] = (0x80 or (ch and 0x3F)).toByte()
                    i++
                }
            }
            if (i == strLen) {
                out.writeInt(pos)
                out.write(scratch, 0, pos)
                return
            }
        }
        val rawBytes = value.toByteArray(StandardCharsets.UTF_8)
        if (rawBytes.size <= maxBytes) {
            out.writeInt(rawBytes.size)
            out.write(rawBytes)
            return
        }
        var clampedLen = maxBytes
        while (clampedLen > 0 && (rawBytes[clampedLen].toInt() and 0xC0) == 0x80) {
            clampedLen--
        }
        out.writeInt(clampedLen)
        if (clampedLen > 0) {
            out.write(rawBytes, 0, clampedLen)
        }
    }

    private fun readString(input: DataInputStream, maxLen: Int): String {
        val len = input.readInt()
        if (len == 0) return ""
        if (len < 0 || len > maxLen || len > input.available()) {
            throw IllegalStateException("Corrupt snapshot string length: $len")
        }
        val bytes = ByteArray(len)
        input.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    companion object {
        const val SNAPSHOT_FILE_NAME: String = "meta_local_library_snapshot.bin"
        private const val MAX_SNAPSHOT_FILE_BYTES: Long = 32L * 1024L * 1024L
        private const val SNAPSHOT_MAGIC: Int = 0x4D4C5353
        private const val SNAPSHOT_END_MAGIC: Int = 0x4D4C5345
        private const val FORMAT_VERSION_V1: Int = 1
        private const val FORMAT_VERSION: Int = 2
        private const val MAX_ENTRIES: Int = 100_000
        private const val MAX_PAGES_PER_ENTRY: Int = 32_768
        private const val MAX_TAGS_PER_ENTRY: Int = 4_096
        private const val MAX_STRING_BYTES: Int = 65_536
        private const val MAX_FILENAME_BYTES: Int = 2_048
    }
}
