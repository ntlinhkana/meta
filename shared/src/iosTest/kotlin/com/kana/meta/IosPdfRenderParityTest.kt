package com.kana.meta

import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPdfEngine
import com.kana.meta.platform.PlatformTime
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import okio.FileSystem
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGPDFContextBeginPage
import platform.CoreGraphics.CGPDFContextClose
import platform.CoreGraphics.CGPDFContextCreateWithURL
import platform.CoreGraphics.CGPDFContextEndPage
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectMake
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSURL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class IosPdfRenderParityTest {

    @Test
    fun cgPdfRendersTopRedBottomBlueUprightAndRegionMatches() {
        val fs = FileSystem.SYSTEM
        val root = PlatformPaths.cacheDir / "ios_pdf_parity_${PlatformTime.currentTimeMillis()}"
        fs.createDirectories(root)
        val pdfPath = root / "top_red_bottom_blue.pdf"
        try {
            val created = writeTestPdf(pdfPath.toString())
            assertTrue(created, "Failed creating CoreGraphics test PDF")

            val probe = PlatformPdfEngine.probeDocument(pdfPath)
            assertNotNull(probe)
            assertEquals(1, probe.pageCount)
            assertEquals(200, probe.widths[0])
            assertEquals(400, probe.heights[0])

            val rotatedPdf = root / "rotated_90.pdf"
            PlatformFs.atomicWriteBytes(rotatedPdf, buildRotatedLandscapePdfBytes())
            val rotProbe = PlatformPdfEngine.probeDocument(rotatedPdf)
            assertNotNull(rotProbe)
            assertEquals(1, rotProbe.pageCount)
            assertEquals(400, rotProbe.widths[0])
            assertEquals(200, rotProbe.heights[0])
            val rotFrame = PlatformPdfEngine.renderPageRgba(rotatedPdf, 0, 400, 200)
            assertNotNull(rotFrame)
            assertEquals(400, rotFrame.width)
            assertEquals(200, rotFrame.height)

            val frame = PlatformPdfEngine.renderPageRgba(pdfPath, 0, 200, 400)
            assertNotNull(frame)
            assertEquals(200, frame.width)
            assertEquals(400, frame.height)

            val topPixelIdx = ((frame.height / 4) * frame.width + (frame.width / 2)) * 4
            val topR = frame.rgbaBytes[topPixelIdx].toInt() and 0xFF
            val topB = frame.rgbaBytes[topPixelIdx + 2].toInt() and 0xFF
            assertTrue(topR > 200 && topB < 50, "Expected top pixel RED, got R=$topR B=$topB")

            val botPixelIdx = ((frame.height * 3 / 4) * frame.width + (frame.width / 2)) * 4
            val botR = frame.rgbaBytes[botPixelIdx].toInt() and 0xFF
            val botB = frame.rgbaBytes[botPixelIdx + 2].toInt() and 0xFF
            assertTrue(botB > 200 && botR < 50, "Expected bottom pixel BLUE, got R=$botR B=$botB")

            val topRegion = PlatformPdfEngine.renderPageRegionRgba(
                pdfPath = pdfPath,
                pageZeroBased = 0,
                srcLeft = 0f,
                srcTop = 0f,
                srcRight = 1f,
                srcBottom = 0.45f,
                outWidthPx = 120,
                outHeightPx = 120
            )
            assertNotNull(topRegion)
            val trIdx = ((topRegion.height / 2) * topRegion.width + (topRegion.width / 2)) * 4
            val trR = topRegion.rgbaBytes[trIdx].toInt() and 0xFF
            val trB = topRegion.rgbaBytes[trIdx + 2].toInt() and 0xFF
            assertTrue(trR > 200 && trB < 50, "Expected top region RED, got R=$trR B=$trB")

            val botRegion = PlatformPdfEngine.renderPageRegionRgba(
                pdfPath = pdfPath,
                pageZeroBased = 0,
                srcLeft = 0f,
                srcTop = 0.55f,
                srcRight = 1f,
                srcBottom = 1f,
                outWidthPx = 120,
                outHeightPx = 120
            )
            assertNotNull(botRegion)
            val brIdx = ((botRegion.height / 2) * botRegion.width + (botRegion.width / 2)) * 4
            val brR = botRegion.rgbaBytes[brIdx].toInt() and 0xFF
            val brB = botRegion.rgbaBytes[brIdx + 2].toInt() and 0xFF
            assertTrue(brB > 200 && brR < 50, "Expected bottom region BLUE, got R=$brR B=$brB")

            val coilImage = PlatformPdfEngine.renderPageAsCoilImage(pdfPath, 0, 200, 400)
            assertNotNull(coilImage)
            assertTrue(coilImage.width > 0 && coilImage.height > 0)
        } finally {
            PlatformPdfEngine.closeAllSessions()
            PlatformFs.deleteRecursively(root)
        }
    }

    private fun writeTestPdf(pathStr: String): Boolean {
        val nsUrl = NSURL.fileURLWithPath(pathStr)
        val cfUrl = CFBridgingRetain(nsUrl) ?: return false
        return try {
            memScoped {
                val box1 = alloc<CGRect>()
                box1.origin.x = 0.0
                box1.origin.y = 0.0
                box1.size.width = 200.0
                box1.size.height = 400.0
                val ctx = CGPDFContextCreateWithURL(
                    url = cfUrl as platform.CoreFoundation.CFURLRef,
                    mediaBox = box1.ptr,
                    auxiliaryInfo = null
                ) ?: return false
                try {
                    CGPDFContextBeginPage(ctx, null)
                    CGContextSetRGBFillColor(ctx, 1.0, 0.0, 0.0, 1.0)
                    CGContextFillRect(ctx, CGRectMake(0.0, 200.0, 200.0, 200.0))
                    CGContextSetRGBFillColor(ctx, 0.0, 0.0, 1.0, 1.0)
                    CGContextFillRect(ctx, CGRectMake(0.0, 0.0, 200.0, 200.0))
                    CGPDFContextEndPage(ctx)

                    CGPDFContextClose(ctx)
                } finally {
                    CGContextRelease(ctx)
                }
                true
            }
        } finally {
            CFRelease(cfUrl)
        }
    }

    private fun buildRotatedLandscapePdfBytes(): ByteArray {
        val sb = StringBuilder()
        sb.append("%PDF-1.4\n")
        val offsets = ArrayList<Int>()
        fun addObj(body: String) {
            offsets.add(sb.length)
            sb.append("${offsets.size} 0 obj\n$body\nendobj\n")
        }
        addObj("<< /Type /Catalog /Pages 2 0 R >>")
        addObj("<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
        addObj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 400] /Rotate 90 /Resources << >> /Contents 4 0 R >>")
        val stream = "0 1 0 rg 0 0 200 400 re f"
        addObj("<< /Length ${stream.length} >>\nstream\n$stream\nendstream")
        val xrefOffset = sb.length
        sb.append("xref\n0 ${offsets.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        for (off in offsets) {
            sb.append("${off.toString().padStart(10, '0')} 00000 n \n")
        }
        sb.append("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        return sb.toString().encodeToByteArray()
    }
}
