package com.kana.meta.data.archive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Xml
import androidx.compose.runtime.Immutable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.WyHash
import com.kana.meta.data.storage.LocalLibrarySnapshotEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import java.util.zip.ZipFile
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.math.min
import kotlin.math.roundToInt

enum class LocalContainerFormat(val badgeLabel: String?) {
    FOLDER(null),
    CBZ("CBZ"),
    ZIP("ZIP"),
    PDF("PDF");

    val isArchiveFile: Boolean
        get() = this != FOLDER
}

enum class GalleryDownloadFormat(val storageKey: Int, val displayLabel: String, val extension: String?) {
    FOLDER(0, "Folder (NClientV3 Compatible)", null),
    CBZ(1, "CBZ Archive (.cbz)", "cbz"),
    ZIP(2, "ZIP Archive (.zip)", "zip");

    companion object {
        fun fromStorageKey(key: Int): GalleryDownloadFormat =
            entries.firstOrNull { it.storageKey == key } ?: FOLDER
    }
}

enum class GalleryExportFormat(val code: String, val displayLabel: String, val extension: String, val mimeType: String) {
    CBZ("cbz", "CBZ Comic Archive", "cbz", "application/vnd.comicbook+zip"),
    ZIP("zip", "ZIP Archive", "zip", "application/zip"),
    PDF("pdf", "PDF Document", "pdf", "application/pdf");

    companion object {
        fun fromCode(code: String?): GalleryExportFormat =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ZIP
    }
}

sealed interface ParsedArchiveUri {
    val filePath: String

    data class ZipEntryRef(
        override val filePath: String,
        val entryName: String
    ) : ParsedArchiveUri

    data class PdfPageRef(
        override val filePath: String,
        val pageZeroBased: Int
    ) : ParsedArchiveUri
}

object ArchivePageUri {
    const val SCHEME: String = "meta-archive"
    private const val HOST_ZIP: String = "zip"
    private const val HOST_PDF: String = "pdf"

    fun isArchiveUri(raw: String?): Boolean {
        return raw != null && raw.startsWith("$SCHEME://")
    }

    fun forZipEntry(archivePath: String, entryName: String): String {
        return Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST_ZIP)
            .appendQueryParameter("file", archivePath)
            .appendQueryParameter("entry", entryName)
            .build()
            .toString()
    }

    fun forPdfPage(pdfPath: String, pageZeroBased: Int): String {
        return Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST_PDF)
            .appendQueryParameter("file", pdfPath)
            .appendQueryParameter("page", pageZeroBased.coerceAtLeast(0).toString())
            .build()
            .toString()
    }

    fun parse(raw: String?): ParsedArchiveUri? {
        if (!isArchiveUri(raw)) return null
        return try {
            val uri = Uri.parse(raw)
            if (uri.scheme != SCHEME) return null
            val file = uri.getQueryParameter("file")?.takeIf { it.isNotBlank() } ?: return null
            when (uri.host) {
                HOST_ZIP -> {
                    val entry = uri.getQueryParameter("entry")?.takeIf { it.isNotEmpty() } ?: return null
                    ParsedArchiveUri.ZipEntryRef(filePath = file, entryName = entry)
                }
                HOST_PDF -> {
                    val page = uri.getQueryParameter("page")?.toIntOrNull()?.coerceAtLeast(0) ?: return null
                    ParsedArchiveUri.PdfPageRef(filePath = file, pageZeroBased = page)
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }
}

object NaturalPathComparator : Comparator<String> {
    override fun compare(a: String?, b: String?): Int {
        if (a === b) return 0
        if (a == null) return -1
        if (b == null) return 1
        var ia = 0
        var ib = 0
        val na = a.length
        val nb = b.length
        while (ia < na && ib < nb) {
            val ca = normalizeSlash(a[ia])
            val cb = normalizeSlash(b[ib])
            if (ca == '/' && cb != '/') return -1
            if (cb == '/' && ca != '/') return 1
            if (ca in '0'..'9' && cb in '0'..'9') {
                var za = ia
                while (za < na && a[za] == '0') za++
                var ea = za
                while (ea < na && a[ea] in '0'..'9') ea++

                var zb = ib
                while (zb < nb && b[zb] == '0') zb++
                var eb = zb
                while (eb < nb && b[eb] in '0'..'9') eb++

                val lenA = ea - za
                val lenB = eb - zb
                if (lenA != lenB) return lenA.compareTo(lenB)
                for (k in 0 until lenA) {
                    val diff = a[za + k].compareTo(b[zb + k])
                    if (diff != 0) return diff
                }
                val rawRunDiff = (ea - ia).compareTo(eb - ib)
                if (rawRunDiff != 0) return rawRunDiff
                ia = ea
                ib = eb
            } else {
                val la = ca.lowercaseChar()
                val lb = cb.lowercaseChar()
                if (la != lb) return la.compareTo(lb)
                ia++
                ib++
            }
        }
        return (na - ia).compareTo(nb - ib)
    }

    private fun normalizeSlash(c: Char): Char = if (c == '\\') '/' else c
}

@Immutable
data class ComicInfoMetadata(
    val galleryId: Int = -1,
    val title: String = "",
    val tags: TagList = TagList(),
    val language: Language = Language.UNKNOWN,
    val pageCount: Int = 0
)

object ComicInfoXmlCodec {
    private val NHENTAI_ID_REGEX = Regex("""/g/(\d{1,8})""")

    fun parse(input: InputStream): ComicInfoMetadata? {
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(input, "UTF-8")

            var title = ""
            var series = ""
            var number = ""
            var pageCount = 0
            var webUrl = ""
            var notes = ""
            var langIso = ""
            val flatTags = ArrayList<Tag>(16)
            var nextSyntheticTagId = -1000

            fun addCsvTags(csv: String, type: TagType) {
                if (csv.isBlank()) return
                val parts = csv.split(',', ';')
                for (raw in parts) {
                    val clean = raw.trim()
                    if (clean.isNotEmpty()) {
                        flatTags.add(
                            Tag(
                                id = nextSyntheticTagId--,
                                name = clean.lowercase(Locale.ROOT),
                                count = 0,
                                type = type,
                                status = TagStatus.DEFAULT
                            )
                        )
                    }
                }
            }

            var currentTag = ""
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> currentTag = parser.name.orEmpty()
                    XmlPullParser.TEXT -> {
                        val text = parser.text?.trim().orEmpty()
                        if (text.isNotEmpty() && currentTag.isNotEmpty()) {
                            when (currentTag.lowercase(Locale.ROOT)) {
                                "title" -> if (title.isEmpty()) title = text
                                "series" -> if (series.isEmpty()) series = text
                                "number" -> if (number.isEmpty()) number = text
                                "writer", "penciller", "inker" -> addCsvTags(text, TagType.ARTIST)
                                "publisher", "imprint" -> addCsvTags(text, TagType.GROUP)
                                "seriesgroup" -> addCsvTags(text, TagType.PARODY)
                                "characters" -> addCsvTags(text, TagType.CHARACTER)
                                "genre", "tags" -> addCsvTags(text, TagType.TAG)
                                "languageiso" -> if (langIso.isEmpty()) langIso = text.lowercase(Locale.ROOT)
                                "pagecount" -> pageCount = text.toIntOrNull()?.coerceAtLeast(0) ?: pageCount
                                "web" -> if (webUrl.isEmpty()) webUrl = text
                                "notes" -> if (notes.isEmpty()) notes = text
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> currentTag = ""
                }
                event = parser.next()
            }

            val resolvedLang = when {
                langIso.startsWith("en") -> Language.ENGLISH
                langIso.startsWith("ja") || langIso.startsWith("jp") -> Language.JAPANESE
                langIso.startsWith("zh") || langIso.startsWith("cn") -> Language.CHINESE
                else -> Language.UNKNOWN
            }
            if (resolvedLang != Language.UNKNOWN && resolvedLang != Language.ALL) {
                flatTags.add(
                    Tag(
                        id = nextSyntheticTagId--,
                        name = resolvedLang.name.lowercase(Locale.ROOT),
                        count = 0,
                        type = TagType.LANGUAGE
                    )
                )
            }

            val resolvedTitle = when {
                title.isNotEmpty() -> title
                series.isNotEmpty() && number.isNotEmpty() -> "$series #$number"
                series.isNotEmpty() -> series
                else -> ""
            }
            val parsedId = NHENTAI_ID_REGEX.find(webUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: NHENTAI_ID_REGEX.find(notes)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: -1

            ComicInfoMetadata(
                galleryId = parsedId,
                title = resolvedTitle,
                tags = TagList.fromFlatList(flatTags),
                language = resolvedLang,
                pageCount = pageCount
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun encode(detail: GalleryDetail, titleType: TitleType = TitleType.PRETTY): ByteArray {
        val displayTitle = detail.displayTitle(titleType)
        val artists = detail.tags.forType(TagType.ARTIST).joinToString(", ") { it.name }
        val groups = detail.tags.forType(TagType.GROUP).joinToString(", ") { it.name }
        val parodies = detail.tags.forType(TagType.PARODY).joinToString(", ") { it.name }
        val characters = detail.tags.forType(TagType.CHARACTER).joinToString(", ") { it.name }
        val contentTags = detail.tags.forType(TagType.TAG).joinToString(", ") { it.name }
        val categories = detail.tags.forType(TagType.CATEGORY).joinToString(", ") { it.name }
        val langIso = when (detail.language) {
            Language.ENGLISH -> "en"
            Language.JAPANESE -> "ja"
            Language.CHINESE -> "zh"
            else -> ""
        }
        val sb = StringBuilder(512)
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<ComicInfo xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n")
        appendXmlTag(sb, "Title", displayTitle)
        if (parodies.isNotEmpty()) {
            appendXmlTag(sb, "Series", parodies)
            appendXmlTag(sb, "SeriesGroup", parodies)
        }
        if (artists.isNotEmpty()) appendXmlTag(sb, "Writer", artists)
        if (groups.isNotEmpty()) appendXmlTag(sb, "Publisher", groups)
        if (categories.isNotEmpty()) appendXmlTag(sb, "Genre", categories)
        if (characters.isNotEmpty()) appendXmlTag(sb, "Characters", characters)
        if (contentTags.isNotEmpty()) appendXmlTag(sb, "Tags", contentTags)
        if (langIso.isNotEmpty()) appendXmlTag(sb, "LanguageISO", langIso)
        if (detail.pageCount > 0) appendXmlTag(sb, "PageCount", detail.pageCount.toString())
        if (detail.id > 0) appendXmlTag(sb, "Web", "https://nhentai.net/g/${detail.id}/")
        sb.append("</ComicInfo>\n")
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun appendXmlTag(sb: StringBuilder, tag: String, value: String) {
        if (value.isBlank()) return
        sb.append("  <").append(tag).append('>')
        for (c in value) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(c)
            }
        }
        sb.append("</").append(tag).append(">\n")
    }
}

object ArchiveDocumentEngine {
    private const val MAX_OPEN_PDF_SESSIONS = 3
    private const val MAX_OPEN_ZIP_SESSIONS = 3
    private const val MAX_ARCHIVE_PAGES = 32_768
    private const val MAX_PDF_EAGER_DIM_PROBE_PAGES = 120
    private const val MAX_ZOOM_RENDER_WIDTH_PX = 1600
    private const val MAX_ZOOM_RENDER_HEIGHT_PX = 2200
    private const val MAX_TEMP_ARCHIVE_PAGES = 24
    private const val MAX_IN_MEMORY_ENTRY_BYTES = 32L * 1024L * 1024L
    private const val MAX_MATERIALIZED_ENTRY_BYTES = 128L * 1024L * 1024L
    private const val MAX_METADATA_ENTRY_BYTES = 4L * 1024L * 1024L
    private val TRAILING_BRACKET_ID_REGEX = Regex("""\[#?(\d{1,8})\]\s*$""")
    private val BRACKET_ID_REGEX = Regex("""(?:\[|\()(\d{5,7})(?:\]|\))""")

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tempSeq = AtomicLong(0L)

    private class PdfSession(
        val filePath: String,
        val fileMtime: Long,
        val fileLength: Long,
        val pfd: ParcelFileDescriptor,
        val renderer: PdfRenderer
    ) {
        val renderMutex = Mutex()

        @Volatile
        var closed: Boolean = false

        fun closeQuietly() {
            if (closed) return
            closed = true
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    private class ZipSession(
        val filePath: String,
        val fileMtime: Long,
        val fileLength: Long,
        val zipFile: ZipFile
    ) {
        val ioLock = ReentrantReadWriteLock()

        @Volatile
        var closed: Boolean = false

        fun closeQuietly() {
            ioLock.write {
                if (closed) return@write
                closed = true
                runCatching { zipFile.close() }
            }
        }
    }

    private val pdfPoolLock = Any()
    private val pdfPool = LinkedHashMap<String, PdfSession>(4, 0.75f, true)
    private val zipPoolLock = Any()
    private val zipPool = LinkedHashMap<String, ZipSession>(4, 0.75f, true)
    private val tempFileLock = Any()

    private fun schedulePdfSessionClose(session: PdfSession) {
        cleanupScope.launch {
            session.renderMutex.withLock {
                session.closeQuietly()
            }
        }
    }

    private fun scheduleZipSessionClose(session: ZipSession) {
        cleanupScope.launch {
            session.closeQuietly()
        }
    }

    private fun acquireZipSession(archiveFile: File): ZipSession? {
        if (!archiveFile.isFile) return null
        val length = archiveFile.length()
        if (length <= 16L) return null
        val path = archiveFile.absolutePath
        val mtime = archiveFile.lastModified()
        var toClose: ZipSession? = null
        synchronized(zipPoolLock) {
            val existing = zipPool[path]
            if (existing != null && !existing.closed && existing.fileMtime == mtime && existing.fileLength == length) {
                return existing
            }
            if (existing != null) {
                zipPool.remove(path)
                toClose = existing
            }
        }
        toClose?.let(::scheduleZipSessionClose)

        val created = try {
            ZipSession(path, mtime, length, ZipFile(archiveFile))
        } catch (_: Throwable) {
            return null
        }

        var evicted: ZipSession? = null
        var replaced: ZipSession? = null
        synchronized(zipPoolLock) {
            val race = zipPool[path]
            if (race != null && !race.closed && race.fileMtime == mtime && race.fileLength == length) {
                scheduleZipSessionClose(created)
                return race
            }
            if (!zipPool.containsKey(path) && zipPool.size >= MAX_OPEN_ZIP_SESSIONS) {
                val eldestKey = zipPool.keys.firstOrNull()
                if (eldestKey != null) {
                    evicted = zipPool.remove(eldestKey)
                }
            }
            val prev = zipPool.put(path, created)
            if (prev != null && prev !== created) {
                replaced = prev
            }
        }
        evicted?.let(::scheduleZipSessionClose)
        replaced?.let(::scheduleZipSessionClose)
        return created
    }

    private inline fun <T> withPooledZip(archiveFile: File, block: (ZipFile) -> T): T? {
        repeat(2) {
            val session = acquireZipSession(archiveFile) ?: return null
            var closedObserved = false
            val res = session.ioLock.read {
                if (session.closed) {
                    closedObserved = true
                    null
                } else {
                    block(session.zipFile)
                }
            }
            if (!closedObserved) return res
        }
        return null
    }

    fun detectContainerFormat(path: String): LocalContainerFormat {
        val lower = path.trimEnd('/', '\\').lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".cbz") -> LocalContainerFormat.CBZ
            lower.endsWith(".zip") -> LocalContainerFormat.ZIP
            lower.endsWith(".pdf") -> LocalContainerFormat.PDF
            else -> LocalContainerFormat.FOLDER
        }
    }

    fun isSupportedArchiveFileName(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot >= name.length - 1) return false
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return ext == "cbz" || ext == "zip" || ext == "pdf"
    }

    fun isSupportedImageEntryName(entryName: String): Boolean {
        val clean = entryName.replace('\\', '/')
        if (clean.endsWith("/") || clean.startsWith("__MACOSX/") || clean.contains("/__MACOSX/")) {
            return false
        }
        val baseName = clean.substringAfterLast('/')
        if (baseName.isEmpty() || baseName.startsWith(".")) return false
        val dot = baseName.lastIndexOf('.')
        if (dot <= 0 || dot >= baseName.length - 1) return false
        return when (baseName.substring(dot + 1).lowercase(Locale.ROOT)) {
            "jpg", "jpeg", "png", "webp", "gif" -> true
            else -> false
        }
    }

    fun closePdfSession(filePath: String) {
        val removedPdf = synchronized(pdfPoolLock) { pdfPool.remove(filePath) }
        removedPdf?.let(::schedulePdfSessionClose)
        val removedZip = synchronized(zipPoolLock) { zipPool.remove(filePath) }
        removedZip?.let(::scheduleZipSessionClose)
    }

    fun closeSessionsSync(filePath: String) {
        val removedPdf = synchronized(pdfPoolLock) { pdfPool.remove(filePath) }
        val removedZip = synchronized(zipPoolLock) { zipPool.remove(filePath) }
        removedZip?.closeQuietly()
        if (removedPdf != null) {
            runCatching {
                runBlocking {
                    removedPdf.renderMutex.withLock {
                        removedPdf.closeQuietly()
                    }
                }
            }
        }
    }

    fun clearTempPages(cacheDir: File) {
        val tempDir = File(cacheDir, "meta_archive_pages")
        synchronized(tempFileLock) {
            if (!tempDir.isDirectory) return
            tempDir.listFiles()?.forEach { child ->
                if (child.isFile && !child.name.endsWith(".tmp")) {
                    runCatching { child.delete() }
                }
            }
        }
    }

    fun pruneOrphanArchiveCovers(coverRootDir: File, liveCoverPaths: Set<String>): Int {
        val coverDir = File(coverRootDir, "meta_archive_covers")
        if (!coverDir.isDirectory) return 0
        val files = coverDir.listFiles() ?: return 0
        val now = System.currentTimeMillis()
        var deleted = 0
        for (f in files) {
            if (!f.isFile) continue
            val name = f.name
            if (name.endsWith(".tmp")) {
                if ((now - f.lastModified()) >= 60_000L && runCatching { f.delete() }.getOrDefault(false)) {
                    deleted++
                }
                continue
            }
            if (f.absolutePath !in liveCoverPaths && runCatching { f.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        return deleted
    }

    fun closeAllPdfSessions() {
        val allPdf = synchronized(pdfPoolLock) {
            val copy = pdfPool.values.toList()
            pdfPool.clear()
            copy
        }
        for (s in allPdf) {
            schedulePdfSessionClose(s)
        }
        val allZip = synchronized(zipPoolLock) {
            val copy = zipPool.values.toList()
            zipPool.clear()
            copy
        }
        for (s in allZip) {
            scheduleZipSessionClose(s)
        }
    }

    private fun acquirePdfSession(pdfFile: File): PdfSession? {
        if (!pdfFile.isFile) return null
        val length = pdfFile.length()
        if (length <= 16L) return null
        val path = pdfFile.absolutePath
        val mtime = pdfFile.lastModified()
        var toClose: PdfSession? = null
        synchronized(pdfPoolLock) {
            val existing = pdfPool[path]
            if (existing != null && !existing.closed && existing.fileMtime == mtime && existing.fileLength == length) {
                return existing
            }
            if (existing != null) {
                pdfPool.remove(path)
                toClose = existing
            }
        }
        toClose?.let(::schedulePdfSessionClose)

        val created = try {
            val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try {
                PdfRenderer(pfd)
            } catch (t: Throwable) {
                runCatching { pfd.close() }
                throw t
            }
            PdfSession(path, mtime, length, pfd, renderer)
        } catch (_: Throwable) {
            return null
        }

        var evicted: PdfSession? = null
        var replaced: PdfSession? = null
        synchronized(pdfPoolLock) {
            val race = pdfPool[path]
            if (race != null && !race.closed && race.fileMtime == mtime && race.fileLength == length) {
                schedulePdfSessionClose(created)
                return race
            }
            if (!pdfPool.containsKey(path) && pdfPool.size >= MAX_OPEN_PDF_SESSIONS) {
                val eldestKey = pdfPool.keys.firstOrNull()
                if (eldestKey != null) {
                    evicted = pdfPool.remove(eldestKey)
                }
            }
            val prev = pdfPool.put(path, created)
            if (prev != null && prev !== created) {
                replaced = prev
            }
        }
        evicted?.let(::schedulePdfSessionClose)
        replaced?.let(::schedulePdfSessionClose)
        return created
    }

    suspend fun probePdfPageSize(pdfFile: File, pageZeroBased: Int): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        repeat(2) {
            if (!coroutineContext.isActive) return@withContext null
            val session = acquirePdfSession(pdfFile) ?: return@withContext null
            var closedObserved = false
            val res = session.renderMutex.withLock {
                if (!coroutineContext.isActive) return@withLock null
                if (session.closed) {
                    closedObserved = true
                    return@withLock null
                }
                if (pageZeroBased !in 0 until session.renderer.pageCount) {
                    return@withLock null
                }
                try {
                    session.renderer.openPage(pageZeroBased).use { page ->
                        val w = page.width
                        val h = page.height
                        if (w > 0 && h > 0) w to h else null
                    }
                } catch (_: Throwable) {
                    null
                }
            }
            if (!closedObserved) return@withContext res
        }
        null
    }

    suspend fun renderPdfPageBitmap(
        pdfFile: File,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        repeat(2) {
            if (!coroutineContext.isActive) return@withContext null
            val session = acquirePdfSession(pdfFile) ?: return@withContext null
            var closedObserved = false
            val res = session.renderMutex.withLock {
                if (!coroutineContext.isActive) return@withLock null
                if (session.closed) {
                    closedObserved = true
                    return@withLock null
                }
                if (pageZeroBased !in 0 until session.renderer.pageCount) {
                    return@withLock null
                }
                var bmp: Bitmap? = null
                try {
                    session.renderer.openPage(pageZeroBased).use { page ->
                        val pw = page.width.coerceAtLeast(1)
                        val ph = page.height.coerceAtLeast(1)
                        val boundW = maxWidthPx.coerceIn(128, 3072)
                        val boundH = maxHeightPx.coerceIn(128, 3840)
                        val scale = min(boundW.toFloat() / pw.toFloat(), boundH.toFloat() / ph.toFloat())
                            .coerceIn(0.005f, 4.0f)
                        val targetW = (pw * scale).roundToInt().coerceIn(1, boundW)
                        val targetH = (ph * scale).roundToInt().coerceIn(1, boundH)
                        val created = try {
                            createBitmap(targetW, targetH)
                        } catch (_: OutOfMemoryError) {
                            val halfW = (targetW / 2).coerceAtLeast(1)
                            val halfH = (targetH / 2).coerceAtLeast(1)
                            createBitmap(halfW, halfH)
                        }
                        created.eraseColor(Color.WHITE)
                        bmp = created
                        page.render(created, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        if (!coroutineContext.isActive) {
                            if (!created.isRecycled) created.recycle()
                            bmp = null
                            return@withLock null
                        }
                        created
                    }
                } catch (_: Throwable) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    null
                }
            }
            if (!closedObserved) return@withContext res
        }
        null
    }

    suspend fun renderPdfZoomViewport(
        pdfFile: File,
        pageZeroBased: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        fillWidthLayout: Boolean,
        cropU0: Float = 0f,
        cropV0: Float = 0f,
        cropU1: Float = 1f,
        cropV1: Float = 1f
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (!scale.isFinite() || !offsetX.isFinite() || !offsetY.isFinite() ||
            !cropU0.isFinite() || !cropV0.isFinite() || !cropU1.isFinite() || !cropV1.isFinite()
        ) {
            return@withContext null
        }
        if (viewportWidth < 32 || viewportHeight < 32 || scale <= 1.50f) return@withContext null
        val u0 = cropU0.coerceIn(0f, 0.90f)
        val v0 = cropV0.coerceIn(0f, 0.90f)
        val u1 = cropU1.coerceIn(u0 + 0.10f, 1f)
        val v1 = cropV1.coerceIn(v0 + 0.10f, 1f)
        val spanU = (u1 - u0).coerceIn(0.10f, 1f)
        val spanV = (v1 - v0).coerceIn(0.10f, 1f)

        repeat(2) {
            if (!coroutineContext.isActive) return@withContext null
            val session = acquirePdfSession(pdfFile) ?: return@withContext null
            var closedObserved = false
            val res = session.renderMutex.withLock {
                if (!coroutineContext.isActive) return@withLock null
                if (session.closed) {
                    closedObserved = true
                    return@withLock null
                }
                if (pageZeroBased !in 0 until session.renderer.pageCount) {
                    return@withLock null
                }
                var bmp: Bitmap? = null
                try {
                    session.renderer.openPage(pageZeroBased).use { page ->
                        val pw = page.width.coerceAtLeast(1).toFloat()
                        val ph = page.height.coerceAtLeast(1).toFloat()
                        val downFactorX = MAX_ZOOM_RENDER_WIDTH_PX.toFloat() / viewportWidth.toFloat()
                        val downFactorY = MAX_ZOOM_RENDER_HEIGHT_PX.toFloat() / viewportHeight.toFloat()
                        var effectiveDownFactor = min(1f, min(downFactorX, downFactorY))
                        var vw = (viewportWidth.toFloat() * effectiveDownFactor).roundToInt().coerceIn(1, MAX_ZOOM_RENDER_WIDTH_PX)
                        var vh = (viewportHeight.toFloat() * effectiveDownFactor).roundToInt().coerceIn(1, MAX_ZOOM_RENDER_HEIGHT_PX)

                        val pageRatio = pw / ph
                        val effectiveRatio = (pageRatio * (spanU / spanV)).coerceIn(0.05f, 8.0f)
                        val frameW: Float
                        val frameH: Float
                        val frameLeft: Float
                        val frameTop: Float
                        if (fillWidthLayout) {
                            frameW = viewportWidth.toFloat()
                            frameH = viewportHeight.toFloat()
                            frameLeft = 0f
                            frameTop = 0f
                        } else {
                            val viewRatio = viewportWidth.toFloat() / viewportHeight.toFloat()
                            if (effectiveRatio >= viewRatio) {
                                frameW = viewportWidth.toFloat()
                                frameH = frameW / effectiveRatio
                                frameLeft = 0f
                                frameTop = (viewportHeight - frameH) * 0.5f
                            } else {
                                frameH = viewportHeight.toFloat()
                                frameW = frameH * effectiveRatio
                                frameLeft = (viewportWidth - frameW) * 0.5f
                                frameTop = 0f
                            }
                        }

                        val fullW = frameW / spanU
                        val fullH = frameH / spanV
                        val fullLeft = frameLeft - u0 * fullW
                        val fullTop = frameTop - v0 * fullH

                        val created = try {
                            createBitmap(vw, vh)
                        } catch (_: OutOfMemoryError) {
                            effectiveDownFactor *= 0.5f
                            vw = (viewportWidth.toFloat() * effectiveDownFactor).roundToInt().coerceIn(1, MAX_ZOOM_RENDER_WIDTH_PX)
                            vh = (viewportHeight.toFloat() * effectiveDownFactor).roundToInt().coerceIn(1, MAX_ZOOM_RENDER_HEIGHT_PX)
                            createBitmap(vw, vh)
                        }
                        bmp = created

                        val clipL = ((frameLeft * scale + offsetX) * effectiveDownFactor).roundToInt().coerceIn(0, vw)
                        val clipT = ((frameTop * scale + offsetY) * effectiveDownFactor).roundToInt().coerceIn(0, vh)
                        val clipR = (((frameLeft + frameW) * scale + offsetX) * effectiveDownFactor).roundToInt().coerceIn(clipL, vw)
                        val clipB = (((frameTop + frameH) * scale + offsetY) * effectiveDownFactor).roundToInt().coerceIn(clipT, vh)
                        if (clipR <= clipL || clipB <= clipT) {
                            if (!created.isRecycled) created.recycle()
                            bmp = null
                            return@withLock null
                        }

                        created.eraseColor(Color.TRANSPARENT)
                        val destClip = Rect(clipL, clipT, clipR, clipB)
                        val whitePaint = Paint().apply {
                            color = Color.WHITE
                            style = Paint.Style.FILL
                        }
                        Canvas(created).drawRect(destClip, whitePaint)

                        val matrix = Matrix().apply {
                            val sx = (fullW / pw) * scale * effectiveDownFactor
                            val sy = (fullH / ph) * scale * effectiveDownFactor
                            postScale(sx, sy)
                            postTranslate(
                                (fullLeft * scale + offsetX) * effectiveDownFactor,
                                (fullTop * scale + offsetY) * effectiveDownFactor
                            )
                        }
                        page.render(created, destClip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        if (!coroutineContext.isActive) {
                            if (!created.isRecycled) created.recycle()
                            bmp = null
                            return@withLock null
                        }
                        created
                    }
                } catch (_: Throwable) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    null
                }
            }
            if (!closedObserved) return@withContext res
        }
        null
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 64L * 1024L).toInt().coerceAtLeast(1024))
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            if (r == 0) continue
            total += r
            if (total > maxBytes) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    suspend fun openArchivePageStream(uriString: String): Pair<InputStream, String>? {
        val parsed = ArchivePageUri.parse(uriString) ?: return null
        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val archive = File(parsed.filePath)
                if (!archive.isFile) return null
                val ext = SavedImageConfig.normalizeExtension(parsed.entryName)
                val bytes = try {
                    withPooledZip(archive) { zf ->
                        val entry = zf.getEntry(parsed.entryName) ?: return@withPooledZip null
                        if (entry.size > MAX_IN_MEMORY_ENTRY_BYTES) return@withPooledZip null
                        zf.getInputStream(entry)?.use { readStreamBounded(it, MAX_IN_MEMORY_ENTRY_BYTES) }
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    null
                } ?: return null
                if (bytes.isEmpty()) null else ByteArrayInputStream(bytes) to ext
            }
            is ParsedArchiveUri.PdfPageRef -> {
                val pdf = File(parsed.filePath)
                val bmp = renderPdfPageBitmap(pdf, parsed.pageZeroBased, 2048, 2880) ?: return null
                val pngBytes = try {
                    val out = ByteArrayOutputStream(256 * 1024)
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
                if (pngBytes.isEmpty()) null else ByteArrayInputStream(pngBytes) to "png"
            }
        }
    }

    suspend fun materializeTempPageFile(cacheDir: File, uriString: String): File? {
        val parsed = ArchivePageUri.parse(uriString) ?: return null
        val archive = File(parsed.filePath)
        if (!archive.isFile) return null
        val tempDir = File(cacheDir, "meta_archive_pages").apply { mkdirs() }
        val hash = WyHash.diskFileName128("$uriString|${archive.lastModified()}|${archive.length()}")
        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val ext = SavedImageConfig.normalizeExtension(parsed.entryName)
                val outFile = File(tempDir, "$hash.$ext")
                if (outFile.isFile && outFile.length() > 0L) {
                    outFile.setLastModified(System.currentTimeMillis())
                    return outFile
                }
                val tmp = File(tempDir, "$hash.$ext.${tempSeq.incrementAndGet()}.tmp")
                val ok = try {
                    withPooledZip(archive) { zf ->
                        val entry = zf.getEntry(parsed.entryName) ?: return@withPooledZip false
                        zf.getInputStream(entry)?.use { input ->
                            BufferedOutputStream(FileOutputStream(tmp), 64 * 1024).use { out ->
                                val buf = ByteArray(64 * 1024)
                                var total = 0L
                                while (true) {
                                    val r = input.read(buf)
                                    if (r <= 0) break
                                    total += r
                                    if (total > MAX_MATERIALIZED_ENTRY_BYTES) {
                                        return@withPooledZip false
                                    }
                                    out.write(buf, 0, r)
                                }
                                out.flush()
                                total > 0L
                            }
                        } ?: false
                    } ?: false
                } catch (t: Throwable) {
                    if (t is CancellationException) {
                        runCatching { tmp.delete() }
                        throw t
                    }
                    false
                }
                if (!ok) {
                    runCatching { tmp.delete() }
                    return null
                }
                var published = false
                synchronized(tempFileLock) {
                    published = if (tmp.renameTo(outFile)) {
                        true
                    } else {
                        try {
                            tmp.copyTo(outFile, overwrite = true)
                            true
                        } catch (t: Throwable) {
                            runCatching { outFile.delete() }
                            if (t is CancellationException) throw t
                            false
                        } finally {
                            runCatching { tmp.delete() }
                        }
                    }
                    pruneDirectoryLru(tempDir, MAX_TEMP_ARCHIVE_PAGES)
                }
                if (published && outFile.isFile && outFile.length() > 0L) outFile else null
            }
            is ParsedArchiveUri.PdfPageRef -> {
                val outFile = File(tempDir, "$hash.png")
                if (outFile.isFile && outFile.length() > 0L) {
                    outFile.setLastModified(System.currentTimeMillis())
                    return outFile
                }
                val bmp = renderPdfPageBitmap(archive, parsed.pageZeroBased, 512, 768) ?: return null
                val tmp = File(tempDir, "$hash.png.${tempSeq.incrementAndGet()}.tmp")
                val ok = try {
                    BufferedOutputStream(FileOutputStream(tmp), 32 * 1024).use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) {
                        runCatching { tmp.delete() }
                        throw t
                    }
                    false
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
                if (!ok) {
                    runCatching { tmp.delete() }
                    return null
                }
                var published = false
                synchronized(tempFileLock) {
                    published = if (tmp.renameTo(outFile)) {
                        true
                    } else {
                        try {
                            tmp.copyTo(outFile, overwrite = true)
                            true
                        } catch (t: Throwable) {
                            runCatching { outFile.delete() }
                            if (t is CancellationException) throw t
                            false
                        } finally {
                            runCatching { tmp.delete() }
                        }
                    }
                    pruneDirectoryLru(tempDir, MAX_TEMP_ARCHIVE_PAGES)
                }
                if (published && outFile.isFile && outFile.length() > 0L) outFile else null
            }
        }
    }

    fun scanArchiveFileSync(
        archiveFile: File,
        coverRootDir: File,
        preferredTitle: TitleType,
        noXmlSentinels: MutableMap<String, Long>? = null
    ): Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>? {
        if (!archiveFile.isFile) return null
        val fileSize = archiveFile.length()
        if (fileSize < 32L) return null
        val absPath = archiveFile.absolutePath
        val format = detectContainerFormat(absPath)
        if (format == LocalContainerFormat.FOLDER) return null
        val mtimeMs = archiveFile.lastModified()
        val mtimeSec = if (mtimeMs > 0L) mtimeMs / 1000L else 0L

        return when (format) {
            LocalContainerFormat.CBZ, LocalContainerFormat.ZIP ->
                scanZipOrCbzSync(archiveFile, absPath, fileSize, mtimeSec, coverRootDir, preferredTitle, noXmlSentinels)
            LocalContainerFormat.PDF ->
                scanPdfSync(archiveFile, absPath, fileSize, mtimeSec, coverRootDir, preferredTitle)
            LocalContainerFormat.FOLDER -> null
        }
    }

    internal fun readPooledZipEntry(
        archiveFile: File,
        entryName: String,
        maxInMemoryBytes: Long = MAX_IN_MEMORY_ENTRY_BYTES
    ): Pair<ByteArray?, Boolean> {
        var found = false
        var overLimit = false
        val bytes = withPooledZip(archiveFile) { zf ->
            val entry = zf.getEntry(entryName) ?: return@withPooledZip null
            found = true
            if (entry.size > maxInMemoryBytes) {
                overLimit = true
                return@withPooledZip null
            }
            zf.getInputStream(entry)?.use { input ->
                val read = readStreamBounded(input, maxInMemoryBytes)
                if (read == null) {
                    overLimit = true
                }
                read
            }
        }
        return if (!found) {
            null to false
        } else if (overLimit) {
            null to true
        } else {
            bytes to false
        }
    }

    private fun scanZipOrCbzSync(
        archiveFile: File,
        absPath: String,
        fileSize: Long,
        mtimeSec: Long,
        cacheDir: File,
        preferredTitle: TitleType,
        noXmlSentinels: MutableMap<String, Long>?
    ): Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>? {
        return try {
            ZipFile(archiveFile).use { zf ->
                val imageEntries = ArrayList<String>(64)
                var comicInfoEntryName: String? = null
                var nomediaEntryName: String? = null
                var markerId = extractBracketGalleryId(archiveFile.nameWithoutExtension)

                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name ?: continue
                    val base = name.replace('\\', '/').substringAfterLast('/')
                    if (base.equals("ComicInfo.xml", ignoreCase = true)) {
                        if (comicInfoEntryName == null || !name.contains('/')) {
                            comicInfoEntryName = name
                        }
                        continue
                    }
                    if (base == ".nomedia") {
                        if (nomediaEntryName == null || !name.contains('/')) {
                            nomediaEntryName = name
                        }
                        continue
                    }
                    if (markerId <= 0 && base.startsWith(".") && base.length in 2..9) {
                        val maybeId = base.substring(1).toIntOrNull()
                        if (maybeId != null && maybeId > 0) {
                            markerId = maybeId
                        }
                        continue
                    }
                    if (imageEntries.size < MAX_ARCHIVE_PAGES && entry.size != 0L && isSupportedImageEntryName(name)) {
                        imageEntries.add(name)
                    }
                }

                if (imageEntries.isEmpty()) return null
                imageEntries.sortWith(NaturalPathComparator)

                val baseStem = stripBracketGalleryId(archiveFile.nameWithoutExtension).ifBlank { archiveFile.nameWithoutExtension }
                var galleryId = markerId
                var mediaId = 0
                var uploadMillis = mtimeSec * 1000L
                var favCount = 0
                var titlePretty = baseStem
                var titleEnglish = baseStem
                var titleJapanese = ""
                var tags = TagList()
                var hasMetadata = false
                val pageCount = imageEntries.size
                val widths = IntArray(pageCount)
                val heights = IntArray(pageCount)

                if (nomediaEntryName != null) {
                    val rawJson = runCatching {
                        val nomEntry = zf.getEntry(nomediaEntryName) ?: return@runCatching ""
                        if (nomEntry.size > MAX_METADATA_ENTRY_BYTES) return@runCatching ""
                        zf.getInputStream(nomEntry)?.use { input ->
                            readStreamBounded(input, MAX_METADATA_ENTRY_BYTES)?.toString(StandardCharsets.UTF_8).orEmpty()
                        }.orEmpty()
                    }.getOrDefault("").trim()
                    if (rawJson.startsWith("{")) {
                        runCatching {
                            val json = JSONObject(rawJson)
                            var parsedAnyField = false
                            val jId = json.optInt("id", -1)
                            if (jId > 0) {
                                galleryId = jId
                                parsedAnyField = true
                            }
                            val parsedMediaId = json.optString("media_id").toIntOrNull() ?: json.optInt("media_id", 0)
                            if (parsedMediaId > 0) {
                                mediaId = parsedMediaId
                                parsedAnyField = true
                            }
                            val rawUp = json.optLong("upload_date", 0L)
                            if (rawUp > 0L) {
                                uploadMillis = if (rawUp < 10_000_000_000L) rawUp * 1000L else rawUp
                                parsedAnyField = true
                            }
                            val parsedFav = json.optInt("num_favorites", 0)
                            if (parsedFav > 0) {
                                favCount = parsedFav
                                parsedAnyField = true
                            }
                            json.optJSONObject("title")?.let { tObj ->
                                tObj.optString("pretty").trim().takeIf { it.isNotEmpty() }?.let {
                                    titlePretty = it
                                    parsedAnyField = true
                                }
                                tObj.optString("english").trim().takeIf { it.isNotEmpty() }?.let {
                                    titleEnglish = it
                                    parsedAnyField = true
                                }
                                tObj.optString("japanese").trim().takeIf { it.isNotEmpty() }?.let {
                                    titleJapanese = it
                                    parsedAnyField = true
                                }
                            }
                            val tagArr = json.optJSONArray("tags")
                            if (tagArr != null && tagArr.length() > 0) {
                                val parsed = ArrayList<Tag>(tagArr.length())
                                for (t in 0 until tagArr.length()) {
                                    val obj = tagArr.optJSONObject(t) ?: continue
                                    val tname = obj.optString("name").trim()
                                    if (tname.isEmpty()) continue
                                    parsed.add(
                                        Tag(
                                            id = obj.optInt("id", -1),
                                            name = tname,
                                            count = obj.optInt("count", 0),
                                            type = TagType.fromSingleName(obj.optString("type")),
                                            status = TagStatus.DEFAULT
                                        )
                                    )
                                }
                                if (parsed.isNotEmpty()) {
                                    tags = TagList.fromFlatList(parsed)
                                    parsedAnyField = true
                                }
                            }
                            val pagesArr = json.optJSONObject("images")?.optJSONArray("pages")
                            if (pagesArr != null) {
                                val lim = min(pageCount, pagesArr.length())
                                for (p in 0 until lim) {
                                    val pObj = pagesArr.optJSONObject(p) ?: continue
                                    val jw = pObj.optInt("w", 0)
                                    val jh = pObj.optInt("h", 0)
                                    if (jw in 1..65535 && jh in 1..65535) {
                                        widths[p] = jw
                                        heights[p] = jh
                                        parsedAnyField = true
                                    }
                                }
                            }
                            if (parsedAnyField) {
                                hasMetadata = true
                            }
                        }
                    }
                }
                if (!hasMetadata && comicInfoEntryName != null) {
                    val knownNoXml = noXmlSentinels?.get(absPath) == mtimeSec
                    if (!knownNoXml) {
                        val parsedCi = runCatching {
                            val ciEntry = zf.getEntry(comicInfoEntryName) ?: return@runCatching null
                            if (ciEntry.size > MAX_METADATA_ENTRY_BYTES) return@runCatching null
                            val ciBytes = zf.getInputStream(ciEntry)?.use { readStreamBounded(it, MAX_METADATA_ENTRY_BYTES) }
                                ?: return@runCatching null
                            ByteArrayInputStream(ciBytes).use { ComicInfoXmlCodec.parse(it) }
                        }.getOrNull()
                        if (parsedCi != null) {
                            if (galleryId <= 0 && parsedCi.galleryId > 0) galleryId = parsedCi.galleryId
                            if (parsedCi.title.isNotBlank()) {
                                titlePretty = parsedCi.title
                                titleEnglish = parsedCi.title
                            }
                            if (!parsedCi.tags.isEmpty()) tags = parsedCi.tags
                            hasMetadata = true
                        }
                    }
                } else if (!hasMetadata) {
                    noXmlSentinels?.put(absPath, mtimeSec)
                }

                val coverDir = File(cacheDir, "meta_archive_covers").apply { mkdirs() }
                val coverFile = resolveOrMigrateCoverFile(coverDir, "$absPath|$mtimeSec|$fileSize")
                if (!coverFile.isFile || coverFile.length() <= 0L) {
                    runCatching {
                        val firstEntry = zf.getEntry(imageEntries[0])
                        if (firstEntry != null && firstEntry.size <= MAX_IN_MEMORY_ENTRY_BYTES) {
                            val rawBytes = zf.getInputStream(firstEntry)?.use { readStreamBounded(it, MAX_IN_MEMORY_ENTRY_BYTES) }
                            if (rawBytes != null && rawBytes.isNotEmpty()) {
                                writeDownsampledCoverJpeg(rawBytes, coverFile)
                            }
                        }
                    }
                }

                val pageNums = IntArray(pageCount) { it + 1 }
                val snapshot = LocalLibrarySnapshotEntry(
                    dirPath = absPath,
                    dirMtimeSec = mtimeSec,
                    nomediaMtimeSec = mtimeSec,
                    galleryId = galleryId.coerceAtLeast(0),
                    mediaId = mediaId,
                    uploadDateMillis = uploadMillis,
                    favoriteCount = favCount,
                    expectedTotalPages = pageCount,
                    hasNomediaMetadata = hasMetadata,
                    titlePretty = titlePretty,
                    titleEnglish = titleEnglish,
                    titleJapanese = titleJapanese,
                    coverRelativeName = if (coverFile.isFile && coverFile.length() > 0L) coverFile.absolutePath else "",
                    pageNumbers = pageNums,
                    pageRelativeNames = imageEntries,
                    tags = tags,
                    totalSizeBytes = fileSize,
                    pageWidths = widths,
                    pageHeights = heights
                )
                snapshot.toLocalGalleryItem(preferredTitle) to snapshot
            }
        } catch (t: Throwable) {
            MetaLog.w("Skipping unreadable archive ${archiveFile.name}", t)
            null
        }
    }

    private fun scanPdfSync(
        pdfFile: File,
        absPath: String,
        fileSize: Long,
        mtimeSec: Long,
        cacheDir: File,
        preferredTitle: TitleType
    ): Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>? {
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            val rawPageCount = renderer.pageCount
            if (rawPageCount <= 0) return null
            val pageCount = minOf(rawPageCount, MAX_ARCHIVE_PAGES)

            val widths = IntArray(pageCount)
            val heights = IntArray(pageCount)
            var firstW = 0
            var firstH = 0

            val coverDir = File(cacheDir, "meta_archive_covers").apply { mkdirs() }
            val coverFile = resolveOrMigrateCoverFile(coverDir, "$absPath|$mtimeSec|$fileSize")
            val needCover = !coverFile.isFile || coverFile.length() <= 0L

            renderer.openPage(0).use { firstPage ->
                firstW = firstPage.width.coerceIn(1, 65535)
                firstH = firstPage.height.coerceIn(1, 65535)
                if (needCover) {
                    val scale = min(380f / firstW.toFloat(), 760f / firstH.toFloat()).coerceIn(0.01f, 2.0f)
                    val cw = (firstW * scale).roundToInt().coerceIn(1, 512)
                    val ch = (firstH * scale).roundToInt().coerceIn(1, 1024)
                    val bmp = createBitmap(cw, ch)
                    val tmpCover = File(coverDir, "${coverFile.name}.${tempSeq.incrementAndGet()}.tmp")
                    try {
                        bmp.eraseColor(Color.WHITE)
                        firstPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val compressed = BufferedOutputStream(FileOutputStream(tmpCover), 16 * 1024).use { out ->
                            bmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
                        }
                        if (compressed) {
                            if (!tmpCover.renameTo(coverFile)) {
                                try {
                                    tmpCover.copyTo(coverFile, overwrite = true)
                                } catch (t: Throwable) {
                                    runCatching { coverFile.delete() }
                                    if (t is CancellationException) throw t
                                } finally {
                                    runCatching { tmpCover.delete() }
                                }
                            }
                        } else {
                            runCatching { tmpCover.delete() }
                        }
                    } catch (_: Throwable) {
                        runCatching { tmpCover.delete() }
                    } finally {
                        if (!bmp.isRecycled) bmp.recycle()
                    }
                }
            }
            widths[0] = firstW
            heights[0] = firstH
            if (pageCount <= MAX_PDF_EAGER_DIM_PROBE_PAGES) {
                for (i in 1 until pageCount) {
                    var pw = firstW
                    var ph = firstH
                    runCatching {
                        renderer.openPage(i).use { p ->
                            pw = p.width.coerceIn(1, 65535)
                            ph = p.height.coerceIn(1, 65535)
                        }
                    }
                    widths[i] = pw
                    heights[i] = ph
                }
            } else {
                for (i in 1 until pageCount) {
                    widths[i] = firstW
                    heights[i] = firstH
                }
            }

            val detectedId = extractBracketGalleryId(pdfFile.nameWithoutExtension).coerceAtLeast(0)
            val baseStem = stripBracketGalleryId(pdfFile.nameWithoutExtension).ifBlank { pdfFile.nameWithoutExtension }
            val pageNums = IntArray(pageCount) { it + 1 }
            val pageRelNames = List(pageCount) { it.toString() }

            val snapshot = LocalLibrarySnapshotEntry(
                dirPath = absPath,
                dirMtimeSec = mtimeSec,
                nomediaMtimeSec = mtimeSec,
                galleryId = detectedId,
                mediaId = 0,
                uploadDateMillis = mtimeSec * 1000L,
                favoriteCount = 0,
                expectedTotalPages = pageCount,
                hasNomediaMetadata = false,
                titlePretty = baseStem,
                titleEnglish = baseStem,
                titleJapanese = "",
                coverRelativeName = if (coverFile.isFile && coverFile.length() > 0L) coverFile.absolutePath else "",
                pageNumbers = pageNums,
                pageRelativeNames = pageRelNames,
                tags = TagList(),
                totalSizeBytes = fileSize,
                pageWidths = widths,
                pageHeights = heights
            )
            snapshot.toLocalGalleryItem(preferredTitle) to snapshot
        } catch (t: Throwable) {
            MetaLog.w("Skipping unreadable PDF ${pdfFile.name}", t)
            null
        } finally {
            runCatching { renderer?.close() }
            runCatching { pfd?.close() }
        }
    }

    private fun writeDownsampledCoverJpeg(rawBytes: ByteArray, destFile: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return
        var sample = 1
        while ((bounds.outWidth / (sample * 2) >= 380 || bounds.outHeight / (sample * 2) >= 760) &&
            sample < (1 shl 20)
        ) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts) ?: return
        var scaled: Bitmap? = null
        try {
            val working = if (decoded.width > 512 || decoded.height > 1024) {
                val factor = min(512f / decoded.width.toFloat(), 1024f / decoded.height.toFloat())
                val targetW = (decoded.width * factor).roundToInt().coerceIn(1, 512)
                val targetH = (decoded.height * factor).roundToInt().coerceIn(1, 1024)
                val s = decoded.scale(targetW, targetH)
                if (s !== decoded) {
                    scaled = s
                }
                s
            } else {
                decoded
            }
            val outBmp = if (working.hasAlpha()) {
                val flattened = createBitmap(working.width, working.height)
                flattened.eraseColor(Color.WHITE)
                Canvas(flattened).drawBitmap(working, 0f, 0f, null)
                flattened
            } else {
                working
            }
            try {
                val tmp = File(destFile.parentFile, "${destFile.name}.${tempSeq.incrementAndGet()}.tmp")
                val compressed = try {
                    BufferedOutputStream(FileOutputStream(tmp), 16 * 1024).use { out ->
                        outBmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) {
                        runCatching { tmp.delete() }
                        throw t
                    }
                    false
                }
                if (compressed) {
                    if (!tmp.renameTo(destFile)) {
                        try {
                            tmp.copyTo(destFile, overwrite = true)
                        } catch (t: Throwable) {
                            runCatching { destFile.delete() }
                            if (t is CancellationException) throw t
                        } finally {
                            runCatching { tmp.delete() }
                        }
                    }
                } else {
                    runCatching { tmp.delete() }
                }
            } finally {
                if (outBmp !== working && !outBmp.isRecycled) outBmp.recycle()
            }
        } finally {
            scaled?.let { if (!it.isRecycled) it.recycle() }
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    fun enrichSnapshotWithDetail(
        snapshot: LocalLibrarySnapshotEntry,
        detail: GalleryDetail,
        preferredTitle: TitleType
    ): Pair<LocalGalleryItem, LocalLibrarySnapshotEntry> {
        val count = snapshot.pageRelativeNames.size
        val widths = snapshot.pageWidths.copyOf(count)
        val heights = snapshot.pageHeights.copyOf(count)
        val lim = min(count, detail.pages.size)
        for (i in 0 until lim) {
            if (widths[i] <= 0 || heights[i] <= 0) {
                val dp = detail.pages[i]
                if (dp.width in 1..65535 && dp.height in 1..65535) {
                    widths[i] = dp.width
                    heights[i] = dp.height
                }
            }
        }
        val enriched = snapshot.copy(
            galleryId = if (detail.id > 0) detail.id else snapshot.galleryId,
            mediaId = if (detail.mediaId > 0) detail.mediaId else snapshot.mediaId,
            uploadDateMillis = if (detail.uploadDateMillis > 0L) detail.uploadDateMillis else snapshot.uploadDateMillis,
            favoriteCount = maxOf(detail.favoriteCount, snapshot.favoriteCount),
            expectedTotalPages = maxOf(snapshot.expectedTotalPages, count),
            hasNomediaMetadata = true,
            titlePretty = detail.titlePretty.ifBlank { snapshot.titlePretty },
            titleEnglish = detail.titleEnglish.ifBlank { snapshot.titleEnglish },
            titleJapanese = detail.titleJapanese.ifBlank { snapshot.titleJapanese },
            tags = if (!detail.tags.isEmpty()) detail.tags else snapshot.tags,
            pageWidths = widths,
            pageHeights = heights
        )
        return enriched.toLocalGalleryItem(preferredTitle) to enriched
    }

    private fun extractBracketGalleryId(nameStem: String): Int {
        TRAILING_BRACKET_ID_REGEX.find(nameStem)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { id ->
            if (id > 0) return id
        }
        val allMatches = BRACKET_ID_REGEX.findAll(nameStem).toList()
        if (allMatches.isEmpty()) return -1
        return allMatches.last().groupValues.getOrNull(1)?.toIntOrNull() ?: -1
    }

    private fun stripBracketGalleryId(nameStem: String): String {
        val withoutTrailing = TRAILING_BRACKET_ID_REGEX.replace(nameStem, "").trim()
        return BRACKET_ID_REGEX.replace(withoutTrailing, "").trim()
    }

    private fun pruneDirectoryLru(dir: File, maxFiles: Int) {
        val raw = dir.listFiles() ?: return
        val files = raw.filter { it.isFile && !it.name.endsWith(".tmp") }.toMutableList()
        if (files.size <= maxFiles) return
        files.sortBy { it.lastModified() }
        val drop = files.size - maxFiles
        for (i in 0 until drop) {
            runCatching { files[i].delete() }
        }
    }

    private fun resolveOrMigrateCoverFile(coverDir: File, key: String): File {
        val wyFile = File(coverDir, WyHash.diskFileName128(key, suffix = ".jpg"))
        if (wyFile.isFile && wyFile.length() > 0L) {
            return wyFile
        }
        val legacyFile = File(coverDir, "${legacySha1Hex(key)}.jpg")
        if (legacyFile.isFile && legacyFile.length() > 0L) {
            if (runCatching { legacyFile.renameTo(wyFile) }.getOrDefault(false) && wyFile.isFile) {
                return wyFile
            }
            return legacyFile
        }
        return wyFile
    }

    private val legacySha1Digest = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-1") }

    private fun legacySha1Hex(input: String): String {
        val md = legacySha1Digest.get()!!
        md.reset()
        val digest = md.digest(input.toByteArray(StandardCharsets.UTF_8))
        val chars = CharArray(digest.size * 2)
        val hex = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}

class ArchiveCoilFetcherFactory(
    private val appContext: Context
) : Fetcher.Factory<coil3.Uri> {
    override fun create(
        data: coil3.Uri,
        options: Options,
        imageLoader: ImageLoader
    ): Fetcher? {
        if (data.scheme != ArchivePageUri.SCHEME) return null
        val parsed = ArchivePageUri.parse(data.toString()) ?: return null
        return ArchiveCoilFetcher(appContext, data.toString(), parsed, options)
    }
}

private class ArchiveCoilFetcher(
    private val appContext: Context,
    private val rawUri: String,
    private val parsed: ParsedArchiveUri,
    private val options: Options
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val archiveFile = File(parsed.filePath)
                if (!archiveFile.isFile) {
                    throw java.io.FileNotFoundException("Archive missing: ${parsed.filePath}")
                }
                val ext = SavedImageConfig.normalizeExtension(parsed.entryName)
                val mime = SavedImageConfig.mimeTypeForExtension(ext)
                val (bytes, overLimit) = ArchiveDocumentEngine.readPooledZipEntry(
                    archiveFile = archiveFile,
                    entryName = parsed.entryName,
                    maxInMemoryBytes = 32L * 1024L * 1024L
                )
                if (bytes != null) {
                    val buffer = Buffer().write(bytes)
                    SourceFetchResult(
                        source = ImageSource(source = buffer, fileSystem = FileSystem.SYSTEM),
                        mimeType = mime,
                        dataSource = DataSource.DISK
                    )
                } else if (overLimit) {
                    val tempFile = ArchiveDocumentEngine.materializeTempPageFile(appContext.cacheDir, rawUri)
                        ?: throw java.io.IOException("Failed materializing large archive entry")
                    SourceFetchResult(
                        source = ImageSource(file = tempFile.toOkioPath(), fileSystem = FileSystem.SYSTEM),
                        mimeType = mime,
                        dataSource = DataSource.DISK
                    )
                } else {
                    throw java.io.FileNotFoundException("Missing entry ${parsed.entryName}")
                }
            }
            is ParsedArchiveUri.PdfPageRef -> {
                val maxW = (options.size.width as? Dimension.Pixels)?.px ?: 2048
                val maxH = (options.size.height as? Dimension.Pixels)?.px ?: 3840
                val bmp = ArchiveDocumentEngine.renderPdfPageBitmap(
                    pdfFile = File(parsed.filePath),
                    pageZeroBased = parsed.pageZeroBased,
                    maxWidthPx = maxW,
                    maxHeightPx = maxH
                ) ?: throw java.io.IOException("Unable to render PDF page ${parsed.pageZeroBased + 1}")
                ImageFetchResult(
                    image = bmp.asImage(),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            }
        }
    }
}

class ArchiveResumeStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(appContext: Context) : this(File(appContext.filesDir, FILE_NAME))

    private val lock = Any()
    private val writeMutex = Mutex()
    private val saveGeneration = AtomicLong(0L)
    private val _pagesByPath = MutableStateFlow<Map<String, Int>>(loadSync())
    val pagesByPath: StateFlow<Map<String, Int>> = _pagesByPath.asStateFlow()

    fun getResumePage(archivePath: String?): Int {
        if (archivePath.isNullOrBlank()) return 0
        return _pagesByPath.value[archivePath] ?: 0
    }

    fun reloadFromDisk() {
        saveGeneration.incrementAndGet()
        runBlocking {
            writeMutex.withLock {
                val loaded = loadSync()
                synchronized(lock) {
                    _pagesByPath.value = loaded
                }
            }
        }
    }

    fun setResumePage(archivePath: String?, pageOneBased: Int) {
        if (archivePath.isNullOrBlank() || pageOneBased <= 0) return
        val gen = synchronized(lock) {
            if (_pagesByPath.value[archivePath] == pageOneBased) return
            val next = LinkedHashMap(_pagesByPath.value)
            next[archivePath] = pageOneBased
            while (next.size > MAX_ENTRIES) {
                val firstKey = next.keys.firstOrNull() ?: break
                next.remove(firstKey)
            }
            _pagesByPath.value = next
            saveGeneration.incrementAndGet()
        }
        scope.launch {
            writeMutex.withLock {
                if (gen < saveGeneration.get()) return@withLock
                val latest = synchronized(lock) { LinkedHashMap(_pagesByPath.value) }
                saveSync(latest)
            }
        }
    }

    private fun loadSync(): Map<String, Int> {
        if (!file.isFile || file.length() <= 2L) return emptyMap()
        return try {
            val arr = JSONObject(file.readText(StandardCharsets.UTF_8)).optJSONArray("items") ?: return emptyMap()
            val out = LinkedHashMap<String, Int>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val p = obj.optString("path")
                val pg = obj.optInt("page", 0)
                if (p.isNotEmpty() && pg > 0) out[p] = pg
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun saveSync(entries: Map<String, Int>) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            val arr = JSONArray()
            for ((path, page) in entries) {
                arr.put(JSONObject().put("path", path).put("page", page))
            }
            tmp.writeText(JSONObject().put("version", 1).put("items", arr).toString(), StandardCharsets.UTF_8)
            if (!tmp.renameTo(file)) {
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_archive_resume.json"
        private const val MAX_ENTRIES = 4096
    }
}
