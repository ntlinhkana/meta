package com.kana.meta.data.archive

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import coil3.ImageLoader
import coil3.Uri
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
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UriParser
import com.kana.meta.core.util.WyHash
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.storage.LocalLibrarySnapshotEntry
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformImageCodec
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPdfEngine
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.RenderedRgbaFrame
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.math.min
import kotlin.math.roundToInt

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
    private const val HEX: String = "0123456789ABCDEF"

    fun isArchiveUri(raw: String?): Boolean {
        return raw != null && raw.startsWith("$SCHEME://")
    }

    fun forZipEntry(archivePath: String, entryName: String): String {
        return "$SCHEME://$HOST_ZIP?file=${percentEncode(archivePath)}&entry=${percentEncode(entryName)}"
    }

    fun forPdfPage(pdfPath: String, pageZeroBased: Int): String {
        return "$SCHEME://$HOST_PDF?file=${percentEncode(pdfPath)}&page=${pageZeroBased.coerceAtLeast(0)}"
    }

    fun parse(raw: String?): ParsedArchiveUri? {
        if (!isArchiveUri(raw)) return null
        val qIdx = raw!!.indexOf('?')
        if (qIdx < 0) return null
        val afterScheme = raw.substring(SCHEME.length + 3, qIdx)
        val rawQuery = raw.substring(qIdx + 1)
        var fileParam: String? = null
        var entryParam: String? = null
        var pageParam: Int? = null

        var start = 0
        while (start <= rawQuery.length) {
            val amp = rawQuery.indexOf('&', start)
            val pair = if (amp >= 0) rawQuery.substring(start, amp) else rawQuery.substring(start)
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val key = pair.substring(0, eq)
                val value = UriParser.decodeUrlComponent(pair.substring(eq + 1), plusAsSpace = false)
                when (key) {
                    "file" -> if (fileParam == null) fileParam = value
                    "entry" -> if (entryParam == null) entryParam = value
                    "page" -> if (pageParam == null) pageParam = value.toIntOrNull()?.coerceAtLeast(0)
                }
            }
            if (amp < 0) break
            start = amp + 1
        }
        val file = fileParam?.takeIf { it.isNotBlank() } ?: return null
        return when (afterScheme) {
            HOST_ZIP -> {
                val entry = entryParam?.takeIf { it.isNotEmpty() } ?: return null
                ParsedArchiveUri.ZipEntryRef(filePath = file, entryName = entry)
            }
            HOST_PDF -> {
                val page = pageParam ?: return null
                ParsedArchiveUri.PdfPageRef(filePath = file, pageZeroBased = page)
            }
            else -> null
        }
    }

    internal fun percentEncode(raw: String): String {
        val bytes = raw.encodeToByteArray()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val u = b.toInt() and 0xFF
            val isUnreserved = (u in 'a'.code..'z'.code) ||
                (u in 'A'.code..'Z'.code) ||
                (u in '0'.code..'9'.code) ||
                u == '-'.code || u == '.'.code || u == '_'.code || u == '~'.code
            if (isUnreserved) {
                sb.append(u.toChar())
            } else {
                sb.append('%')
                sb.append(HEX[u ushr 4])
                sb.append(HEX[u and 0x0F])
            }
        }
        return sb.toString()
    }
}

object NaturalPathComparator : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        if (a === b) return 0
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
    private const val MAX_XML_CHARS = 512 * 1024

    fun parse(xmlBytes: ByteArray): ComicInfoMetadata? {
        if (xmlBytes.isEmpty()) return null
        val text = xmlBytes.decodeToString()
        return parse(text)
    }

    fun parse(xmlText: String): ComicInfoMetadata? {
        if (xmlText.isBlank() || xmlText.length > MAX_XML_CHARS) return null
        return try {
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
                                name = clean.lowercase(),
                                count = 0,
                                type = type,
                                status = TagStatus.DEFAULT
                            )
                        )
                    }
                }
            }

            var pos = 0
            val len = xmlText.length
            val tagStack = ArrayList<String>(8)
            while (pos < len) {
                val lt = xmlText.indexOf('<', pos)
                if (lt < 0) break
                if (lt > pos && tagStack.isNotEmpty()) {
                    val rawChunk = xmlText.substring(pos, lt)
                    val decoded = unescapeXmlEntities(rawChunk).trim()
                    if (decoded.isNotEmpty()) {
                        when (tagStack.last().lowercase()) {
                            "title" -> if (title.isEmpty()) title = decoded
                            "series" -> if (series.isEmpty()) series = decoded
                            "number" -> if (number.isEmpty()) number = decoded
                            "writer", "penciller", "inker" -> addCsvTags(decoded, TagType.ARTIST)
                            "publisher", "imprint" -> addCsvTags(decoded, TagType.GROUP)
                            "seriesgroup" -> addCsvTags(decoded, TagType.PARODY)
                            "characters" -> addCsvTags(decoded, TagType.CHARACTER)
                            "genre", "tags" -> addCsvTags(decoded, TagType.TAG)
                            "languageiso" -> if (langIso.isEmpty()) langIso = decoded.lowercase()
                            "pagecount" -> pageCount = decoded.toIntOrNull()?.coerceAtLeast(0) ?: pageCount
                            "web" -> if (webUrl.isEmpty()) webUrl = decoded
                            "notes" -> if (notes.isEmpty()) notes = decoded
                        }
                    }
                }
                if (xmlText.startsWith("<!--", lt)) {
                    val closeComment = xmlText.indexOf("-->", lt + 4)
                    if (closeComment < 0) break
                    pos = closeComment + 3
                    continue
                }
                if (xmlText.startsWith("<![CDATA[", lt)) {
                    val closeCdata = xmlText.indexOf("]]>", lt + 9)
                    if (closeCdata < 0) break
                    if (tagStack.isNotEmpty()) {
                        val cdata = xmlText.substring(lt + 9, closeCdata).trim()
                        if (cdata.isNotEmpty()) {
                            when (tagStack.last().lowercase()) {
                                "title" -> if (title.isEmpty()) title = cdata
                                "series" -> if (series.isEmpty()) series = cdata
                                "web" -> if (webUrl.isEmpty()) webUrl = cdata
                                "notes" -> if (notes.isEmpty()) notes = cdata
                            }
                        }
                    }
                    pos = closeCdata + 3
                    continue
                }
                if (xmlText.startsWith("<?", lt) || xmlText.startsWith("<!", lt)) {
                    val gt = xmlText.indexOf('>', lt + 2)
                    if (gt < 0) break
                    pos = gt + 1
                    continue
                }
                val gt = xmlText.indexOf('>', lt + 1)
                if (gt < 0) break
                val inner = xmlText.substring(lt + 1, gt).trim()
                if (inner.startsWith("/")) {
                    val closeName = inner.substring(1).trim().substringBefore(' ')
                    val idx = tagStack.indexOfLast { it.equals(closeName, ignoreCase = true) }
                    if (idx >= 0) {
                        while (tagStack.size > idx) {
                            tagStack.removeAt(tagStack.lastIndex)
                        }
                    }
                } else if (inner.isNotEmpty() && !inner.endsWith("/")) {
                    val tagName = inner.substringBefore(' ').substringBefore('\t').substringBefore('\n').trim()
                    if (tagName.isNotEmpty()) {
                        val localName = tagName.substringAfterLast(':')
                        tagStack.add(localName)
                    }
                }
                pos = gt + 1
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
                        name = resolvedLang.name.lowercase(),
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
        return sb.toString().encodeToByteArray()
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

    private fun unescapeXmlEntities(raw: String): String {
        if ('&' !in raw) return raw
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '&') {
                val semi = raw.indexOf(';', i + 1)
                if (semi > i + 1 && semi - i <= 12) {
                    val entity = raw.substring(i + 1, semi)
                    val decoded = when {
                        entity == "amp" -> "&"
                        entity == "lt" -> "<"
                        entity == "gt" -> ">"
                        entity == "quot" -> "\""
                        entity == "apos" -> "'"
                        entity.startsWith("#x") || entity.startsWith("#X") -> {
                            entity.substring(2).toIntOrNull(16)?.let { code ->
                                if (code in 1..0xD7FF || code in 0xE000..0xFFFF) code.toChar().toString() else null
                            }
                        }
                        entity.startsWith("#") -> {
                            entity.substring(1).toIntOrNull()?.let { code ->
                                if (code in 1..0xD7FF || code in 0xE000..0xFFFF) code.toChar().toString() else null
                            }
                        }
                        else -> null
                    }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }
}

object ArchiveDocumentEngine {
    const val COVER_DIR_NAME: String = "meta_archive_covers"
    const val TEMP_PAGES_DIR_NAME: String = "meta_archive_pages"
    const val MAX_PDF_EAGER_DIM_PROBE_PAGES: Int = 256
    const val MAX_TEMP_ARCHIVE_PAGES: Int = 24
    const val MAX_ARCHIVE_PAGES: Int = 32_768
    const val MAX_IN_MEMORY_ENTRY_BYTES: Long = 32L * 1024L * 1024L
    const val MAX_MATERIALIZED_ENTRY_BYTES: Long = 128L * 1024L * 1024L
    const val MAX_METADATA_ENTRY_BYTES: Long = 2L * 1024L * 1024L

    private val TRAILING_BRACKET_ID_REGEX = Regex("""\[#?(\d{1,8})\]\s*$""")
    private val BRACKET_ID_REGEX = Regex("""(?:\[|\()(\d{5,7})(?:\]|\))""")
    private val tempFileLock = PlatformLock()
    private val seqLock = PlatformLock()
    private var tempSeq: Long = 0L

    private fun nextTempSeq(): Long = seqLock.withLock {
        tempSeq += 1L
        tempSeq
    }

    fun detectContainerFormat(path: String): LocalContainerFormat {
        val lower = path.trimEnd('/', '\\').lowercase()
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
        val ext = name.substring(dot + 1).lowercase()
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
        return when (baseName.substring(dot + 1).lowercase()) {
            "jpg", "jpeg", "png", "webp", "gif" -> true
            else -> false
        }
    }

    fun closeSessionsSync(filePath: String) {
        val norm = PlatformFs.normalizeUnicodeNfc(filePath)
        PlatformPdfEngine.closeSession(norm)
        PooledZipArchiveReader.closeSession(norm)
    }

    fun closeAllSessions() {
        PlatformPdfEngine.closeAllSessions()
        PooledZipArchiveReader.closeAllSessions()
    }

    fun clearTempPages(cacheDir: Path, fs: FileSystem = PlatformFs.fileSystem) {
        val tempDir = cacheDir / TEMP_PAGES_DIR_NAME
        tempFileLock.withLock {
            if (runCatching { fs.metadataOrNull(tempDir)?.isDirectory != true }.getOrDefault(true)) return
            val children = runCatching { fs.list(tempDir) }.getOrDefault(emptyList())
            for (child in children) {
                if (!child.name.endsWith(".tmp")) {
                    runCatching { fs.delete(child, mustExist = false) }
                }
            }
        }
    }

    fun pruneOrphanArchiveCovers(
        coverRootDir: Path,
        liveCoverPaths: Set<String>,
        fs: FileSystem = PlatformFs.fileSystem
    ): Int {
        val coverDir = coverRootDir / COVER_DIR_NAME
        if (runCatching { fs.metadataOrNull(coverDir)?.isDirectory != true }.getOrDefault(true)) return 0
        val files = runCatching { fs.list(coverDir) }.getOrDefault(emptyList())
        val now = PlatformTime.currentTimeMillis()
        var deleted = 0
        for (f in files) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (!meta.isRegularFile) continue
            val name = f.name
            if (name.endsWith(".tmp")) {
                val mtime = PlatformFs.lastModifiedMillis(f)
                if ((now - mtime) >= 60_000L && runCatching { fs.delete(f, mustExist = false); true }.getOrDefault(false)) {
                    deleted++
                }
                continue
            }
            if (f.toString() !in liveCoverPaths && runCatching { fs.delete(f, mustExist = false); true }.getOrDefault(false)) {
                deleted++
            }
        }
        return deleted
    }

    fun readArchivePageBytes(
        rawUri: String,
        maxBytes: Long = MAX_IN_MEMORY_ENTRY_BYTES,
        fs: FileSystem = PlatformFs.fileSystem
    ): ByteArray? {
        val parsed = ArchivePageUri.parse(rawUri) ?: return null
        val archivePath = parsed.filePath.toPath()
        val meta = runCatching { fs.metadataOrNull(archivePath) }.getOrNull() ?: return null
        if (!meta.isRegularFile) return null
        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val (res, found) = PooledZipArchiveReader.readEntryBounded(
                    archivePath = archivePath,
                    entryName = parsed.entryName,
                    maxInMemoryBytes = maxBytes,
                    fs = fs
                )
                if (found && !res.exceededLimit) res.bytes?.takeIf { it.isNotEmpty() } else null
            }
            is ParsedArchiveUri.PdfPageRef -> {
                PlatformPdfEngine.renderPageEncodedJpeg(
                    pdfPath = archivePath,
                    pageZeroBased = parsed.pageZeroBased,
                    maxWidthPx = 2048,
                    maxHeightPx = 2880,
                    quality = 90
                )?.takeIf { it.isNotEmpty() }
            }
        }
    }

    suspend fun renderPdfZoomViewport(
        pdfPath: Path,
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
    ): ImageBitmap? = withContext(Dispatchers.IO) {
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

        val scan = PlatformPdfEngine.probeDocument(
            pdfPath = pdfPath,
            maxEagerDimPages = (pageZeroBased + 1).coerceIn(1, MAX_PDF_EAGER_DIM_PROBE_PAGES)
        ) ?: return@withContext null
        if (pageZeroBased !in 0 until scan.pageCount) return@withContext null
        val pw = scan.widths.getOrNull(pageZeroBased)?.takeIf { it > 0 }?.toFloat() ?: 100f
        val ph = scan.heights.getOrNull(pageZeroBased)?.takeIf { it > 0 }?.toFloat() ?: 141f

        val maxZoomW = 1600
        val maxZoomH = 2200
        val downFactor = min(1f, min(maxZoomW.toFloat() / viewportWidth.toFloat(), maxZoomH.toFloat() / viewportHeight.toFloat()))
        val vw = (viewportWidth.toFloat() * downFactor).roundToInt().coerceIn(1, maxZoomW)
        val vh = (viewportHeight.toFloat() * downFactor).roundToInt().coerceIn(1, maxZoomH)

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

        val clipL = ((frameLeft * scale + offsetX) * downFactor).roundToInt().coerceIn(0, vw)
        val clipT = ((frameTop * scale + offsetY) * downFactor).roundToInt().coerceIn(0, vh)
        val clipR = (((frameLeft + frameW) * scale + offsetX) * downFactor).roundToInt().coerceIn(clipL, vw)
        val clipB = (((frameTop + frameH) * scale + offsetY) * downFactor).roundToInt().coerceIn(clipT, vh)
        val clipW = clipR - clipL
        val clipH = clipB - clipT
        if (clipW < 16 || clipH < 16) return@withContext null

        val unscaledL = ((clipL.toFloat() / downFactor) - offsetX) / scale
        val unscaledT = ((clipT.toFloat() / downFactor) - offsetY) / scale
        val unscaledR = ((clipR.toFloat() / downFactor) - offsetX) / scale
        val unscaledB = ((clipB.toFloat() / downFactor) - offsetY) / scale

        val visU0 = (u0 + ((unscaledL - frameLeft) / frameW.coerceAtLeast(1f)) * spanU).coerceIn(u0, u1 - 0.005f)
        val visV0 = (v0 + ((unscaledT - frameTop) / frameH.coerceAtLeast(1f)) * spanV).coerceIn(v0, v1 - 0.005f)
        val visU1 = (u0 + ((unscaledR - frameLeft) / frameW.coerceAtLeast(1f)) * spanU).coerceIn(visU0 + 0.005f, u1)
        val visV1 = (v0 + ((unscaledB - frameTop) / frameH.coerceAtLeast(1f)) * spanV).coerceIn(visV0 + 0.005f, v1)

        if (!coroutineContext.isActive) return@withContext null
        val regionFrame = PlatformPdfEngine.renderPageRegionRgba(
            pdfPath = pdfPath,
            pageZeroBased = pageZeroBased,
            srcLeft = visU0,
            srcTop = visV0,
            srcRight = visU1,
            srcBottom = visV1,
            outWidthPx = clipW,
            outHeightPx = clipH
        ) ?: return@withContext null
        if (!coroutineContext.isActive) return@withContext null

        if (clipL == 0 && clipT == 0 && clipW == vw && clipH == vh &&
            regionFrame.width == vw && regionFrame.height == vh
        ) {
            return@withContext PlatformImageCodec.rgbaFrameToImageBitmap(regionFrame)
        }

        val fullBytes = ByteArray(vw * vh * 4)
        val srcStride = regionFrame.width * 4
        val dstStride = vw * 4
        val copyRows = min(clipH, regionFrame.height)
        val copyBytesPerRow = min(clipW, regionFrame.width) * 4
        for (row in 0 until copyRows) {
            val srcOff = row * srcStride
            val dstOff = (clipT + row) * dstStride + clipL * 4
            if (srcOff + copyBytesPerRow <= regionFrame.rgbaBytes.size &&
                dstOff + copyBytesPerRow <= fullBytes.size
            ) {
                regionFrame.rgbaBytes.copyInto(fullBytes, dstOff, srcOff, srcOff + copyBytesPerRow)
            }
        }
        PlatformImageCodec.rgbaFrameToImageBitmap(RenderedRgbaFrame(vw, vh, fullBytes))
    }

    fun materializeTempPageFile(
        cacheDir: Path,
        rawUri: String,
        fs: FileSystem = PlatformFs.fileSystem
    ): Path? {
        val parsed = ArchivePageUri.parse(rawUri) ?: return null
        val archivePath = parsed.filePath.toPath()
        val archMeta = runCatching { fs.metadataOrNull(archivePath) }.getOrNull() ?: return null
        if (!archMeta.isRegularFile) return null
        val archLen = archMeta.size ?: 0L
        val archMtime = PlatformFs.lastModifiedMillis(archivePath)
        val tempDir = cacheDir / TEMP_PAGES_DIR_NAME
        runCatching { fs.createDirectories(tempDir) }
        val hash = WyHash.diskFileName128("$rawUri|$archMtime|$archLen")

        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val ext = SavedImageConfig.normalizeExtension(parsed.entryName)
                val outFile = tempDir / "$hash.$ext"
                val existingMeta = runCatching { fs.metadataOrNull(outFile) }.getOrNull()
                if (existingMeta?.isRegularFile == true && (existingMeta.size ?: 0L) > 0L) {
                    return outFile
                }
                val tmp = tempDir / "$hash.$ext.${nextTempSeq()}.tmp"
                val extracted = PooledZipArchiveReader.extractEntryToFileBounded(
                    archivePath = archivePath,
                    entryName = parsed.entryName,
                    destPath = tmp,
                    maxOutBytes = MAX_MATERIALIZED_ENTRY_BYTES,
                    fs = fs
                )
                if (!extracted) {
                    runCatching { fs.delete(tmp, mustExist = false) }
                    return null
                }
                tempFileLock.withLock {
                    var published = false
                    try {
                        fs.atomicMove(tmp, outFile)
                        published = true
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        try {
                            fs.delete(outFile, mustExist = false)
                            fs.atomicMove(tmp, outFile)
                            published = true
                        } catch (ce2: CancellationException) {
                            throw ce2
                        } catch (_: Throwable) {
                            runCatching { fs.delete(outFile, mustExist = false) }
                        }
                    } finally {
                        if (!published) {
                            runCatching { fs.delete(tmp, mustExist = false) }
                        }
                    }
                    pruneDirectoryLru(tempDir, MAX_TEMP_ARCHIVE_PAGES, fs)
                }
                val finalMeta = runCatching { fs.metadataOrNull(outFile) }.getOrNull()
                if (finalMeta?.isRegularFile == true && (finalMeta.size ?: 0L) > 0L) outFile else null
            }
            is ParsedArchiveUri.PdfPageRef -> {
                val outFile = tempDir / "$hash.jpg"
                val existingMeta = runCatching { fs.metadataOrNull(outFile) }.getOrNull()
                if (existingMeta?.isRegularFile == true && (existingMeta.size ?: 0L) > 0L) {
                    return outFile
                }
                val tmp = tempDir / "$hash.jpg.${nextTempSeq()}.tmp"
                val rendered = try {
                    PlatformPdfEngine.renderPageToJpegFile(
                        pdfPath = archivePath,
                        pageZeroBased = parsed.pageZeroBased,
                        maxWidthPx = 720,
                        maxHeightPx = 1080,
                        outputPath = tmp,
                        quality = 88
                    )
                } catch (ce: CancellationException) {
                    runCatching { fs.delete(tmp, mustExist = false) }
                    throw ce
                }
                if (!rendered) {
                    runCatching { fs.delete(tmp, mustExist = false) }
                    return null
                }
                tempFileLock.withLock {
                    var published = false
                    try {
                        fs.atomicMove(tmp, outFile)
                        published = true
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        try {
                            fs.delete(outFile, mustExist = false)
                            fs.atomicMove(tmp, outFile)
                            published = true
                        } catch (ce2: CancellationException) {
                            throw ce2
                        } catch (_: Throwable) {
                            runCatching { fs.delete(outFile, mustExist = false) }
                        }
                    } finally {
                        if (!published) {
                            runCatching { fs.delete(tmp, mustExist = false) }
                        }
                    }
                    pruneDirectoryLru(tempDir, MAX_TEMP_ARCHIVE_PAGES, fs)
                }
                val finalMeta = runCatching { fs.metadataOrNull(outFile) }.getOrNull()
                if (finalMeta?.isRegularFile == true && (finalMeta.size ?: 0L) > 0L) outFile else null
            }
        }
    }

    fun scanArchiveFile(
        archivePath: Path,
        coverRootDir: Path,
        preferredTitle: TitleType,
        noXmlSentinels: MutableMap<String, Long>? = null,
        fs: FileSystem = PlatformFs.fileSystem
    ): Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>? {
        val meta = runCatching { fs.metadataOrNull(archivePath) }.getOrNull() ?: return null
        if (!meta.isRegularFile) return null
        val fileSize = meta.size ?: return null
        if (fileSize < 32L) return null
        val absPath = archivePath.toString()
        val format = detectContainerFormat(absPath)
        if (format == LocalContainerFormat.FOLDER) return null
        val mtimeMs = PlatformFs.lastModifiedMillis(archivePath)
        val mtimeSec = if (mtimeMs > 0L) mtimeMs / 1000L else 0L

        return when (format) {
            LocalContainerFormat.CBZ, LocalContainerFormat.ZIP ->
                scanZipOrCbz(archivePath, absPath, fileSize, mtimeSec, coverRootDir, preferredTitle, noXmlSentinels, fs)
            LocalContainerFormat.PDF ->
                scanPdf(archivePath, absPath, fileSize, mtimeSec, coverRootDir, preferredTitle, fs)
            LocalContainerFormat.FOLDER -> null
        }
    }

    private fun scanZipOrCbz(
        archivePath: Path,
        absPath: String,
        fileSize: Long,
        mtimeSec: Long,
        coverRootDir: Path,
        preferredTitle: TitleType,
        noXmlSentinels: MutableMap<String, Long>?,
        fs: FileSystem
    ): Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>? {
        return try {
            val entries = PooledZipArchiveReader.listEntries(archivePath, fs) ?: return null
            val imageEntries = ArrayList<String>(64)
            var comicInfoEntryName: String? = null
            var nomediaEntryName: String? = null
            val stem = stemWithoutExtension(archivePath.name)
            var markerId = extractBracketGalleryId(stem)

            for (entry in entries) {
                if (entry.isDirectory) continue
                val name = entry.name
                val base = name.replace('\\', '/').substringAfterLast('/')
                if (base.equals("ComicInfo.xml", ignoreCase = true)) {
                    if (comicInfoEntryName == null || '/' !in name) {
                        comicInfoEntryName = name
                    }
                    continue
                }
                if (base == ".nomedia") {
                    if (nomediaEntryName == null || '/' !in name) {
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
                if ((entry.uncompressedSize > 0L || entry.compressedSize > 0L) &&
                    isSupportedImageEntryName(name) &&
                    imageEntries.size < MAX_ARCHIVE_PAGES
                ) {
                    imageEntries.add(name)
                }
            }

            if (imageEntries.isEmpty()) return null
            imageEntries.sortWith(NaturalPathComparator)

            val baseStem = stripBracketGalleryId(stem).ifBlank { stem }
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
                val (res, found) = PooledZipArchiveReader.readEntryBounded(
                    archivePath = archivePath,
                    entryName = nomediaEntryName,
                    maxInMemoryBytes = MAX_METADATA_ENTRY_BYTES,
                    fs = fs
                )
                val rawJson = if (found && !res.exceededLimit) {
                    res.bytes?.decodeToString()?.trim().orEmpty()
                } else {
                    ""
                }
                if (rawJson.startsWith("{")) {
                    try {
                        val json = MetaJson.parseObjectOrNull(rawJson)
                        if (json != null) {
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
                            json.optObject("title")?.let { tObj ->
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
                            val tagArr = json.optArray("tags")
                            if (tagArr != null && tagArr.isNotEmpty()) {
                                val parsed = ArrayList<Tag>(tagArr.size)
                                for (t in tagArr.indices) {
                                    val obj = tagArr.optObject(t) ?: continue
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
                            val pagesArr = json.optObject("images")?.optArray("pages")
                            if (pagesArr != null) {
                                val lim = minOf(pageCount, pagesArr.size)
                                for (p in 0 until lim) {
                                    val pObj = pagesArr.optObject(p) ?: continue
                                    val jw = pObj.optInt("w", 0)
                                    val jh = pObj.optInt("h", 0)
                                    if (jw in 1..65535 && jh in 1..65535) {
                                        widths[p] = jw
                                        heights[p] = jh
                                    }
                                }
                            }
                            if (parsedAnyField) {
                                hasMetadata = true
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                    }
                }
            }
            if (!hasMetadata && comicInfoEntryName != null) {
                val knownNoXml = noXmlSentinels?.get(absPath) == mtimeSec
                if (!knownNoXml) {
                    val (res, found) = PooledZipArchiveReader.readEntryBounded(
                        archivePath = archivePath,
                        entryName = comicInfoEntryName,
                        maxInMemoryBytes = MAX_METADATA_ENTRY_BYTES,
                        fs = fs
                    )
                    val parsedCi = if (found && !res.exceededLimit && res.bytes != null) {
                        ComicInfoXmlCodec.parse(res.bytes)
                    } else {
                        null
                    }
                    if (parsedCi != null) {
                        if (galleryId <= 0 && parsedCi.galleryId > 0) galleryId = parsedCi.galleryId
                        if (parsedCi.title.isNotBlank()) {
                            titlePretty = parsedCi.title
                            titleEnglish = parsedCi.title
                        }
                        if (!parsedCi.tags.isEmpty()) tags = parsedCi.tags
                        hasMetadata = true
                    } else {
                        noXmlSentinels?.put(absPath, mtimeSec)
                    }
                }
            } else if (!hasMetadata) {
                noXmlSentinels?.put(absPath, mtimeSec)
            }

            val coverDir = coverRootDir / COVER_DIR_NAME
            runCatching {
                fs.createDirectories(coverDir)
                PlatformFs.setExcludedFromBackup(coverDir, true)
            }
            val normAbsPath = PlatformFs.normalizeUnicodeNfc(absPath)
            val coverFile = coverDir / WyHash.diskFileName128("$normAbsPath|$mtimeSec|$fileSize", suffix = ".jpg")
            val existingCoverMeta = runCatching { fs.metadataOrNull(coverFile) }.getOrNull()
            if (existingCoverMeta == null || !existingCoverMeta.isRegularFile || (existingCoverMeta.size ?: 0L) <= 0L) {
                val (coverRes, coverFound) = PooledZipArchiveReader.readEntryBounded(
                    archivePath = archivePath,
                    entryName = imageEntries[0],
                    maxInMemoryBytes = MAX_IN_MEMORY_ENTRY_BYTES,
                    fs = fs
                )
                val rawBytes = if (coverFound && !coverRes.exceededLimit) coverRes.bytes else null
                if (rawBytes != null && rawBytes.isNotEmpty()) {
                    PlatformImageCodec.writeDownsampledCoverJpeg(
                        rawBytes = rawBytes,
                        destPath = coverFile,
                        maxWidthPx = 512,
                        maxHeightPx = 1024,
                        quality = 86
                    )
                }
            }

            val coverMetaAfter = runCatching { fs.metadataOrNull(coverFile) }.getOrNull()
            val coverPathStr = if (coverMetaAfter?.isRegularFile == true && (coverMetaAfter.size ?: 0L) > 0L) {
                coverFile.toString()
            } else {
                ""
            }
            val pageNums = IntArray(pageCount) { it + 1 }
            val snapshot = LocalLibrarySnapshotEntry(
                dirPath = normAbsPath,
                dirMtimeSec = mtimeSec,
                nomediaMtimeSec = mtimeSec,
                galleryId = galleryId.coerceAtLeast(0),
                mediaId = mediaId,
                uploadDateMillis = uploadMillis,
                favoriteCount = favCount,
                expectedTotalPages = pageCount,
                hasNomediaMetadata = hasMetadata,
                titlePretty = PlatformFs.normalizeUnicodeNfc(titlePretty),
                titleEnglish = PlatformFs.normalizeUnicodeNfc(titleEnglish),
                titleJapanese = PlatformFs.normalizeUnicodeNfc(titleJapanese),
                coverRelativeName = coverPathStr,
                pageNumbers = pageNums,
                pageRelativeNames = imageEntries,
                tags = tags,
                totalSizeBytes = fileSize,
                pageWidths = widths,
                pageHeights = heights
            )
            snapshot.toLocalGalleryItem(preferredTitle) to snapshot
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.w("Skipping unreadable archive ${archivePath.name}", t)
            null
        }
    }

    private fun scanPdf(
        pdfPath: Path,
        absPath: String,
        fileSize: Long,
        mtimeSec: Long,
        coverRootDir: Path,
        preferredTitle: TitleType,
        fs: FileSystem
    ): Pair<LocalGalleryItem, LocalLibrarySnapshotEntry>? {
        return try {
            val probe = PlatformPdfEngine.probeDocument(pdfPath, MAX_PDF_EAGER_DIM_PROBE_PAGES) ?: return null
            val pageCount = minOf(probe.pageCount, MAX_ARCHIVE_PAGES)
            if (pageCount <= 0) return null

            val coverDir = coverRootDir / COVER_DIR_NAME
            runCatching {
                fs.createDirectories(coverDir)
                PlatformFs.setExcludedFromBackup(coverDir, true)
            }
            val normAbsPath = PlatformFs.normalizeUnicodeNfc(absPath)
            val coverFile = coverDir / WyHash.diskFileName128("$normAbsPath|$mtimeSec|$fileSize", suffix = ".jpg")
            val existingCoverMeta = runCatching { fs.metadataOrNull(coverFile) }.getOrNull()
            if (existingCoverMeta == null || !existingCoverMeta.isRegularFile || (existingCoverMeta.size ?: 0L) <= 0L) {
                PlatformPdfEngine.renderPageToJpegFile(
                    pdfPath = pdfPath,
                    pageZeroBased = 0,
                    maxWidthPx = 512,
                    maxHeightPx = 1024,
                    outputPath = coverFile,
                    quality = 86
                )
            }

            val stem = PlatformFs.normalizeUnicodeNfc(stemWithoutExtension(pdfPath.name))
            val detectedId = extractBracketGalleryId(stem).coerceAtLeast(0)
            val baseStem = stripBracketGalleryId(stem).ifBlank { stem }
            val pageNums = IntArray(pageCount) { it + 1 }
            val pageRelNames = List(pageCount) { it.toString() }
            val coverMetaAfter = runCatching { fs.metadataOrNull(coverFile) }.getOrNull()
            val coverPathStr = if (coverMetaAfter?.isRegularFile == true && (coverMetaAfter.size ?: 0L) > 0L) {
                coverFile.toString()
            } else {
                ""
            }

            val snapshot = LocalLibrarySnapshotEntry(
                dirPath = normAbsPath,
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
                coverRelativeName = coverPathStr,
                pageNumbers = pageNums,
                pageRelativeNames = pageRelNames,
                tags = TagList(),
                totalSizeBytes = fileSize,
                pageWidths = probe.widths.let { if (it.size > pageCount) it.copyOf(pageCount) else it },
                pageHeights = probe.heights.let { if (it.size > pageCount) it.copyOf(pageCount) else it }
            )
            snapshot.toLocalGalleryItem(preferredTitle) to snapshot
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.w("Skipping unreadable PDF ${pdfPath.name}", t)
            null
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
        val lim = minOf(count, detail.pages.size)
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

    fun extractBracketGalleryId(nameStem: String): Int {
        TRAILING_BRACKET_ID_REGEX.find(nameStem)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { id ->
            if (id > 0) return id
        }
        val allMatches = BRACKET_ID_REGEX.findAll(nameStem).toList()
        if (allMatches.isEmpty()) return -1
        return allMatches.last().groupValues.getOrNull(1)?.toIntOrNull() ?: -1
    }

    fun stripBracketGalleryId(nameStem: String): String {
        val withoutTrailing = TRAILING_BRACKET_ID_REGEX.replace(nameStem, "").trim()
        return BRACKET_ID_REGEX.replace(withoutTrailing, "").trim()
    }

    private fun stemWithoutExtension(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0) fileName.substring(0, dot) else fileName
    }

    private fun pruneDirectoryLru(dir: Path, maxFiles: Int, fs: FileSystem) {
        val raw = runCatching { fs.list(dir) }.getOrDefault(emptyList())
        val files = raw.filter { p ->
            !p.name.endsWith(".tmp") && runCatching { fs.metadataOrNull(p)?.isRegularFile == true }.getOrDefault(false)
        }.sortedBy { PlatformFs.lastModifiedMillis(it) }
        if (files.size <= maxFiles) return
        val drop = files.size - maxFiles
        for (i in 0 until drop) {
            runCatching { fs.delete(files[i], mustExist = false) }
        }
    }
}

class ArchiveCoilFetcherFactory(
    private val cacheDir: Path = PlatformPaths.cacheDir,
    private val fs: FileSystem = PlatformFs.fileSystem
) : Fetcher.Factory<Uri> {
    override fun create(
        data: Uri,
        options: Options,
        imageLoader: ImageLoader
    ): Fetcher? {
        if (data.scheme != ArchivePageUri.SCHEME) return null
        val parsed = ArchivePageUri.parse(data.toString()) ?: return null
        return ArchiveCoilFetcher(cacheDir, data.toString(), parsed, options, fs)
    }
}

private class ArchiveCoilFetcher(
    private val cacheDir: Path,
    private val rawUri: String,
    private val parsed: ParsedArchiveUri,
    private val options: Options,
    private val fs: FileSystem
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val archivePath = parsed.filePath.toPath()
                val archMeta = runCatching { fs.metadataOrNull(archivePath) }.getOrNull()
                if (archMeta == null || !archMeta.isRegularFile) {
                    throw okio.FileNotFoundException("Archive missing: ${parsed.filePath}")
                }
                val ext = SavedImageConfig.normalizeExtension(parsed.entryName)
                val mime = SavedImageConfig.mimeTypeForExtension(ext)
                val (res, found) = PooledZipArchiveReader.readEntryBounded(
                    archivePath = archivePath,
                    entryName = parsed.entryName,
                    maxInMemoryBytes = ArchiveDocumentEngine.MAX_IN_MEMORY_ENTRY_BYTES,
                    fs = fs
                )
                val bytes = res.bytes
                if (found && bytes != null && bytes.isNotEmpty()) {
                    val buffer = Buffer().write(bytes)
                    SourceFetchResult(
                        source = ImageSource(source = buffer, fileSystem = fs),
                        mimeType = mime,
                        dataSource = DataSource.DISK
                    )
                } else if (found && res.exceededLimit) {
                    val tempFile = ArchiveDocumentEngine.materializeTempPageFile(cacheDir, rawUri, fs)
                        ?: throw okio.IOException("Failed materializing large archive entry")
                    SourceFetchResult(
                        source = ImageSource(file = tempFile, fileSystem = fs),
                        mimeType = mime,
                        dataSource = DataSource.DISK
                    )
                } else {
                    throw okio.FileNotFoundException("Missing entry ${parsed.entryName}")
                }
            }
            is ParsedArchiveUri.PdfPageRef -> {
                val pdfPath = parsed.filePath.toPath()
                val maxW = (options.size.width as? Dimension.Pixels)?.px ?: 2048
                val maxH = (options.size.height as? Dimension.Pixels)?.px ?: 3840
                val directImg = PlatformPdfEngine.renderPageAsCoilImage(
                    pdfPath = pdfPath,
                    pageZeroBased = parsed.pageZeroBased,
                    maxWidthPx = maxW,
                    maxHeightPx = maxH
                )
                if (directImg != null) {
                    ImageFetchResult(
                        image = directImg,
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                } else {
                    val jpegBytes = PlatformPdfEngine.renderPageEncodedJpeg(
                        pdfPath = pdfPath,
                        pageZeroBased = parsed.pageZeroBased,
                        maxWidthPx = maxW,
                        maxHeightPx = maxH,
                        quality = 88
                    ) ?: throw okio.IOException("Unable to render PDF page ${parsed.pageZeroBased + 1}")
                    SourceFetchResult(
                        source = ImageSource(source = Buffer().write(jpegBytes), fileSystem = fs),
                        mimeType = "image/jpeg",
                        dataSource = DataSource.DISK
                    )
                }
            }
        }
    }
}

class ArchiveResumeStore(
    private val file: Path,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val lock = PlatformLock()
    private val writeMutex = Mutex()
    private val genLock = PlatformLock()
    private var saveGeneration: Long = 0L
    private val _pagesByPath = MutableStateFlow<Map<String, Int>>(loadSync())
    val pagesByPath: StateFlow<Map<String, Int>> = _pagesByPath.asStateFlow()

    fun getResumePage(archivePath: String?): Int {
        if (archivePath.isNullOrBlank()) return 0
        val norm = PlatformFs.normalizeUnicodeNfc(archivePath)
        return _pagesByPath.value[norm] ?: _pagesByPath.value[archivePath] ?: 0
    }

    fun exportEntries(): Map<String, Int> = lock.withLock { LinkedHashMap(_pagesByPath.value) }

    fun replaceAll(entries: Map<String, Int>, syncDisk: Boolean = false) {
        val sanitized = LinkedHashMap<String, Int>()
        for ((p, pg) in entries) {
            if (p.isNotBlank() && pg > 0) {
                sanitized[PlatformFs.normalizeUnicodeNfc(p)] = pg
                if (sanitized.size >= MAX_ENTRIES) break
            }
        }
        val gen = lock.withLock {
            _pagesByPath.value = sanitized
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        if (syncDisk) {
            runBlocking {
                writeMutex.withLock {
                    val latestGen = genLock.withLock { saveGeneration }
                    if (gen < latestGen) return@withLock
                    val latest = lock.withLock { LinkedHashMap(_pagesByPath.value) }
                    saveSync(latest)
                }
            }
        } else {
            scope.launch {
                writeMutex.withLock {
                    val latestGen = genLock.withLock { saveGeneration }
                    if (gen < latestGen) return@withLock
                    val latest = lock.withLock { LinkedHashMap(_pagesByPath.value) }
                    saveSync(latest)
                }
            }
        }
    }

    fun mergeAll(incoming: Map<String, Int>, syncDisk: Boolean = false) {
        if (incoming.isEmpty()) return
        val gen = lock.withLock {
            val next = LinkedHashMap(_pagesByPath.value)
            for ((p, pg) in incoming) {
                if (p.isBlank() || pg <= 0) continue
                val norm = PlatformFs.normalizeUnicodeNfc(p)
                val prev = next[norm] ?: 0
                if (pg > prev) {
                    next[norm] = pg
                }
            }
            while (next.size > MAX_ENTRIES) {
                val firstKey = next.keys.firstOrNull() ?: break
                next.remove(firstKey)
            }
            _pagesByPath.value = next
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        if (syncDisk) {
            runBlocking {
                writeMutex.withLock {
                    val latestGen = genLock.withLock { saveGeneration }
                    if (gen < latestGen) return@withLock
                    val latest = lock.withLock { LinkedHashMap(_pagesByPath.value) }
                    saveSync(latest)
                }
            }
        } else {
            scope.launch {
                writeMutex.withLock {
                    val latestGen = genLock.withLock { saveGeneration }
                    if (gen < latestGen) return@withLock
                    val latest = lock.withLock { LinkedHashMap(_pagesByPath.value) }
                    saveSync(latest)
                }
            }
        }
    }

    fun withWriteLock(block: () -> Unit) {
        genLock.withLock { saveGeneration += 1L }
        runBlocking {
            writeMutex.withLock {
                block()
            }
        }
    }

    fun reloadFromDisk() {
        genLock.withLock { saveGeneration += 1L }
        runBlocking {
            writeMutex.withLock {
                val loaded = loadSync()
                lock.withLock {
                    _pagesByPath.value = loaded
                }
            }
        }
    }

    fun setResumePage(archivePath: String?, pageOneBased: Int) {
        if (archivePath.isNullOrBlank() || pageOneBased <= 0) return
        val gen = lock.withLock {
            if (_pagesByPath.value[archivePath] == pageOneBased) return
            val next = LinkedHashMap(_pagesByPath.value)
            next[archivePath] = pageOneBased
            while (next.size > MAX_ENTRIES) {
                val firstKey = next.keys.firstOrNull() ?: break
                next.remove(firstKey)
            }
            _pagesByPath.value = next
            genLock.withLock {
                saveGeneration += 1L
                saveGeneration
            }
        }
        scope.launch {
            writeMutex.withLock {
                val latestGen = genLock.withLock { saveGeneration }
                if (gen < latestGen) return@withLock
                val latest = lock.withLock { LinkedHashMap(_pagesByPath.value) }
                saveSync(latest)
            }
        }
    }

    private fun loadSync(): Map<String, Int> {
        val meta = runCatching { fs.metadataOrNull(file) }.getOrNull() ?: return emptyMap()
        if (!meta.isRegularFile || (meta.size ?: 0L) <= 2L) return emptyMap()
        return try {
            val raw = fs.read(file) { readUtf8() }
            val obj = MetaJson.parseObjectOrNull(raw) ?: return emptyMap()
            val arr = obj.optArray("items") ?: return emptyMap()
            val out = LinkedHashMap<String, Int>(arr.size)
            for (i in arr.indices) {
                val item = arr.optObject(i) ?: continue
                val p = item.optString("path")
                val pg = item.optInt("page", 0)
                if (p.isNotEmpty() && pg > 0) out[p] = pg
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun saveSync(entries: Map<String, Int>) {
        runCatching {
            val root = buildJsonObject {
                put("version", 1)
                put(
                    "items",
                    buildJsonArray {
                        for ((path, page) in entries) {
                            add(
                                buildJsonObject {
                                    put("path", path)
                                    put("page", page)
                                }
                            )
                        }
                    }
                )
            }
            PlatformFs.atomicWriteBytes(file, root.toString().encodeToByteArray())
        }
    }

    companion object {
        const val FILE_NAME: String = "meta_archive_resume.json"
        private const val MAX_ENTRIES = 4096
    }
}
