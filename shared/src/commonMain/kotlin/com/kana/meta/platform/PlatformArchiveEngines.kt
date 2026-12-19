package com.kana.meta.platform

import androidx.compose.ui.graphics.ImageBitmap
import coil3.Image
import okio.FileHandle
import okio.Path

data class ZipInflateResult(
    val bytes: ByteArray?,
    val exceededLimit: Boolean
)

expect object PlatformRawDeflate {
    fun inflateBytesBounded(
        handle: FileHandle,
        offset: Long,
        compSize: Long,
        maxOutBytes: Long
    ): ZipInflateResult

    fun inflateToFileBounded(
        handle: FileHandle,
        offset: Long,
        compSize: Long,
        destPath: Path,
        maxOutBytes: Long
    ): Boolean
}

data class PdfScanResult(
    val pageCount: Int,
    val widths: IntArray,
    val heights: IntArray
)

data class RenderedRgbaFrame(
    val width: Int,
    val height: Int,
    val rgbaBytes: ByteArray
)

expect object PlatformPdfEngine {
    fun probeDocument(pdfPath: Path, maxEagerDimPages: Int = 256): PdfScanResult?

    fun renderPageToJpegFile(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        outputPath: Path,
        quality: Int = 86
    ): Boolean

    fun renderPageAsCoilImage(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): Image?

    fun renderPageEncodedJpeg(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        quality: Int = 88
    ): ByteArray?

    fun renderPageRgba(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): RenderedRgbaFrame?

    fun renderPageRegionRgba(
        pdfPath: Path,
        pageZeroBased: Int,
        srcLeft: Float,
        srcTop: Float,
        srcRight: Float,
        srcBottom: Float,
        outWidthPx: Int,
        outHeightPx: Int
    ): RenderedRgbaFrame?

    fun closeSession(pdfPath: String)

    fun closeAllSessions()
}

expect object PlatformImageCodec {
    fun writeDownsampledCoverJpeg(
        rawBytes: ByteArray,
        destPath: Path,
        maxWidthPx: Int = 512,
        maxHeightPx: Int = 1024,
        quality: Int = 86
    ): Boolean

    fun rgbaFrameToImageBitmap(frame: RenderedRgbaFrame): ImageBitmap?
}

data class RestoredFolderBookmark(
    val path: String,
    val refreshedBookmarkBase64: String?
)

expect object PlatformExternalFolderAccess {
    fun presentFolderPicker(onPicked: (path: String?, bookmarkBase64: String?) -> Unit)
    fun restorePersistedBookmark(bookmarkBase64: String): RestoredFolderBookmark?
    fun releaseActiveFolderAccess()
}
