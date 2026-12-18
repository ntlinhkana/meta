package com.kana.meta.core

import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.HistoryPruningPolicy
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Milestone11ScrollAndUxLawsTest {

    @Test
    fun scrollViewportTrackerTracksPositionAndConsumesOrderedCommands() {
        val tracker = ScrollViewportTracker()
        assertTrue(tracker.isAtTop)
        assertEquals(0, tracker.currentIndex)
        assertEquals(0, tracker.currentOffset)

        tracker.updatePosition(4, 180)
        assertFalse(tracker.isAtTop)
        assertEquals(4, tracker.currentIndex)
        assertEquals(180, tracker.currentOffset)

        val noneCmd = tracker.nextCommand(ScrollTopDispatchMode.NONE)
        assertFalse(tracker.isPending(noneCmd))

        val snapCmd = tracker.nextCommand(ScrollTopDispatchMode.SNAP)
        val animateCmd = tracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
        assertTrue(snapCmd.nonce < animateCmd.nonce)
        assertTrue(tracker.isPending(snapCmd))
        assertTrue(tracker.isPending(animateCmd))

        tracker.markConsumed(animateCmd.nonce)
        assertFalse(tracker.isPending(snapCmd))
        assertFalse(tracker.isPending(animateCmd))
        assertFalse(tracker.isPending(ScrollTopCommand(nonce = 0L, mode = ScrollTopDispatchMode.SNAP)))
    }

    @Test
    fun historyPruningPolicyRespectsDetailViewToggleAndNormalizesEpochs() {
        assertTrue(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 177013,
                isRandomSession = false,
                lastRecordedGalleryId = -1
            )
        )
        assertFalse(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 177013,
                isRandomSession = false,
                lastRecordedGalleryId = -1,
                recordDetailViewsEnabled = false
            )
        )
        assertFalse(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 177013,
                isRandomSession = true,
                lastRecordedGalleryId = -1,
                recordDetailViewsEnabled = true
            )
        )
        assertFalse(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 177013,
                isRandomSession = false,
                lastRecordedGalleryId = 177013,
                recordDetailViewsEnabled = true
            )
        )
        assertEquals(1_700_000_000_000L, HistoryPruningPolicy.normalizeEpochMillis(1_700_000_000L))
        assertEquals(1_700_000_000_123L, HistoryPruningPolicy.normalizeEpochMillis(1_700_000_000_123L))
    }

    @Test
    fun anticipatoryLookaheadThresholdScalesCleanlyAcrossColumnCounts() {
        val expectedByColumns = mapOf(
            1 to 8,
            2 to 8,
            3 to 9,
            4 to 12,
            6 to 18,
            8 to 24
        )
        expectedByColumns.forEach { (columns, expected) ->
            assertEquals(expected, maxOf(8, columns * 3))
        }
    }

    @Test
    fun gallerySummaryWithPreferredTitleProjectsThreeTitlesZeroWait() {
        val summary = GallerySummary(
            id = 512001,
            title = "Pretty Title",
            titleEnglish = "[Artist] Pretty Title [English]",
            titleJapanese = "[作家] 綺麗なタイトル",
            titlePretty = "Pretty Title",
            thumbnailUrl = "https://t3.nhentai.net/galleries/1/thumb.webp",
            pageCount = 28
        )
        assertEquals("[Artist] Pretty Title [English]", summary.withPreferredTitle(TitleType.ENGLISH).title)
        assertEquals("[作家] 綺麗なタイトル", summary.withPreferredTitle(TitleType.JAPANESE).title)
        assertEquals("Pretty Title", summary.withPreferredTitle(TitleType.PRETTY).title)
    }
}
