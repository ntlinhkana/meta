package com.kana.meta.data.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.nativebridge.PascalEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class ProbedImageFormat(val nativeCode: Int, val mimeType: String) {
    UNKNOWN(0, "application/octet-stream"),
    JPEG(1, "image/jpeg"),
    PNG(2, "image/png"),
    WEBP(3, "image/webp"),
    GIF(4, "image/gif");

    companion object {
        fun fromNativeCode(code: Int): ProbedImageFormat = when (code) {
            1 -> JPEG
            2 -> PNG
            3 -> WEBP
            4 -> GIF
            else -> UNKNOWN
        }
    }
}

@Immutable
data class ImageProbeInfo(
    val format: ProbedImageFormat,
    val width: Int,
    val height: Int,
    val isValidHeader: Boolean,
    val isAnimated: Boolean,
    val hasAlpha: Boolean,
    val isTailVerified: Boolean,
    val isTruncated: Boolean,
    val fileSizeBytes: Long
) {
    val hasValidDimensions: Boolean
        get() = width > 0 && height > 0
}

object ImageHeaderProber {
    private const val FLAG_VALID_HEADER = 1
    private const val FLAG_ANIMATED = 2
    private const val FLAG_HAS_ALPHA = 4
    private const val FLAG_TAIL_VERIFIED = 8
    private const val FLAG_TRUNCATED = 16

    fun probeFile(file: File, verifyTail: Boolean = false): ImageProbeInfo? {
        val path = file.absolutePath
        if (path.isEmpty()) return null
        if (PascalEngine.isAvailable) {
            val nativeRes = PascalEngine.probeImageFile(
                pathUtf8 = path.toByteArray(StandardCharsets.UTF_8),
                verifyTail = verifyTail
            )
            if (nativeRes != null && nativeRes.size >= 6) {
                val flags = nativeRes[3]
                val sizeLow = nativeRes[4].toLong() and 0xFFFF_FFFFL
                val sizeHigh = (nativeRes[5].toLong() and 0xFFFF_FFFFL) shl 32
                return ImageProbeInfo(
                    format = ProbedImageFormat.fromNativeCode(nativeRes[0]),
                    width = nativeRes[1],
                    height = nativeRes[2],
                    isValidHeader = (flags and FLAG_VALID_HEADER) != 0,
                    isAnimated = (flags and FLAG_ANIMATED) != 0,
                    hasAlpha = (flags and FLAG_HAS_ALPHA) != 0,
                    isTailVerified = (flags and FLAG_TAIL_VERIFIED) != 0,
                    isTruncated = (flags and FLAG_TRUNCATED) != 0,
                    fileSizeBytes = sizeHigh or sizeLow
                )
            }
        }
        return probeFileJvm(file, verifyTail)
    }

    private fun probeFileJvm(file: File, verifyTail: Boolean): ImageProbeInfo? {
        if (!file.isFile) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val fileSize = raf.length()
                if (fileSize < 10L) return null
                val headLen = min(fileSize, 1024L).toInt()
                val head = ByteArray(headLen)
                raf.readFully(head, 0, headLen)
                when {
                    isPngSignature(head, headLen) -> probePngJvm(raf, head, headLen, fileSize, verifyTail)
                    isWebpSignature(head, headLen) -> probeWebpJvm(head, headLen, fileSize, verifyTail)
                    isGifSignature(head, headLen) -> probeGifJvm(raf, head, headLen, fileSize, verifyTail)
                    isJpegSignature(head, headLen) -> probeJpegJvm(raf, head, headLen, fileSize, verifyTail)
                    else -> null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isPngSignature(buf: ByteArray, len: Int): Boolean {
        return len >= 24 &&
            (buf[0].toInt() and 0xFF) == 0x89 &&
            (buf[1].toInt() and 0xFF) == 0x50 &&
            (buf[2].toInt() and 0xFF) == 0x4E &&
            (buf[3].toInt() and 0xFF) == 0x47 &&
            (buf[4].toInt() and 0xFF) == 0x0D &&
            (buf[5].toInt() and 0xFF) == 0x0A &&
            (buf[6].toInt() and 0xFF) == 0x1A &&
            (buf[7].toInt() and 0xFF) == 0x0A
    }

    private fun isWebpSignature(buf: ByteArray, len: Int): Boolean {
        return len >= 16 &&
            buf[0] == 'R'.code.toByte() &&
            buf[1] == 'I'.code.toByte() &&
            buf[2] == 'F'.code.toByte() &&
            buf[3] == 'F'.code.toByte() &&
            buf[8] == 'W'.code.toByte() &&
            buf[9] == 'E'.code.toByte() &&
            buf[10] == 'B'.code.toByte() &&
            buf[11] == 'P'.code.toByte()
    }

    private fun isGifSignature(buf: ByteArray, len: Int): Boolean {
        if (len < 10) return false
        if (buf[0] != 'G'.code.toByte() || buf[1] != 'I'.code.toByte() || buf[2] != 'F'.code.toByte()) return false
        if (buf[3] != '8'.code.toByte()) return false
        val v = buf[4]
        return (v == '7'.code.toByte() || v == '9'.code.toByte()) && buf[5] == 'a'.code.toByte()
    }

    private fun isJpegSignature(buf: ByteArray, len: Int): Boolean {
        return len >= 4 &&
            (buf[0].toInt() and 0xFF) == 0xFF &&
            (buf[1].toInt() and 0xFF) == 0xD8 &&
            (buf[2].toInt() and 0xFF) == 0xFF
    }

    private fun readBe32(buf: ByteArray, off: Int): Int {
        return ((buf[off].toInt() and 0xFF) shl 24) or
            ((buf[off + 1].toInt() and 0xFF) shl 16) or
            ((buf[off + 2].toInt() and 0xFF) shl 8) or
            (buf[off + 3].toInt() and 0xFF)
    }

    private fun readLe32(buf: ByteArray, off: Int): Long {
        return (buf[off].toLong() and 0xFFL) or
            ((buf[off + 1].toLong() and 0xFFL) shl 8) or
            ((buf[off + 2].toLong() and 0xFFL) shl 16) or
            ((buf[off + 3].toLong() and 0xFFL) shl 24)
    }

    private fun readBe16(buf: ByteArray, off: Int): Int {
        return ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)
    }

    private fun readLe16(buf: ByteArray, off: Int): Int {
        return (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)
    }

    private fun readLe24(buf: ByteArray, off: Int): Int {
        return (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16)
    }

    private fun probePngJvm(
        raf: RandomAccessFile,
        head: ByteArray,
        headLen: Int,
        fileSize: Long,
        verifyTail: Boolean
    ): ImageProbeInfo? {
        if (headLen < 26) return null
        if (head[12] != 'I'.code.toByte() || head[13] != 'H'.code.toByte() ||
            head[14] != 'D'.code.toByte() || head[15] != 'R'.code.toByte()
        ) {
            return null
        }
        val w = readBe32(head, 16)
        val h = readBe32(head, 20)
        if (w <= 0 || h <= 0) return null
        val colorType = head[25].toInt() and 0xFF
        var hasAlpha = colorType == 4 || colorType == 6
        var isAnimated = false
        var pos = 8
        var steps = 0
        while (pos + 8 <= headLen && steps < 24) {
            val chunkLen = readBe32(head, pos)
            if (chunkLen < 0) break
            val c0 = head[pos + 4].toInt().toChar()
            val c1 = head[pos + 5].toInt().toChar()
            val c2 = head[pos + 6].toInt().toChar()
            val c3 = head[pos + 7].toInt().toChar()
            if (c0 == 'a' && c1 == 'c' && c2 == 'T' && c3 == 'L') {
                if (pos + 12 <= headLen && readBe32(head, pos + 8) > 1) {
                    isAnimated = true
                }
            } else if (c0 == 't' && c1 == 'R' && c2 == 'N' && c3 == 'S') {
                hasAlpha = true
            } else if (c0 == 'I' && c1 == 'D' && c2 == 'A' && c3 == 'T') {
                break
            }
            val next = pos.toLong() + 12L + chunkLen.toLong()
            if (next > headLen) break
            pos = next.toInt()
            steps++
        }
        var tailVerified = false
        var truncated = false
        if (verifyTail) {
            if (fileSize < 12L) {
                truncated = true
            } else {
                val tailLen = min(64L, fileSize).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(fileSize - tailLen)
                raf.readFully(tail, 0, tailLen)
                var foundIend = false
                for (i in 0..(tailLen - 8)) {
                    if (tail[i] == 'I'.code.toByte() &&
                        tail[i + 1] == 'E'.code.toByte() &&
                        tail[i + 2] == 'N'.code.toByte() &&
                        tail[i + 3] == 'D'.code.toByte()
                    ) {
                        foundIend = true
                        break
                    }
                }
                truncated = !foundIend
                tailVerified = foundIend
            }
        }
        return ImageProbeInfo(
            format = ProbedImageFormat.PNG,
            width = w,
            height = h,
            isValidHeader = true,
            isAnimated = isAnimated,
            hasAlpha = hasAlpha,
            isTailVerified = tailVerified,
            isTruncated = truncated,
            fileSizeBytes = fileSize
        )
    }

    private fun probeWebpJvm(
        head: ByteArray,
        headLen: Int,
        fileSize: Long,
        verifyTail: Boolean
    ): ImageProbeInfo? {
        if (headLen < 30) return null
        val riffSize = readLe32(head, 4)
        val c0 = head[12].toInt().toChar()
        val c1 = head[13].toInt().toChar()
        val c2 = head[14].toInt().toChar()
        val c3 = head[15].toInt().toChar()
        var w = 0
        var h = 0
        var hasAlpha = false
        var isAnimated = false
        if (c0 == 'V' && c1 == 'P' && c2 == '8' && c3 == ' ') {
            if ((head[23].toInt() and 0xFF) == 0x9D &&
                (head[24].toInt() and 0xFF) == 0x01 &&
                (head[25].toInt() and 0xFF) == 0x2A
            ) {
                w = readLe16(head, 26) and 0x3FFF
                h = readLe16(head, 28) and 0x3FFF
            }
        } else if (c0 == 'V' && c1 == 'P' && c2 == '8' && c3 == 'L') {
            if ((head[20].toInt() and 0xFF) == 0x2F) {
                val bits = readLe32(head, 21).toInt()
                w = (bits and 0x3FFF) + 1
                h = ((bits ushr 14) and 0x3FFF) + 1
                if (((bits ushr 28) and 1) != 0) hasAlpha = true
            }
        } else if (c0 == 'V' && c1 == 'P' && c2 == '8' && c3 == 'X') {
            val flags = head[20].toInt() and 0xFF
            isAnimated = (flags and 0x02) != 0
            hasAlpha = (flags and 0x10) != 0
            w = readLe24(head, 24) + 1
            h = readLe24(head, 27) + 1
        }
        if (w <= 0 || h <= 0) return null
        val expectedRiffEnd = riffSize + 8L
        val webpTailOk = fileSize >= 12L && expectedRiffEnd >= 20L && fileSize >= expectedRiffEnd
        val truncated = verifyTail && !webpTailOk
        val tailVerified = verifyTail && webpTailOk
        return ImageProbeInfo(
            format = ProbedImageFormat.WEBP,
            width = w,
            height = h,
            isValidHeader = true,
            isAnimated = isAnimated,
            hasAlpha = hasAlpha,
            isTailVerified = tailVerified,
            isTruncated = truncated,
            fileSizeBytes = fileSize
        )
    }

    private fun probeGifJvm(
        raf: RandomAccessFile,
        head: ByteArray,
        headLen: Int,
        fileSize: Long,
        verifyTail: Boolean
    ): ImageProbeInfo? {
        val w = readLe16(head, 6)
        val h = readLe16(head, 8)
        if (w <= 0 || h <= 0) return null
        var isAnimated = false
        val packed = head[10].toInt() and 0xFF
        var pos = 13
        if ((packed and 0x80) != 0) {
            pos += 3 * (1 shl ((packed and 7) + 1))
        }
        var frameCount = 0
        var gceCount = 0
        while (pos < headLen) {
            val blockId = head[pos].toInt() and 0xFF
            pos++
            if (blockId == 0x3B) {
                break
            } else if (blockId == 0x21) {
                if (pos >= headLen) break
                val extLabel = head[pos].toInt() and 0xFF
                if (extLabel == 0xF9) {
                    gceCount++
                }
                pos++
                var isFirstSub = true
                while (pos < headLen) {
                    val subLen = head[pos].toInt() and 0xFF
                    pos++
                    if (subLen == 0) break
                    if (extLabel == 0xFF && isFirstSub && subLen == 11 && pos + 11 <= headLen) {
                        val appTag = String(head, pos, 11, Charsets.US_ASCII)
                        if (appTag == "NETSCAPE2.0" || appTag == "ANIMEXTS1.0") {
                            isAnimated = true
                        }
                    }
                    isFirstSub = false
                    pos += subLen
                }
                if (isAnimated || gceCount >= 2) {
                    isAnimated = true
                    break
                }
            } else if (blockId == 0x2C) {
                frameCount++
                if (frameCount >= 2) {
                    isAnimated = true
                    break
                }
                if (pos + 9 > headLen) break
                val localPacked = head[pos + 8].toInt() and 0xFF
                pos += 9
                if ((localPacked and 0x80) != 0) {
                    pos += 3 * (1 shl ((localPacked and 7) + 1))
                }
                if (pos >= headLen) break
                pos++
                while (pos < headLen) {
                    val subLen = head[pos].toInt() and 0xFF
                    pos++
                    if (subLen == 0) break
                    pos += subLen
                }
            } else {
                break
            }
        }
        var tailVerified = false
        var truncated = false
        if (verifyTail) {
            if (fileSize < 12L) {
                truncated = true
            } else {
                val tailLen = min(64L, fileSize).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(fileSize - tailLen)
                raf.readFully(tail, 0, tailLen)
                var idx = tailLen - 1
                while (idx >= 0 && tail[idx].toInt() == 0) idx--
                val ok = idx >= 0 && (tail[idx].toInt() and 0xFF) == 0x3B
                truncated = !ok
                tailVerified = ok
            }
        }
        return ImageProbeInfo(
            format = ProbedImageFormat.GIF,
            width = w,
            height = h,
            isValidHeader = true,
            isAnimated = isAnimated,
            hasAlpha = true,
            isTailVerified = tailVerified,
            isTruncated = truncated,
            fileSizeBytes = fileSize
        )
    }

    private fun probeJpegJvm(
        raf: RandomAccessFile,
        head: ByteArray,
        headLen: Int,
        fileSize: Long,
        verifyTail: Boolean
    ): ImageProbeInfo? {
        var w = 0
        var h = 0
        val parsedInHead = scanJpegSofInBuffer(head, headLen)
        if (parsedInHead != null) {
            w = parsedInHead.first
            h = parsedInHead.second
        } else {
            var pos = 2L
            val chunk = ByteArray(16)
            var steps = 0
            while (pos + 9L <= fileSize && steps < 128) {
                raf.seek(pos)
                val n = raf.read(chunk, 0, min(16L, fileSize - pos).toInt())
                if (n < 4) break
                var mOff = 0
                while (mOff < n && (chunk[mOff].toInt() and 0xFF) != 0xFF) mOff++
                if (mOff >= n) {
                    pos += n.toLong()
                    steps++
                    continue
                }
                while (mOff < n && (chunk[mOff].toInt() and 0xFF) == 0xFF) mOff++
                if (mOff >= n) {
                    pos += (n - 1).toLong()
                    steps++
                    continue
                }
                val marker = chunk[mOff].toInt() and 0xFF
                val afterMarker = pos + mOff + 1L
                if (marker == 0xD9 || marker == 0xDA) break
                if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) {
                    pos = afterMarker
                    steps++
                    continue
                }
                if (mOff + 3 >= n) {
                    val avail = min(9L, fileSize - afterMarker).toInt()
                    if (avail < 2) break
                    raf.seek(afterMarker)
                    val segRead = raf.read(chunk, 0, avail)
                    if (segRead < 2) break
                    val segLen = readBe16(chunk, 0)
                    if (segLen < 2) break
                    if (isJpegSofMarker(marker)) {
                        if (segRead < 7) break
                        h = readBe16(chunk, 3)
                        w = readBe16(chunk, 5)
                        break
                    }
                    pos = afterMarker + segLen.toLong()
                } else {
                    val segLen = readBe16(chunk, mOff + 1)
                    if (segLen < 2) break
                    if (isJpegSofMarker(marker)) {
                        if (mOff + 8 <= n) {
                            h = readBe16(chunk, mOff + 4)
                            w = readBe16(chunk, mOff + 6)
                        } else if (fileSize - afterMarker >= 7L) {
                            raf.seek(afterMarker + 3L)
                            raf.readFully(chunk, 0, 4)
                            h = readBe16(chunk, 0)
                            w = readBe16(chunk, 2)
                        }
                        break
                    }
                    pos = afterMarker + segLen.toLong()
                }
                steps++
            }
        }
        if (w <= 0 || h <= 0) return null
        var tailVerified = false
        var truncated = false
        if (verifyTail) {
            if (fileSize < 12L) {
                truncated = true
            } else {
                val tailLen = min(64L, fileSize).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(fileSize - tailLen)
                raf.readFully(tail, 0, tailLen)
                var foundEoi = false
                for (i in (tailLen - 2) downTo 0) {
                    if ((tail[i].toInt() and 0xFF) == 0xFF && (tail[i + 1].toInt() and 0xFF) == 0xD9) {
                        foundEoi = true
                        break
                    }
                }
                truncated = !foundEoi
                tailVerified = foundEoi
            }
        }
        return ImageProbeInfo(
            format = ProbedImageFormat.JPEG,
            width = w,
            height = h,
            isValidHeader = true,
            isAnimated = false,
            hasAlpha = false,
            isTailVerified = tailVerified,
            isTruncated = truncated,
            fileSizeBytes = fileSize
        )
    }

    private fun scanJpegSofInBuffer(buf: ByteArray, len: Int): Pair<Int, Int>? {
        var pos = 2
        while (pos + 4 <= len) {
            while (pos < len && (buf[pos].toInt() and 0xFF) != 0xFF) pos++
            while (pos < len && (buf[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= len) return null
            val marker = buf[pos].toInt() and 0xFF
            pos++
            if (marker == 0xD9 || marker == 0xDA) return null
            if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) continue
            if (pos + 2 > len) return null
            val segLen = readBe16(buf, pos)
            if (segLen < 2) return null
            if (isJpegSofMarker(marker)) {
                if (pos + 7 > len) return null
                val h = readBe16(buf, pos + 3)
                val w = readBe16(buf, pos + 5)
                return if (w > 0 && h > 0) w to h else null
            }
            pos += segLen
        }
        return null
    }

    private fun isJpegSofMarker(marker: Int): Boolean {
        return marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
    }
}

@Immutable
data class PageCropMetrics(
    val leftFrac: Float = 0f,
    val topFrac: Float = 0f,
    val rightFrac: Float = 1f,
    val bottomFrac: Float = 1f,
    val gutterXFrac: Float = 0.5f,
    val bgArgb: Int = 0xFFFFFFFF.toInt(),
    val isWideSpread: Boolean = false,
    val hasCleanGutter: Boolean = false,
    val hasAsymmetricPadding: Boolean = false,
    val isCropped: Boolean = false,
    val retainedAreaPercent: Int = 100,
    val blackPoint: Int = 0,
    val whitePoint: Int = 255
) {
    val widthFrac: Float
        get() = (rightFrac - leftFrac).coerceIn(0.1f, 1f)

    val heightFrac: Float
        get() = (bottomFrac - topFrac).coerceIn(0.1f, 1f)

    fun withMinimumHorizontalSpan(targetWidthFrac: Float): PageCropMetrics {
        if (isWideSpread || !isCropped) return this
        val clampedTarget = targetWidthFrac.coerceIn(0.1f, 1f)
        val currentWidth = widthFrac
        if (currentWidth >= clampedTarget - 0.005f) return this
        val expandTotal = clampedTarget - currentWidth
        val availLeft = leftFrac.coerceAtLeast(0f)
        val availRight = (1f - rightFrac).coerceAtLeast(0f)
        val availTotal = availLeft + availRight
        if (availTotal <= 0.0001f) return this
        val leftWeight = availLeft / availTotal
        val rightWeight = availRight / availTotal
        var newLeft = leftFrac - expandTotal * leftWeight
        var newRight = rightFrac + expandTotal * rightWeight
        if (newLeft < 0f) {
            newRight = (newRight - newLeft).coerceAtMost(1f)
            newLeft = 0f
        }
        if (newRight > 1f) {
            newLeft = (newLeft - (newRight - 1f)).coerceAtLeast(0f)
            newRight = 1f
        }
        val stillCropped = newLeft > 0.005f || topFrac > 0.005f || newRight < 0.995f || bottomFrac < 0.995f
        val nextRetained = (((newRight - newLeft) * (bottomFrac - topFrac)) * 100f).toInt().coerceIn(60, 100)
        return copy(
            leftFrac = newLeft,
            rightFrac = newRight,
            isCropped = stillCropped,
            retainedAreaPercent = nextRetained
        )
    }

    fun withMinimumVerticalSpan(targetHeightFrac: Float): PageCropMetrics {
        if (isWideSpread || !isCropped) return this
        val clampedTarget = targetHeightFrac.coerceIn(0.1f, 1f)
        val currentHeight = heightFrac
        if (currentHeight >= clampedTarget - 0.005f) return this
        val expandTotal = clampedTarget - currentHeight
        val availTop = topFrac.coerceAtLeast(0f)
        val availBottom = (1f - bottomFrac).coerceAtLeast(0f)
        val availTotal = availTop + availBottom
        if (availTotal <= 0.0001f) return this
        val topWeight = availTop / availTotal
        val bottomWeight = availBottom / availTotal
        var newTop = topFrac - expandTotal * topWeight
        var newBottom = bottomFrac + expandTotal * bottomWeight
        if (newTop < 0f) {
            newBottom = (newBottom - newTop).coerceAtMost(1f)
            newTop = 0f
        }
        if (newBottom > 1f) {
            newTop = (newTop - (newBottom - 1f)).coerceAtLeast(0f)
            newBottom = 1f
        }
        val stillCropped = leftFrac > 0.005f || newTop > 0.005f || rightFrac < 0.995f || newBottom < 0.995f
        val nextRetained = (((rightFrac - leftFrac) * (newBottom - newTop)) * 100f).toInt().coerceIn(60, 100)
        return copy(
            topFrac = newTop,
            bottomFrac = newBottom,
            isCropped = stillCropped,
            retainedAreaPercent = nextRetained
        )
    }

    companion object {
        val IDENTITY = PageCropMetrics()

        private const val NORM_SCALE = 10000f
        private const val FLAG_WIDE_SPREAD = 1
        private const val FLAG_CLEAN_GUTTER = 2
        private const val FLAG_ASYMMETRIC_PADDING = 4
        private const val FLAG_CROPPED = 8

        fun fromNativeArray(arr: IntArray): PageCropMetrics {
            val l = (arr[0].coerceIn(0, 10000)) / NORM_SCALE
            val t = (arr[1].coerceIn(0, 10000)) / NORM_SCALE
            val r = (arr[2].coerceIn(0, 10000)) / NORM_SCALE
            val b = (arr[3].coerceIn(0, 10000)) / NORM_SCALE
            val gx = (arr[4].coerceIn(1000, 9000)) / NORM_SCALE
            val bg = arr[5]
            val flags = arr[6]
            val area = arr[7].coerceIn(60, 100)
            val bp = if (arr.size >= 10) arr[8].coerceIn(0, 255) else 0
            val wp = if (arr.size >= 10) arr[9].coerceIn(bp, 255) else 255
            if (r <= l + 0.05f || b <= t + 0.05f) {
                return IDENTITY.copy(bgArgb = bg, blackPoint = bp, whitePoint = wp)
            }
            return PageCropMetrics(
                leftFrac = l,
                topFrac = t,
                rightFrac = r,
                bottomFrac = b,
                gutterXFrac = gx,
                bgArgb = bg,
                isWideSpread = (flags and FLAG_WIDE_SPREAD) != 0,
                hasCleanGutter = (flags and FLAG_CLEAN_GUTTER) != 0,
                hasAsymmetricPadding = (flags and FLAG_ASYMMETRIC_PADDING) != 0,
                isCropped = (flags and FLAG_CROPPED) != 0,
                retainedAreaPercent = area,
                blackPoint = bp,
                whitePoint = wp
            )
        }
    }
}

class ReaderCropRepository(
    private val imageLoaderProvider: () -> ImageLoader
) {
    private val cacheLock = Any()
    private val rawCropCache = object : LinkedHashMap<String, PageCropMetrics>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PageCropMetrics>?): Boolean {
            return size > MAX_CACHED_PAGES
        }
    }
    private val decodePermits = Semaphore(2)

    fun peekCachedRaw(cacheKey: String): PageCropMetrics? {
        if (cacheKey.isEmpty()) return null
        return synchronized(cacheLock) {
            rawCropCache[cacheKey]
        }
    }

    fun clearCache() {
        synchronized(cacheLock) {
            rawCropCache.clear()
        }
    }

    suspend fun analyzePageSource(
        localFile: File?,
        diskCacheKey: String,
        cacheDir: File? = null
    ): PageCropMetrics {
        val canonicalKey = localFile?.absolutePath?.takeIf { it.isNotEmpty() } ?: diskCacheKey
        if (canonicalKey.isEmpty()) return PageCropMetrics.IDENTITY
        peekCachedRaw(canonicalKey)?.let { return it }

        return decodePermits.withPermit {
            peekCachedRaw(canonicalKey)?.let { return@withPermit it }
            val computed = withContext(Dispatchers.IO) {
                if (localFile != null && localFile.isFile && localFile.length() > 0L) {
                    analyzeImageFile(localFile)
                } else if (ArchivePageUri.isArchiveUri(diskCacheKey)) {
                    analyzeArchiveUriInMemory(diskCacheKey, cacheDir)
                } else if (diskCacheKey.isNotEmpty()) {
                    val snapshot = runCatching {
                        imageLoaderProvider().diskCache?.openSnapshot(diskCacheKey)
                    }.getOrNull()
                    if (snapshot != null) {
                        snapshot.use { snap ->
                            val cachedFile = snap.data.toFile()
                            if (cachedFile.isFile && cachedFile.length() > 0L) {
                                analyzeImageFile(cachedFile)
                            } else {
                                null
                            }
                        }
                    } else {
                        null
                    }
                } else {
                    null
                }
            } ?: return@withPermit PageCropMetrics.IDENTITY

            synchronized(cacheLock) {
                rawCropCache[canonicalKey] = computed
            }
            computed
        }
    }

    fun stabilizeForPage(
        pageIndex: Int,
        rawByPageIndex: Map<Int, PageCropMetrics>,
        stabilizeVertical: Boolean = true
    ): PageCropMetrics? {
        val raw = rawByPageIndex[pageIndex] ?: return null
        if (raw.isWideSpread || !raw.isCropped) return raw
        val windowWidths = FloatArray(5)
        val windowHeights = FloatArray(5)
        var count = 0
        for (idx in (pageIndex - 2)..(pageIndex + 2)) {
            val neighbor = rawByPageIndex[idx] ?: continue
            if (!neighbor.isWideSpread) {
                windowWidths[count] = neighbor.widthFrac
                windowHeights[count] = neighbor.heightFrac
                count++
            }
        }
        if (count < 3) return raw
        sortFloatPrefix(windowWidths, count)
        val medianWidth = windowWidths[count / 2]
        var stabilized = raw.withMinimumHorizontalSpan(medianWidth)
        if (stabilizeVertical) {
            sortFloatPrefix(windowHeights, count)
            val medianHeight = windowHeights[count / 2]
            stabilized = stabilized.withMinimumVerticalSpan(medianHeight)
        }
        return stabilized
    }

    private fun sortFloatPrefix(arr: FloatArray, count: Int) {
        for (i in 1 until count) {
            val v = arr[i]
            var j = i - 1
            while (j >= 0 && arr[j] > v) {
                arr[j + 1] = arr[j]
                j--
            }
            arr[j + 1] = v
        }
    }

    private suspend fun analyzeArchiveUriInMemory(
        archiveUri: String,
        cacheDir: File?
    ): PageCropMetrics? {
        val parsed = ArchivePageUri.parse(archiveUri) ?: return null
        return when (parsed) {
            is ParsedArchiveUri.ZipEntryRef -> {
                val archiveFile = File(parsed.filePath)
                if (!archiveFile.isFile) return null
                val (bytes, overLimit) = ArchiveDocumentEngine.readPooledZipEntry(
                    archiveFile = archiveFile,
                    entryName = parsed.entryName
                )
                if (bytes != null && bytes.isNotEmpty()) {
                    val proxy = decodeSoftwareProxyBytes(bytes, PROXY_TARGET_MAX_DIM) ?: return null
                    analyzeProxyBitmap(proxy)
                } else if (overLimit && cacheDir != null) {
                    val tempFile = ArchiveDocumentEngine.materializeTempPageFile(cacheDir, archiveUri)
                    if (tempFile != null && tempFile.isFile && tempFile.length() > 0L) {
                        analyzeImageFile(tempFile)
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            is ParsedArchiveUri.PdfPageRef -> {
                val pdfFile = File(parsed.filePath)
                if (!pdfFile.isFile) return null
                val proxy = ArchiveDocumentEngine.renderPdfPageBitmap(
                    pdfFile = pdfFile,
                    pageZeroBased = parsed.pageZeroBased,
                    maxWidthPx = PROXY_TARGET_MAX_DIM,
                    maxHeightPx = 384
                ) ?: return null
                analyzeProxyBitmap(proxy)
            }
        }
    }

    private fun analyzeImageFile(file: File): PageCropMetrics? {
        val proxy = decodeSoftwareProxy(file, PROXY_TARGET_MAX_DIM) ?: return null
        return analyzeProxyBitmap(proxy)
    }

    private fun analyzeProxyBitmap(proxy: Bitmap): PageCropMetrics {
        return try {
            val nativeArr = PascalEngine.analyzeBitmapCrop(proxy)
            if (nativeArr != null && nativeArr.size >= 8) {
                PageCropMetrics.fromNativeArray(nativeArr)
            } else {
                analyzeProxyJvmFallback(proxy)
            }
        } finally {
            if (!proxy.isRecycled) {
                proxy.recycle()
            }
        }
    }

    private fun decodeSoftwareProxyBytes(bytes: ByteArray, targetMaxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW < 8 || srcH < 8) return null
            var sample = 1
            while ((srcW / (sample * 2)) >= targetMaxDim || (srcH / (sample * 2)) >= targetMaxDim) {
                sample *= 2
            }
            while ((srcW / sample) > MAX_SAFE_PROXY_DIM || (srcH / sample) > MAX_SAFE_PROXY_DIM) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeSoftwareProxy(file: File, targetMaxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW < 8 || srcH < 8) return null
            var sample = 1
            while ((srcW / (sample * 2)) >= targetMaxDim || (srcH / (sample * 2)) >= targetMaxDim) {
                sample *= 2
            }
            while ((srcW / sample) > MAX_SAFE_PROXY_DIM || (srcH / sample) > MAX_SAFE_PROXY_DIM) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun analyzeProxyJvmFallback(proxy: Bitmap): PageCropMetrics {
        val w = proxy.width
        val h = proxy.height
        if (w < 8 || h < 8) return PageCropMetrics.IDENTITY
        val total = w * h
        val pixels = IntArray(total)
        proxy.getPixels(pixels, 0, w, 0, 0, w, h)

        val rPlane = IntArray(total)
        val gPlane = IntArray(total)
        val bPlane = IntArray(total)
        val luma = IntArray(total)
        for (i in 0 until total) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            var r = (c ushr 16) and 0xFF
            var g = (c ushr 8) and 0xFF
            var b = c and 0xFF
            if (a < 255) {
                val inv = 255 - a
                r = (r * a + 255 * inv) / 255
                g = (g * a + 255 * inv) / 255
                b = (b * a + 255 * inv) / 255
            }
            rPlane[i] = r
            gPlane[i] = g
            bPlane[i] = b
            luma[i] = (77 * r + 150 * g + 29 * b) shr 8
        }

        fun rowSpanMeanLuma(y: Int, spanL: Int, spanR: Int): Int {
            val count = spanR - spanL + 1
            if (count <= 0) return 0
            val rowOff = y * w
            var sum = 0L
            for (x in spanL..spanR) sum += luma[rowOff + x]
            return (sum / count.toLong()).toInt()
        }

        fun colSpanMeanLuma(x: Int, spanT: Int, spanB: Int): Int {
            val count = spanB - spanT + 1
            if (count <= 0) return 0
            var sum = 0L
            for (y in spanT..spanB) sum += luma[y * w + x]
            return (sum / count.toLong()).toInt()
        }

        fun countWindowHits(hitsArr: IntArray, startIdx: Int, stepDir: Int, boundIdx: Int, minHits: Int): Int {
            var passed = 0
            for (k in 0..2) {
                val idx = startIdx + k * stepDir
                if ((stepDir > 0 && idx > boundIdx) || (stepDir < 0 && idx < boundIdx)) break
                if (hitsArr[idx] >= minHits) passed++
            }
            return passed
        }

        var maxRimX = ((w * 4) / 100).coerceIn(4, 18)
        if (maxRimX > w / 8) maxRimX = w / 8
        var maxRimY = ((h * 4) / 100).coerceIn(4, 18)
        if (maxRimY > h / 8) maxRimY = h / 8

        var spanL = maxRimX
        var spanR = w - 1 - maxRimX
        if (spanR <= spanL) {
            spanL = 0
            spanR = w - 1
        }
        var spanT = maxRimY
        var spanB = h - 1 - maxRimY
        if (spanB <= spanT) {
            spanT = 0
            spanB = h - 1
        }

        var peelT = 0
        run {
            val edgeLuma = rowSpanMeanLuma(0, spanL, spanR)
            if (edgeLuma <= 145) {
                var rimSum = edgeLuma
                for (k in 1..maxRimY) {
                    val cand = rowSpanMeanLuma(k, spanL, spanR)
                    if (cand >= edgeLuma + 85 && cand >= 175) {
                        val probeEnd = min(k + 2, h - 1)
                        var intSum = 0
                        var probeCount = 0
                        var probeOk = true
                        for (p in k..probeEnd) {
                            val lv = rowSpanMeanLuma(p, spanL, spanR)
                            if (lv < 165) probeOk = false
                            intSum += lv
                            probeCount++
                        }
                        if (probeOk && probeCount > 0) {
                            val intMean = intSum / probeCount
                            val rimMean = rimSum / k
                            if (intMean >= rimMean + 85 && intMean >= 175 && rimMean <= 145) {
                                peelT = k
                            }
                        }
                        break
                    }
                    rimSum += cand
                }
            }
        }

        var peelB = 0
        run {
            val edgeLuma = rowSpanMeanLuma(h - 1, spanL, spanR)
            if (edgeLuma <= 145) {
                var rimSum = edgeLuma
                for (k in 1..maxRimY) {
                    val cand = rowSpanMeanLuma(h - 1 - k, spanL, spanR)
                    if (cand >= edgeLuma + 85 && cand >= 175) {
                        val probeEnd = max(0, h - 1 - k - 2)
                        var intSum = 0
                        var probeCount = 0
                        var probeOk = true
                        for (p in (h - 1 - k) downTo probeEnd) {
                            val lv = rowSpanMeanLuma(p, spanL, spanR)
                            if (lv < 165) probeOk = false
                            intSum += lv
                            probeCount++
                        }
                        if (probeOk && probeCount > 0) {
                            val intMean = intSum / probeCount
                            val rimMean = rimSum / k
                            if (intMean >= rimMean + 85 && intMean >= 175 && rimMean <= 145) {
                                peelB = k
                            }
                        }
                        break
                    }
                    rimSum += cand
                }
            }
        }

        var peelL = 0
        run {
            val edgeLuma = colSpanMeanLuma(0, spanT, spanB)
            if (edgeLuma <= 145) {
                var rimSum = edgeLuma
                for (k in 1..maxRimX) {
                    val cand = colSpanMeanLuma(k, spanT, spanB)
                    if (cand >= edgeLuma + 85 && cand >= 175) {
                        val probeEnd = min(k + 2, w - 1)
                        var intSum = 0
                        var probeCount = 0
                        var probeOk = true
                        for (p in k..probeEnd) {
                            val lv = colSpanMeanLuma(p, spanT, spanB)
                            if (lv < 165) probeOk = false
                            intSum += lv
                            probeCount++
                        }
                        if (probeOk && probeCount > 0) {
                            val intMean = intSum / probeCount
                            val rimMean = rimSum / k
                            if (intMean >= rimMean + 85 && intMean >= 175 && rimMean <= 145) {
                                peelL = k
                            }
                        }
                        break
                    }
                    rimSum += cand
                }
            }
        }

        var peelR = 0
        run {
            val edgeLuma = colSpanMeanLuma(w - 1, spanT, spanB)
            if (edgeLuma <= 145) {
                var rimSum = edgeLuma
                for (k in 1..maxRimX) {
                    val cand = colSpanMeanLuma(w - 1 - k, spanT, spanB)
                    if (cand >= edgeLuma + 85 && cand >= 175) {
                        val probeEnd = max(0, w - 1 - k - 2)
                        var intSum = 0
                        var probeCount = 0
                        var probeOk = true
                        for (p in (w - 1 - k) downTo probeEnd) {
                            val lv = colSpanMeanLuma(p, spanT, spanB)
                            if (lv < 165) probeOk = false
                            intSum += lv
                            probeCount++
                        }
                        if (probeOk && probeCount > 0) {
                            val intMean = intSum / probeCount
                            val rimMean = rimSum / k
                            if (intMean >= rimMean + 85 && intMean >= 175 && rimMean <= 145) {
                                peelR = k
                            }
                        }
                        break
                    }
                    rimSum += cand
                }
            }
        }

        var scanL = peelL
        var scanR = w - 1 - peelR
        var scanT = peelT
        var scanB = h - 1 - peelB
        if (scanR - scanL + 1 < 16 || scanB - scanT + 1 < 16) {
            peelL = 0
            peelR = 0
            peelT = 0
            peelB = 0
            scanL = 0
            scanR = w - 1
            scanT = 0
            scanB = h - 1
        }
        val scanW = scanR - scanL + 1
        val scanH = scanB - scanT + 1

        val histR = IntArray(256)
        val histG = IntArray(256)
        val histB = IntArray(256)
        var borderSamples = 0
        for (y in scanT..scanB) {
            val rowOff = y * w
            if (y < scanT + 2 || y > scanB - 2) {
                for (x in scanL..scanR) {
                    val idx = rowOff + x
                    histR[rPlane[idx]]++
                    histG[gPlane[idx]]++
                    histB[bPlane[idx]]++
                    borderSamples++
                }
            } else {
                for (x in scanL..(scanL + 1)) {
                    val idx = rowOff + x
                    histR[rPlane[idx]]++
                    histG[gPlane[idx]]++
                    histB[bPlane[idx]]++
                    borderSamples++
                }
                for (x in (scanR - 1)..scanR) {
                    val idx = rowOff + x
                    histR[rPlane[idx]]++
                    histG[gPlane[idx]]++
                    histB[bPlane[idx]]++
                    borderSamples++
                }
            }
        }
        fun histMedian(hist: IntArray, totalCount: Int): Int {
            if (totalCount <= 0) return 255
            val target = (totalCount + 1) ushr 1
            var acc = 0
            for (i in 0..255) {
                acc += hist[i]
                if (acc >= target) return i
            }
            return 255
        }
        val bgR = histMedian(histR, borderSamples)
        val bgG = histMedian(histG, borderSamples)
        val bgB = histMedian(histB, borderSamples)
        val bgLuma = (77 * bgR + 150 * bgG + 29 * bgB) shr 8
        val bgArgb = (0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB

        val grad = IntArray(total)
        val noiseHist = IntArray(65)
        var noiseSamples = 0
        for (y in scanT..scanB) {
            val rowOff = y * w
            for (x in scanL..scanR) {
                val cur = luma[rowOff + x]
                val gx = if (x < scanR) abs(cur - luma[rowOff + x + 1]) else 0
                val gy = if (y < scanB) abs(cur - luma[(y + 1) * w + x]) else 0
                val gVal = gx + gy
                grad[rowOff + x] = min(255, gVal)
                if ((y < scanT + 2 || y > scanB - 2 || x < scanL + 2 || x > scanR - 2) &&
                    x < scanR && y < scanB
                ) {
                    noiseHist[gVal.coerceIn(0, 64)]++
                    noiseSamples++
                }
            }
        }
        val targetRank = ((noiseSamples.toLong() * 90L) / 100L).toInt().coerceAtLeast(1)
        var acc = 0
        var noiseP90 = 4
        for (i in 0..64) {
            acc += noiseHist[i]
            if (acc >= targetRank) {
                noiseP90 = i
                break
            }
        }
        val gradThresh = (noiseP90 * 2 + 5).coerceIn(11, 24)
        val lumaDiffThresh = (noiseP90 * 2 + 12).coerceIn(16, 34)

        val fg = BooleanArray(total)
        for (y in (scanT + 1) until scanB) {
            val rowOff = y * w
            for (x in (scanL + 1) until scanR) {
                val idx = rowOff + x
                if (grad[idx] >= gradThresh) {
                    var votes = 0
                    for (ny in (y - 1)..(y + 1)) {
                        val nRow = ny * w
                        for (nx in (x - 1)..(x + 1)) {
                            if (grad[nRow + nx] >= gradThresh) votes++
                        }
                    }
                    if (votes >= 4) {
                        fg[idx] = true
                        continue
                    }
                }
                if (abs(luma[idx] - bgLuma) >= lumaDiffThresh) {
                    var votes = 0
                    for (ny in (y - 1)..(y + 1)) {
                        val nRow = ny * w
                        for (nx in (x - 1)..(x + 1)) {
                            if (abs(luma[nRow + nx] - bgLuma) >= lumaDiffThresh) votes++
                        }
                    }
                    if (votes >= 5) {
                        fg[idx] = true
                    }
                }
            }
        }

        val minRowHits = max(5, (scanW * 20) / 1000)
        val strongRowHits = max(10, (scanW * 45) / 1000)
        val minColHits = max(5, (scanH * 20) / 1000)
        val strongColHits = max(10, (scanH * 45) / 1000)

        val rowHits = IntArray(h)
        for (y in scanT..scanB) {
            var hits = 0
            val rOff = y * w
            for (x in scanL..scanR) if (fg[rOff + x]) hits++
            rowHits[y] = hits
        }

        var topY = scanT
        var foundTop = false
        for (y in scanT..scanB) {
            if (rowHits[y] >= strongRowHits ||
                (rowHits[y] >= minRowHits && countWindowHits(rowHits, y, 1, scanB, minRowHits) >= 2)
            ) {
                topY = y
                foundTop = true
                break
            }
        }
        var bottomY = scanB
        var foundBottom = false
        if (foundTop) {
            for (y in scanB downTo topY) {
                if (rowHits[y] >= strongRowHits ||
                    (rowHits[y] >= minRowHits && countWindowHits(rowHits, y, -1, topY, minRowHits) >= 2)
                ) {
                    bottomY = y
                    foundBottom = true
                    break
                }
            }
        }
        var leftX = scanL
        var foundLeft = false
        var rightX = scanR
        var foundRight = false
        if (foundTop && foundBottom && bottomY > topY) {
            val colHits = IntArray(w)
            for (x in scanL..scanR) {
                var hits = 0
                for (y in topY..bottomY) if (fg[y * w + x]) hits++
                colHits[x] = hits
            }
            for (x in scanL..scanR) {
                if (colHits[x] >= strongColHits ||
                    (colHits[x] >= minColHits && countWindowHits(colHits, x, 1, scanR, minColHits) >= 2)
                ) {
                    leftX = x
                    foundLeft = true
                    break
                }
            }
            if (foundLeft) {
                for (x in scanR downTo leftX) {
                    if (colHits[x] >= strongColHits ||
                        (colHits[x] >= minColHits && countWindowHits(colHits, x, -1, leftX, minColHits) >= 2)
                    ) {
                        rightX = x
                        foundRight = true
                        break
                    }
                }
            }
        }

        if (!foundLeft || !foundRight || rightX <= leftX || bottomY <= topY) {
            leftX = scanL
            topY = scanT
            rightX = scanR + 1
            bottomY = scanB + 1
        } else {
            val padX = max(1, (w * 12 + 500) / 1000)
            val padY = max(1, (h * 12 + 500) / 1000)
            leftX = (leftX - padX).coerceIn(scanL, scanR)
            topY = (topY - padY).coerceIn(scanT, scanB)
            rightX = (rightX + 1 + padX).coerceIn(leftX + 1, scanR + 1)
            bottomY = (bottomY + 1 + padY).coerceIn(topY + 1, scanB + 1)

            val maxTrimX = (w * 22) / 100
            val maxTrimY = (h * 20) / 100
            if (leftX > maxTrimX) leftX = maxTrimX
            if (rightX < w - maxTrimX) rightX = w - maxTrimX
            if (topY > maxTrimY) topY = maxTrimY
            if (bottomY < h - maxTrimY) bottomY = h - maxTrimY

            val minArea = (total * 60) / 100
            while ((rightX - leftX) * (bottomY - topY) < minArea &&
                (leftX > scanL || topY > scanT || rightX < scanR + 1 || bottomY < scanB + 1)
            ) {
                leftX = (leftX - 2).coerceAtLeast(scanL)
                rightX = (rightX + 2).coerceAtMost(scanR + 1)
                topY = (topY - 2).coerceAtLeast(scanT)
                bottomY = (bottomY + 2).coerceAtMost(scanB + 1)
            }
        }

        if (peelL == 0 && peelR == 0 && leftX <= 1 && rightX >= w - 1) {
            leftX = 0
            rightX = w
        }
        if (peelT == 0 && peelB == 0 && topY <= 1 && bottomY >= h - 1) {
            topY = 0
            bottomY = h
        }

        val retainedPct = ((((rightX - leftX) * (bottomY - topY)) * 100) / total).coerceIn(1, 100)
        val cropped = leftX > 0 || topY > 0 || rightX < w || bottomY < h

        val isWide = w * 100 >= h * 115
        val leftMargin10k = (leftX * 10000) / w
        val rightMargin10k = ((w - rightX) * 10000) / w
        val asymmetric = abs(leftMargin10k - rightMargin10k) >= 350

        val interiorHist = IntArray(256)
        val cropW = (rightX - leftX).coerceAtLeast(1)
        val cropH = (bottomY - topY).coerceAtLeast(1)
        val insetX = max(4, cropW / 20)
        val insetY = max(4, cropH / 20)
        val inL = if (rightX - insetX > leftX + insetX) leftX + insetX else leftX
        val inR = if (rightX - insetX > leftX + insetX) rightX - insetX else rightX
        val inT = if (bottomY - insetY > topY + insetY) topY + insetY else topY
        val inB = if (bottomY - insetY > topY + insetY) bottomY - insetY else bottomY
        var interiorSamples = 0
        for (y in inT until inB) {
            val rowOff = y * w
            for (x in inL until inR) {
                interiorHist[luma[rowOff + x].coerceIn(0, 255)]++
                interiorSamples++
            }
        }
        var blackPoint = 0
        var whitePoint = 255
        if (interiorSamples > 0) {
            val rankLo = ((interiorSamples.toLong() * 4L) / 1000L).toInt().coerceAtLeast(1)
            val rankHi = ((interiorSamples.toLong() * 98L) / 100L).toInt().coerceAtLeast(1)
            var accLo = 0
            for (v in 0..255) {
                accLo += interiorHist[v]
                if (accLo >= rankLo) {
                    blackPoint = v
                    break
                }
            }
            var accHi = 0
            for (v in 0..255) {
                accHi += interiorHist[v]
                if (accHi >= rankHi) {
                    whitePoint = v
                    break
                }
            }
            if (whitePoint < blackPoint) whitePoint = blackPoint
        }

        var gutterXFrac = 0.5f
        var cleanGutter = false
        if (isWide && w >= 6) {
            val colEnergy = IntArray(w)
            var meanSum = 0L
            for (x in 0 until w) {
                var sum = 0
                for (y in topY until bottomY) {
                    val idx = y * w + x
                    sum += grad[idx] + (abs(luma[idx] - bgLuma) shr 2)
                }
                colEnergy[x] = sum
                meanSum += sum.toLong()
            }
            val meanColEnergy = meanSum / w.toLong()
            val smooth = IntArray(w)
            for (x in 2..(w - 3)) {
                smooth[x] = (
                    colEnergy[x - 2] + 2 * colEnergy[x - 1] + 3 * colEnergy[x] +
                        2 * colEnergy[x + 1] + colEnergy[x + 2]
                    ) / 9
            }
            val bandStart = ((w * 44) / 100).coerceIn(2, w - 3)
            val bandEnd = ((w * 56) / 100).coerceIn(bandStart, w - 3)
            val centerX = w / 2
            var bestX = centerX
            var bestEnergy = Long.MAX_VALUE
            for (x in bandStart..bandEnd) {
                val candEnergy = smooth[x].toLong() + abs(x - centerX).toLong() * 2L
                if (candEnergy < bestEnergy) {
                    bestEnergy = candEnergy
                    bestX = x
                }
            }
            gutterXFrac = (((bestX * 10000) / w).coerceIn(4400, 5600)) / 10000f
            cleanGutter = meanColEnergy > 0L && smooth[bestX].toLong() * 100L < meanColEnergy * 38L
        }

        return PageCropMetrics(
            leftFrac = leftX.toFloat() / w.toFloat(),
            topFrac = topY.toFloat() / h.toFloat(),
            rightFrac = rightX.toFloat() / w.toFloat(),
            bottomFrac = bottomY.toFloat() / h.toFloat(),
            gutterXFrac = gutterXFrac,
            bgArgb = bgArgb,
            isWideSpread = isWide,
            hasCleanGutter = cleanGutter,
            hasAsymmetricPadding = asymmetric,
            isCropped = cropped,
            retainedAreaPercent = retainedPct,
            blackPoint = blackPoint,
            whitePoint = whitePoint
        )
    }

    companion object {
        private const val MAX_CACHED_PAGES = 512
        private const val PROXY_TARGET_MAX_DIM = 256
        private const val MAX_SAFE_PROXY_DIM = 512
    }
}
