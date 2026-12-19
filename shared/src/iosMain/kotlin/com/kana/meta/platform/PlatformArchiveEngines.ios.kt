package com.kana.meta.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.Image
import coil3.asImage
import com.kana.meta.MetaIosRuntimeBridge
import com.kana.meta.core.util.MetaLog
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.Buffer
import okio.FileHandle
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextConcatCTM
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextDrawPDFPage
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGPDFDocumentCreateWithURL
import platform.CoreGraphics.CGPDFDocumentGetNumberOfPages
import platform.CoreGraphics.CGPDFDocumentGetPage
import platform.CoreGraphics.CGPDFDocumentRef
import platform.CoreGraphics.CGPDFDocumentRelease
import platform.CoreGraphics.CGPDFPageGetBoxRect
import platform.CoreGraphics.CGPDFPageGetDrawingTransform
import platform.CoreGraphics.CGPDFPageGetRotationAngle
import platform.CoreGraphics.CGPDFPageRef
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGPDFMediaBox
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.create
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCache
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIPresentationController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy
import platform.zlib.MAX_WBITS
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalForeignApi::class)
actual object PlatformRawDeflate {
    private const val CHUNK_SIZE: Int = 65536

    actual fun inflateBytesBounded(
        handle: FileHandle,
        offset: Long,
        compSize: Long,
        maxOutBytes: Long
    ): ZipInflateResult = memScoped {
        if (compSize <= 0L) return ZipInflateResult(ByteArray(0), exceededLimit = false)
        val stream = alloc<z_stream>()
        val initRc = inflateInit2(stream.ptr, -MAX_WBITS)
        if (initRc != Z_OK) return ZipInflateResult(null, exceededLimit = false)
        try {
            val outBuffer = Buffer()
            val inBuf = ByteArray(CHUNK_SIZE)
            val outBuf = ByteArray(CHUNK_SIZE)
            var remaining = compSize
            var cursor = offset
            var totalOut = 0L
            var reachedEnd = false
            outBuf.usePinned { outPin ->
                val outPtr = outPin.addressOf(0).reinterpret<UByteVar>()
                while (!reachedEnd) {
                    if (stream.avail_in == 0u && remaining > 0L) {
                        val toRead = minOf(remaining, inBuf.size.toLong()).toInt()
                        val n = handle.read(cursor, inBuf, 0, toRead)
                        if (n <= 0) break
                        cursor += n.toLong()
                        remaining -= n.toLong()
                        inBuf.usePinned { inPin ->
                            stream.next_in = inPin.addressOf(0).reinterpret<UByteVar>()
                            stream.avail_in = n.toUInt()
                            val status = pumpInflateToBuffer(
                                stream = stream,
                                outBuf = outBuf,
                                outPinPtr = outPtr,
                                maxOutBytes = maxOutBytes,
                                currentTotal = totalOut,
                                flushFlag = Z_NO_FLUSH,
                                onProduced = { produced ->
                                    totalOut += produced
                                    outBuffer.write(outBuf, 0, produced)
                                }
                            )
                            if (status < 0) return ZipInflateResult(null, exceededLimit = true)
                            if (status == 1) reachedEnd = true
                            if (status == 2) return ZipInflateResult(null, exceededLimit = false)
                        }
                    } else {
                        val flush = if (remaining <= 0L) Z_FINISH else Z_NO_FLUSH
                        if (remaining <= 0L && stream.avail_in == 0u) {
                            stream.next_in = null
                        }
                        val status = pumpInflateToBuffer(
                            stream = stream,
                            outBuf = outBuf,
                            outPinPtr = outPtr,
                            maxOutBytes = maxOutBytes,
                            currentTotal = totalOut,
                            flushFlag = flush,
                            onProduced = { produced ->
                                totalOut += produced
                                outBuffer.write(outBuf, 0, produced)
                            }
                        )
                        if (status < 0) return ZipInflateResult(null, exceededLimit = true)
                        if (status == 1) {
                            reachedEnd = true
                        } else if (status == 2) {
                            return ZipInflateResult(null, exceededLimit = false)
                        } else if (remaining <= 0L) {
                            break
                        }
                    }
                }
            }
            ZipInflateResult(outBuffer.readByteArray(), exceededLimit = false)
        } finally {
            inflateEnd(stream.ptr)
        }
    }

    actual fun inflateToFileBounded(
        handle: FileHandle,
        offset: Long,
        compSize: Long,
        destPath: Path,
        maxOutBytes: Long
    ): Boolean = memScoped {
        val fs = FileSystem.SYSTEM
        destPath.parent?.let { fs.createDirectories(it) }
        if (compSize <= 0L) {
            fs.sink(destPath).buffer().use { it.flush() }
            return true
        }
        val stream = alloc<z_stream>()
        val initRc = inflateInit2(stream.ptr, -MAX_WBITS)
        if (initRc != Z_OK) return false
        var success = false
        try {
            val inBuf = ByteArray(CHUNK_SIZE)
            val outBuf = ByteArray(CHUNK_SIZE)
            var remaining = compSize
            var cursor = offset
            var totalOut = 0L
            var reachedEnd = false
            fs.sink(destPath).buffer().use { sink ->
                outBuf.usePinned { outPin ->
                    val outPtr = outPin.addressOf(0).reinterpret<UByteVar>()
                    while (!reachedEnd && remaining > 0L) {
                        val toRead = minOf(remaining, inBuf.size.toLong()).toInt()
                        val n = handle.read(cursor, inBuf, 0, toRead)
                        if (n <= 0) break
                        cursor += n.toLong()
                        remaining -= n.toLong()
                        inBuf.usePinned { inPin ->
                            stream.next_in = inPin.addressOf(0).reinterpret<UByteVar>()
                            stream.avail_in = n.toUInt()
                            val status = pumpInflateToBuffer(
                                stream = stream,
                                outBuf = outBuf,
                                outPinPtr = outPtr,
                                maxOutBytes = maxOutBytes,
                                currentTotal = totalOut,
                                flushFlag = Z_NO_FLUSH,
                                onProduced = { produced ->
                                    totalOut += produced
                                    sink.write(outBuf, 0, produced)
                                }
                            )
                            if (status < 0 || status == 2) return false
                            if (status == 1) reachedEnd = true
                        }
                    }
                    if (!reachedEnd) {
                        stream.next_in = null
                        stream.avail_in = 0u
                        val drainStatus = pumpInflateToBuffer(
                            stream = stream,
                            outBuf = outBuf,
                            outPinPtr = outPtr,
                            maxOutBytes = maxOutBytes,
                            currentTotal = totalOut,
                            flushFlag = Z_FINISH,
                            onProduced = { produced ->
                                totalOut += produced
                                sink.write(outBuf, 0, produced)
                            }
                        )
                        if (drainStatus < 0 || drainStatus == 2) return false
                        if (drainStatus == 1) reachedEnd = true
                    }
                }
                sink.flush()
            }
            success = totalOut > 0L || reachedEnd
            success
        } catch (_: Throwable) {
            false
        } finally {
            inflateEnd(stream.ptr)
            if (!success) {
                runCatching { fs.delete(destPath, mustExist = false) }
            }
        }
    }

    private inline fun pumpInflateToBuffer(
        stream: z_stream,
        outBuf: ByteArray,
        outPinPtr: kotlinx.cinterop.CPointer<UByteVar>,
        maxOutBytes: Long,
        currentTotal: Long,
        flushFlag: Int = Z_NO_FLUSH,
        onProduced: (Int) -> Unit
    ): Int {
        var runningTotal = currentTotal
        do {
            stream.next_out = outPinPtr
            stream.avail_out = outBuf.size.toUInt()
            val rc = inflate(stream.ptr, flushFlag)
            val produced = outBuf.size - stream.avail_out.toInt()
            if (produced > 0) {
                runningTotal += produced.toLong()
                if (runningTotal > maxOutBytes) return -1
                onProduced(produced)
            }
            if (rc == Z_STREAM_END) return 1
            if (rc == Z_BUF_ERROR && produced == 0 && stream.avail_in == 0u) return 0
            if (rc != Z_OK && rc != Z_BUF_ERROR) return 2
            if (produced == 0 && stream.avail_out == outBuf.size.toUInt() && stream.avail_in == 0u) return 0
        } while (stream.avail_in > 0u || stream.avail_out == 0u)
        return 0
    }
}

@OptIn(ExperimentalForeignApi::class)
private val sharedDeviceRgbColorSpaceRef: platform.CoreGraphics.CGColorSpaceRef? by lazy {
    CGColorSpaceCreateDeviceRGB()
}

@OptIn(ExperimentalForeignApi::class)
internal fun sharedDeviceRgbColorSpace(): platform.CoreGraphics.CGColorSpaceRef? =
    sharedDeviceRgbColorSpaceRef

@OptIn(ExperimentalForeignApi::class)
actual object PlatformPdfEngine {
    private const val MAX_OPEN_PDF_SESSIONS = 3

    private class PdfSession(
        val filePath: String,
        val fileMtimeMs: Long,
        val fileLength: Long,
        val doc: CGPDFDocumentRef
    ) {
        val lock = PlatformLock()
        var closed: Boolean = false

        fun release() {
            lock.withLock {
                if (closed) return
                closed = true
                CGPDFDocumentRelease(doc)
            }
        }
    }

    private val poolLock = PlatformLock()
    private val pool = LinkedHashMap<String, PdfSession>(4)

    private fun acquireSession(pdfPath: Path): PdfSession? {
        val pathStr = PlatformFs.normalizeUnicodeNfc(pdfPath.toString())
        val meta = runCatching { PlatformFs.fileSystem.metadataOrNull(pdfPath) }.getOrNull() ?: return null
        val len = meta.size ?: return null
        if (!meta.isRegularFile || len < 16L) return null
        val mtimeMs = PlatformFs.lastModifiedMillis(pdfPath)

        var toClose: PdfSession? = null
        poolLock.withLock {
            val existing = pool.remove(pathStr)
            if (existing != null && !existing.closed && existing.fileMtimeMs == mtimeMs && existing.fileLength == len) {
                pool[pathStr] = existing
                return existing
            }
            toClose = existing
        }
        toClose?.release()

        val doc = autoreleasepool {
            val nsUrl = NSURL.fileURLWithPath(pathStr)
            val cfUrl = CFBridgingRetain(nsUrl) ?: return@autoreleasepool null
            try {
                CGPDFDocumentCreateWithURL(cfUrl as platform.CoreFoundation.CFURLRef)
            } finally {
                CFRelease(cfUrl)
            }
        } ?: return null

        var transferred = false
        val toRelease = ArrayList<PdfSession>(2)
        try {
            if (CGPDFDocumentGetNumberOfPages(doc) == 0uL) {
                return null
            }

            val created = PdfSession(pathStr, mtimeMs, len, doc)
            transferred = true
            val chosen = poolLock.withLock {
                val race = pool.remove(pathStr)
                if (race != null && !race.closed && race.fileMtimeMs == mtimeMs && race.fileLength == len) {
                    pool[pathStr] = race
                    toRelease.add(created)
                    race
                } else {
                    if (race != null) {
                        toRelease.add(race)
                    }
                    while (pool.size >= MAX_OPEN_PDF_SESSIONS) {
                        val eldestKey = pool.keys.firstOrNull() ?: break
                        pool.remove(eldestKey)?.let { toRelease.add(it) }
                    }
                    pool[pathStr] = created
                    created
                }
            }
            for (s in toRelease) {
                s.release()
            }
            return chosen
        } finally {
            if (!transferred) {
                CGPDFDocumentRelease(doc)
            }
        }
    }

    private fun uprightPageDimensions(page: CGPDFPageRef): Pair<Int, Int> {
        val rect = CGPDFPageGetBoxRect(page, kCGPDFMediaBox)
        val rawW = rect.useContents { abs(size.width) }.coerceAtLeast(1.0)
        val rawH = rect.useContents { abs(size.height) }.coerceAtLeast(1.0)
        val rot = ((CGPDFPageGetRotationAngle(page) % 360) + 360) % 360
        val swap = rot == 90 || rot == 270
        val w = (if (swap) rawH else rawW).roundToInt().coerceIn(1, 65535)
        val h = (if (swap) rawW else rawH).roundToInt().coerceIn(1, 65535)
        return w to h
    }

    actual fun probeDocument(pdfPath: Path, maxEagerDimPages: Int): PdfScanResult? = autoreleasepool {
        repeat(2) {
            val session = acquireSession(pdfPath) ?: return null
            var retry = false
            val res = session.lock.withLock {
                if (session.closed) {
                    retry = true
                    return@withLock null
                }
                val pageCount = CGPDFDocumentGetNumberOfPages(session.doc).toInt().coerceAtMost(32_768)
                if (pageCount <= 0) return@withLock null
                val firstPage = CGPDFDocumentGetPage(session.doc, 1uL) ?: return@withLock null
                val (firstW, firstH) = uprightPageDimensions(firstPage)
                val widths = IntArray(pageCount)
                val heights = IntArray(pageCount)
                widths[0] = firstW
                heights[0] = firstH
                val probeLimit = minOf(pageCount, maxEagerDimPages.coerceAtLeast(1))
                for (i in 1 until probeLimit) {
                    val page = CGPDFDocumentGetPage(session.doc, (i + 1).toULong())
                    if (page != null) {
                        val (w, h) = uprightPageDimensions(page)
                        widths[i] = w
                        heights[i] = h
                    } else {
                        widths[i] = firstW
                        heights[i] = firstH
                    }
                }
                for (i in probeLimit until pageCount) {
                    widths[i] = firstW
                    heights[i] = firstH
                }
                PdfScanResult(pageCount, widths, heights)
            }
            if (!retry) return@autoreleasepool res
        }
        null
    }

    actual fun renderPageToJpegFile(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        outputPath: Path,
        quality: Int
    ): Boolean {
        val jpegBytes = renderPageEncodedJpeg(pdfPath, pageZeroBased, maxWidthPx, maxHeightPx, quality) ?: return false
        if (jpegBytes.isEmpty()) return false
        return try {
            PlatformFs.atomicWriteBytes(outputPath, jpegBytes)
            true
        } catch (_: Throwable) {
            PlatformFs.deleteRecursively(outputPath)
            false
        }
    }

    actual fun renderPageAsCoilImage(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): Image? {
        val frame = renderPageRgba(pdfPath, pageZeroBased, maxWidthPx, maxHeightPx) ?: return null
        val skiaBitmap = Bitmap()
        val info = ImageInfo(
            width = frame.width,
            height = frame.height,
            colorType = ColorType.RGBA_8888,
            alphaType = ColorAlphaType.PREMUL
        )
        skiaBitmap.installPixels(info, frame.rgbaBytes, frame.width * 4)
        return skiaBitmap.asImage()
    }

    actual fun renderPageEncodedJpeg(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        quality: Int
    ): ByteArray? {
        val frame = renderPageRgba(pdfPath, pageZeroBased, maxWidthPx, maxHeightPx) ?: return null
        val colorSpace = CGColorSpaceCreateDeviceRGB() ?: return null
        val bytesPerRow = frame.width * 4
        val bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big
        return try {
            frame.rgbaBytes.usePinned { pinned ->
                val ctx = CGBitmapContextCreate(
                    data = pinned.addressOf(0),
                    width = frame.width.toULong(),
                    height = frame.height.toULong(),
                    bitsPerComponent = 8uL,
                    bytesPerRow = bytesPerRow.toULong(),
                    space = colorSpace,
                    bitmapInfo = bitmapInfo
                ) ?: return null
                try {
                    val cgImg = CGBitmapContextCreateImage(ctx) ?: return null
                    try {
                        autoreleasepool {
                            val uiImg = UIImage.imageWithCGImage(cgImg)
                            val nsData = UIImageJPEGRepresentation(
                                uiImg,
                                (quality.toDouble() / 100.0).coerceIn(0.1, 1.0)
                            ) ?: return@autoreleasepool null
                            nsDataToByteArray(nsData)
                        }
                    } finally {
                        CGImageRelease(cgImg)
                    }
                } finally {
                    CGContextRelease(ctx)
                }
            }
        } finally {
            CGColorSpaceRelease(colorSpace)
        }
    }

    actual fun renderPageRgba(
        pdfPath: Path,
        pageZeroBased: Int,
        maxWidthPx: Int,
        maxHeightPx: Int
    ): RenderedRgbaFrame? = autoreleasepool {
        repeat(2) {
            val session = acquireSession(pdfPath) ?: return@autoreleasepool null
            var retry = false
            val res = session.lock.withLock {
                if (session.closed) {
                    retry = true
                    return@withLock null
                }
                val pageCount = CGPDFDocumentGetNumberOfPages(session.doc).toInt().coerceAtMost(32_768)
                if (pageZeroBased !in 0 until pageCount) return@withLock null
                val page = CGPDFDocumentGetPage(session.doc, (pageZeroBased + 1).toULong()) ?: return@withLock null
                val (pw, ph) = uprightPageDimensions(page)
                val boundW = maxWidthPx.coerceIn(16, 4096)
                val boundH = maxHeightPx.coerceIn(16, 4096)
                val scale = min(boundW.toDouble() / pw.toDouble(), boundH.toDouble() / ph.toDouble())
                    .coerceIn(0.005, 8.0)
                val outW = (pw.toDouble() * scale).roundToInt().coerceIn(1, boundW)
                val outH = (ph.toDouble() * scale).roundToInt().coerceIn(1, boundH)
                renderPageRectRgba(
                    page = page,
                    canvasW = outW,
                    canvasH = outH,
                    destX = 0.0,
                    destY = 0.0,
                    destW = outW.toDouble(),
                    destH = outH.toDouble(),
                    preserveAspectRatio = true
                )
            }
            if (!retry) return@autoreleasepool res
        }
        null
    }

    actual fun renderPageRegionRgba(
        pdfPath: Path,
        pageZeroBased: Int,
        srcLeft: Float,
        srcTop: Float,
        srcRight: Float,
        srcBottom: Float,
        outWidthPx: Int,
        outHeightPx: Int
    ): RenderedRgbaFrame? = autoreleasepool {
        val u0 = srcLeft.coerceIn(0f, 0.99f)
        val v0 = srcTop.coerceIn(0f, 0.99f)
        val u1 = srcRight.coerceIn(u0 + 0.01f, 1f)
        val v1 = srcBottom.coerceIn(v0 + 0.01f, 1f)
        val outW = outWidthPx.coerceIn(16, 4096)
        val outH = outHeightPx.coerceIn(16, 4096)
        val fullW = outW.toDouble() / (u1 - u0).toDouble()
        val fullH = outH.toDouble() / (v1 - v0).toDouble()
        val destX = -u0.toDouble() * fullW
        val destY = -(1.0 - v1.toDouble()) * fullH

        repeat(2) {
            val session = acquireSession(pdfPath) ?: return@autoreleasepool null
            var retry = false
            val res = session.lock.withLock {
                if (session.closed) {
                    retry = true
                    return@withLock null
                }
                val pageCount = CGPDFDocumentGetNumberOfPages(session.doc).toInt().coerceAtMost(32_768)
                if (pageZeroBased !in 0 until pageCount) return@withLock null
                val page = CGPDFDocumentGetPage(session.doc, (pageZeroBased + 1).toULong()) ?: return@withLock null
                renderPageRectRgba(
                    page = page,
                    canvasW = outW,
                    canvasH = outH,
                    destX = destX,
                    destY = destY,
                    destW = fullW,
                    destH = fullH,
                    preserveAspectRatio = false
                )
            }
            if (!retry) return@autoreleasepool res
        }
        null
    }

    private fun renderPageRectRgba(
        page: CGPDFPageRef,
        canvasW: Int,
        canvasH: Int,
        destX: Double,
        destY: Double,
        destW: Double,
        destH: Double,
        preserveAspectRatio: Boolean
    ): RenderedRgbaFrame? {
        val colorSpace = sharedDeviceRgbColorSpace() ?: return null
        val bytesPerRow = canvasW * 4
        val pixels = ByteArray(bytesPerRow * canvasH)
        val bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big
        val ok = pixels.usePinned { pinned ->
            val ctx = CGBitmapContextCreate(
                data = pinned.addressOf(0),
                width = canvasW.toULong(),
                height = canvasH.toULong(),
                bitsPerComponent = 8uL,
                bytesPerRow = bytesPerRow.toULong(),
                space = colorSpace,
                bitmapInfo = bitmapInfo
            ) ?: return@usePinned false
            try {
                CGContextSetRGBFillColor(ctx, 1.0, 1.0, 1.0, 1.0)
                CGContextFillRect(ctx, CGRectMake(0.0, 0.0, canvasW.toDouble(), canvasH.toDouble()))
                val targetRect = CGRectMake(destX, destY, destW, destH)
                val transform = CGPDFPageGetDrawingTransform(page, kCGPDFMediaBox, targetRect, 0, preserveAspectRatio)
                CGContextConcatCTM(ctx, transform)
                CGContextDrawPDFPage(ctx, page)
                true
            } finally {
                CGContextRelease(ctx)
            }
        }
        return if (ok) RenderedRgbaFrame(canvasW, canvasH, pixels) else null
    }

    actual fun closeSession(pdfPath: String) {
        val key = PlatformFs.normalizeUnicodeNfc(pdfPath)
        val removed = poolLock.withLock { pool.remove(key) ?: pool.remove(pdfPath) }
        removed?.release()
    }

    actual fun closeAllSessions() {
        val copy = poolLock.withLock {
            val list = pool.values.toList()
            pool.clear()
            list
        }
        for (s in copy) {
            s.release()
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformImageCodec {
    actual fun writeDownsampledCoverJpeg(
        rawBytes: ByteArray,
        destPath: Path,
        maxWidthPx: Int,
        maxHeightPx: Int,
        quality: Int
    ): Boolean {
        if (rawBytes.size < 8) return false
        return autoreleasepool {
            val safeMaxW = maxWidthPx.coerceIn(64, 1024)
            val safeMaxH = maxHeightPx.coerceIn(64, 2048)
            val nsData = rawBytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = rawBytes.size.toULong())
            }
            val cfData = CFBridgingRetain(nsData) ?: return@autoreleasepool false
            val source = try {
                CGImageSourceCreateWithData(cfData as platform.CoreFoundation.CFDataRef, null)
            } finally {
                CFRelease(cfData)
            } ?: return@autoreleasepool false

            try {
                val opts = CFDictionaryCreateMutable(
                    null,
                    4,
                    kCFTypeDictionaryKeyCallBacks.ptr,
                    kCFTypeDictionaryValueCallBacks.ptr
                ) ?: return@autoreleasepool false
                val cfMaxPx = CFBridgingRetain(NSNumber(int = maxOf(safeMaxW, safeMaxH))) ?: run {
                    CFRelease(opts)
                    return@autoreleasepool false
                }
                val thumb = try {
                    CFDictionaryAddValue(opts, kCGImageSourceShouldCache, kCFBooleanFalse)
                    CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
                    CFDictionaryAddValue(opts, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue)
                    CFDictionaryAddValue(opts, kCGImageSourceThumbnailMaxPixelSize, cfMaxPx)
                    CGImageSourceCreateThumbnailAtIndex(source, 0uL, opts as CFDictionaryRef)
                } finally {
                    CFRelease(opts)
                    CFRelease(cfMaxPx)
                } ?: return@autoreleasepool false

                try {
                    val tw = CGImageGetWidth(thumb).toInt()
                    val th = CGImageGetHeight(thumb).toInt()
                    if (tw <= 0 || th <= 0) return@autoreleasepool false
                    val scale = if (tw > safeMaxW || th > safeMaxH) {
                        minOf(safeMaxW.toDouble() / tw.toDouble(), safeMaxH.toDouble() / th.toDouble())
                    } else {
                        1.0
                    }
                    val outW = (tw * scale).roundToInt().coerceIn(1, safeMaxW)
                    val outH = (th * scale).roundToInt().coerceIn(1, safeMaxH)
                    val colorSpace = sharedDeviceRgbColorSpace() ?: return@autoreleasepool false
                    val bytesPerRow = outW * 4
                    val pixels = ByteArray(bytesPerRow * outH)
                    val bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big
                    val encodedBytes = pixels.usePinned { pinned ->
                        val ctx = CGBitmapContextCreate(
                            data = pinned.addressOf(0),
                            width = outW.toULong(),
                            height = outH.toULong(),
                            bitsPerComponent = 8uL,
                            bytesPerRow = bytesPerRow.toULong(),
                            space = colorSpace,
                            bitmapInfo = bitmapInfo
                        ) ?: return@usePinned null
                        try {
                            CGContextSetRGBFillColor(ctx, 1.0, 1.0, 1.0, 1.0)
                            CGContextFillRect(ctx, CGRectMake(0.0, 0.0, outW.toDouble(), outH.toDouble()))
                            CGContextDrawImage(ctx, CGRectMake(0.0, 0.0, outW.toDouble(), outH.toDouble()), thumb)
                            val flattenedCg = CGBitmapContextCreateImage(ctx) ?: return@usePinned null
                            try {
                                val uiImg = UIImage.imageWithCGImage(flattenedCg)
                                val jpgData = UIImageJPEGRepresentation(
                                    uiImg,
                                    (quality.toDouble() / 100.0).coerceIn(0.1, 1.0)
                                ) ?: return@usePinned null
                                nsDataToByteArray(jpgData)
                            } finally {
                                CGImageRelease(flattenedCg)
                            }
                        } finally {
                            CGContextRelease(ctx)
                        }
                    } ?: return@autoreleasepool false
                    if (encodedBytes.isEmpty()) return@autoreleasepool false
                    PlatformFs.atomicWriteBytes(destPath, encodedBytes)
                    true
                } finally {
                    CGImageRelease(thumb)
                }
            } catch (t: Throwable) {
                MetaLog.w("Cover downsample encode failed for $destPath", t)
                PlatformFs.deleteRecursively(destPath)
                false
            } finally {
                CFRelease(source)
            }
        }
    }

    actual fun rgbaFrameToImageBitmap(frame: RenderedRgbaFrame): ImageBitmap? {
        if (frame.width <= 0 || frame.height <= 0 || frame.rgbaBytes.size < frame.width * frame.height * 4) {
            return null
        }
        val bmp = Bitmap()
        val info = ImageInfo(
            width = frame.width,
            height = frame.height,
            colorType = ColorType.RGBA_8888,
            alphaType = ColorAlphaType.PREMUL
        )
        bmp.installPixels(info, frame.rgbaBytes, frame.width * 4)
        return bmp.asComposeImageBitmap()
    }
}

@OptIn(ExperimentalForeignApi::class, ExperimentalEncodingApi::class)
actual object PlatformExternalFolderAccess {
    private val accessLock = PlatformLock()
    private var activeSecurityScopedUrl: NSURL? = null
    private var activeFolderPickerDelegate: NSObject? = null

    actual fun presentFolderPicker(onPicked: (path: String?, bookmarkBase64: String?) -> Unit) {
        dispatch_async(dispatch_get_main_queue()) {
            val top = findTopViewController()
            if (top == null) {
                onPicked(null, null)
                return@dispatch_async
            }
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeFolder), asCopy = false)
            picker.allowsMultipleSelection = false
            picker.popoverPresentationController?.let { pop ->
                pop.sourceView = top.view
                pop.sourceRect = CGRectMake(
                    top.view.bounds.useContents { size.width } / 2.0,
                    top.view.bounds.useContents { size.height } / 2.0,
                    1.0,
                    1.0
                )
            }
            MetaIosRuntimeBridge.beginSystemModalOrAuth()
            val finishLock = PlatformLock()
            var finished = false
            var modalReleased = false
            fun finishOnce(path: String?, bookmark: String?) {
                val (fire, releaseModal) = finishLock.withLock {
                    val f = !finished
                    if (f) finished = true
                    val r = !modalReleased
                    if (r) modalReleased = true
                    f to r
                }
                if (releaseModal) {
                    MetaIosRuntimeBridge.endSystemModalOrAuth()
                }
                if (fire) {
                    activeFolderPickerDelegate = null
                    onPicked(path, bookmark)
                }
            }

            val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {
                override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                    val pickedUrl = didPickDocumentsAtURLs.firstOrNull() as? NSURL
                    if (pickedUrl == null) {
                        finishOnce(null, null)
                        return
                    }
                    val accessed = pickedUrl.startAccessingSecurityScopedResource()
                    val bookmarkData = pickedUrl.bookmarkDataWithOptions(
                        options = 0uL,
                        includingResourceValuesForKeys = null,
                        relativeToURL = null,
                        error = null
                    )
                    val bookmarkB64 = bookmarkData?.let { Base64.encode(nsDataToByteArray(it)) }
                    val resolvedPath = pickedUrl.path
                    if (resolvedPath != null) {
                        accessLock.withLock {
                            activeSecurityScopedUrl?.stopAccessingSecurityScopedResource()
                            activeSecurityScopedUrl = if (accessed) pickedUrl else null
                        }
                        finishOnce(resolvedPath, bookmarkB64)
                    } else {
                        if (accessed) pickedUrl.stopAccessingSecurityScopedResource()
                        finishOnce(null, null)
                    }
                }

                override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                    finishOnce(null, null)
                }

                override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
                    finishOnce(null, null)
                }
            }
            activeFolderPickerDelegate = delegate
            picker.delegate = delegate
            picker.presentationController?.delegate = delegate
            top.presentViewController(picker, animated = true, completion = null)
        }
    }

    actual fun restorePersistedBookmark(bookmarkBase64: String): RestoredFolderBookmark? {
        if (bookmarkBase64.isBlank()) return null
        val rawBytes = runCatching { Base64.decode(bookmarkBase64.trim()) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: return null
        val data = rawBytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = rawBytes.size.toULong())
        }
        val resolvedUrl: NSURL
        val isStale: Boolean
        memScoped {
            val staleVar = alloc<BooleanVar>()
            staleVar.value = false
            resolvedUrl = NSURL.URLByResolvingBookmarkData(
                bookmarkData = data,
                options = 0uL,
                relativeToURL = null,
                bookmarkDataIsStale = staleVar.ptr,
                error = null
            ) ?: return null
            isStale = staleVar.value
        }
        val accessed = resolvedUrl.startAccessingSecurityScopedResource()
        val path = resolvedUrl.path
        if (path.isNullOrBlank()) {
            if (accessed) resolvedUrl.stopAccessingSecurityScopedResource()
            return null
        }
        accessLock.withLock {
            activeSecurityScopedUrl?.stopAccessingSecurityScopedResource()
            activeSecurityScopedUrl = if (accessed) resolvedUrl else null
        }
        val refreshed = if (isStale) {
            resolvedUrl.bookmarkDataWithOptions(
                options = 0uL,
                includingResourceValuesForKeys = null,
                relativeToURL = null,
                error = null
            )?.let { Base64.encode(nsDataToByteArray(it)) }
        } else {
            null
        }
        return RestoredFolderBookmark(path = path, refreshedBookmarkBase64 = refreshed)
    }

    actual fun releaseActiveFolderAccess() {
        accessLock.withLock {
            activeSecurityScopedUrl?.stopAccessingSecurityScopedResource()
            activeSecurityScopedUrl = null
        }
    }

    private fun findTopViewController(): UIViewController? {
        val scenes = UIApplication.sharedApplication.connectedScenes
        var root: UIViewController? = null
        for (scene in scenes) {
            val ws = scene as? UIWindowScene ?: continue
            val keyWin = ws.windows.firstOrNull { (it as? UIWindow)?.isKeyWindow() == true } as? UIWindow
            if (keyWin?.rootViewController != null) {
                root = keyWin.rootViewController
                break
            }
        }
        var current = root
        while (current?.presentedViewController != null) {
            current = current.presentedViewController
        }
        return current
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun nsDataToByteArray(data: NSData): ByteArray {
    val len = data.length.toInt()
    if (len <= 0) return ByteArray(0)
    val bytesPtr = data.bytes ?: return ByteArray(0)
    val out = ByteArray(len)
    out.usePinned { pinned ->
        memcpy(pinned.addressOf(0), bytesPtr, len.toULong())
    }
    return out
}
