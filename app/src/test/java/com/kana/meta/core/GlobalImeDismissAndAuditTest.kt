package com.kana.meta.core

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.kana.meta.ui.components.FocusedTextFieldBoundsRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlobalImeDismissAndAuditTest {

    private fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/java/com/kana/meta/ui"),
            File("app/src/main/java/com/kana/meta/ui")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Unable to locate UI source folder from ${File(".").absolutePath}")
    }

    @Test
    fun focusedTextFieldBoundsRegistryTracksFocusAndHitTestsAccurately() {
        val registry = FocusedTextFieldBoundsRegistry()
        val tokenA = Any()
        val tokenB = Any()

        assertFalse(registry.hasFocusedField())
        registry.update(tokenA, focused = true, boundsInRoot = Rect(40f, 100f, 400f, 160f))
        assertTrue(registry.hasFocusedField())
        assertTrue(registry.containsPoint(Offset(120f, 130f)))
        assertTrue(registry.containsPoint(Offset(35f, 130f), tolerancePx = 8f))
        assertFalse(registry.containsPoint(Offset(200f, 500f), tolerancePx = 8f))

        registry.update(tokenB, focused = true, boundsInRoot = Rect(40f, 220f, 400f, 280f))
        registry.update(tokenA, focused = false, boundsInRoot = null)
        assertTrue(registry.hasFocusedField())
        assertFalse(registry.containsPoint(Offset(120f, 130f)))
        assertTrue(registry.containsPoint(Offset(120f, 250f)))

        registry.update(tokenB, focused = false, boundsInRoot = null)
        assertFalse(registry.hasFocusedField())
    }

    @Test
    fun everyTextFieldInUiLayerRegistersFocusedBounds() {
        val uiDir = resolveUiDir()
        val files = uiDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        var totalTextFields = 0
        val missing = mutableListOf<String>()
        val callPattern = Regex("""\b(?:OutlinedTextField|BasicTextField|TextField)\s*\(""")

        for (file in files) {
            val content = file.readText()
            val matches = callPattern.findAll(content).toList()
            for (m in matches) {
                totalTextFields += 1
                var depth = 0
                var endIdx = m.range.last
                while (endIdx < content.length) {
                    val ch = content[endIdx]
                    if (ch == '(') depth += 1
                    else if (ch == ')') {
                        depth -= 1
                        if (depth == 0) break
                    }
                    endIdx += 1
                }
                val snippet = content.substring(m.range.first, minOf(content.length, endIdx + 1))
                if (!snippet.contains("registerFocusedTextFieldBounds()")) {
                    val lineNum = content.substring(0, m.range.first).count { it == '\n' } + 1
                    missing.add("${file.name}:$lineNum")
                }
            }
        }

        assertEquals(16, totalTextFields)
        assertTrue("TextFields missing registerFocusedTextFieldBounds(): $missing", missing.isEmpty())
    }

    @Test
    fun textBearingModalSheetsWrapContentInGlobalImeDismissHost() {
        val uiDir = resolveUiDir()
        val files = uiDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        val modalPattern = Regex("""ModalBottomSheet\s*\(""")
        val textFieldPattern = Regex("""\b(?:OutlinedTextField|BasicTextField|TextField)\s*\(""")
        var textBearingSheets = 0
        for (file in files) {
            val content = file.readText()
            val matches = modalPattern.findAll(content).toList()
            for (i in matches.indices) {
                val start = matches[i].range.first
                val end = if (i + 1 < matches.size) matches[i + 1].range.first else content.length
                val block = content.substring(start, end)
                if (textFieldPattern.containsMatchIn(block)) {
                    textBearingSheets += 1
                    assertTrue(
                        "Text-bearing ModalBottomSheet in ${file.name} at offset $start must wrap body in GlobalImeDismissHost",
                        block.contains("GlobalImeDismissHost")
                    )
                }
            }
        }
        assertEquals(3, textBearingSheets)
    }

    @Test
    fun bookPageTurnStageAvoidsDualGridAnimatedContentAndRelatedStripDisablesSharedCover() {
        val uiDir = resolveUiDir()
        val bookFile = File(uiDir, "components/BookLoadingIndicator.kt").readText()
        assertTrue(bookFile.contains("fun BookPageTurnStage("))
        assertFalse(
            "BookLoadingIndicator must not wrap grids in dual-grid AnimatedContent",
            bookFile.contains("AnimatedContent(")
        )

        val detailFile = File(uiDir, "screens/gallery/GalleryDetailScreen.kt").readText()
        val relatedIdx = detailFile.indexOf("key = { \"rel_\${it.id}\" }")
        assertTrue("Related carousel block not found", relatedIdx > 0)
        val relatedSnippet = detailFile.substring(relatedIdx, minOf(detailFile.length, relatedIdx + 420))
        assertTrue(
            "Related carousel cards must set enableSharedCover = false",
            relatedSnippet.contains("enableSharedCover = false")
        )
    }

    @Test
    fun zeroAiSlopGradientsRemainOnButtonsFabsChipsCtasOrWaveOverlay() {
        val uiDir = resolveUiDir()
        val files = uiDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        val offenders = mutableListOf<String>()
        val pat = Regex("""\b(?:monetGradientBrush|Brush\.(?:linearGradient|horizontalGradient|verticalGradient|radialGradient))\b""")

        for (file in files) {
            val lines = file.readLines()
            lines.forEachIndexed { idx, line ->
                if (pat.containsMatchIn(line)) {
                    val allowedShimmer = file.name == "FluentMotionComponents.kt"
                    val allowedHueSpectrum = file.name == "FluentModalSheets.kt" && line.contains("horizontalGradient")
                    if (!allowedShimmer && !allowedHueSpectrum) {
                        offenders.add("${file.name}:${idx + 1}: ${line.trim()}")
                    }
                }
            }
        }
        assertTrue("Unexpected UI gradients found: $offenders", offenders.isEmpty())
    }
}
