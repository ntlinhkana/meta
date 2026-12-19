package com.kana.meta.ui

import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.data.prefs.DailyReadingBucket
import com.kana.meta.data.prefs.ReadingAnalyticsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Milestone7InsightsMotionReaderTest {

    @Test
    fun autoWebtoonDetectionHandlesTallStripsWithoutMutatingStandardPages() {
        val tallStrip = List(8) { idx ->
            Page(index = idx, imageUrl = "https://example.com/$idx.jpg", width = 800, height = 2400)
        }
        val standardManga = List(8) { idx ->
            Page(index = idx, imageUrl = "https://example.com/$idx.jpg", width = 1200, height = 1700)
        }
        assertTrue(ReaderVisualPolicy.shouldAutoDetectWebtoon(tallStrip))
        assertFalse(ReaderVisualPolicy.shouldAutoDetectWebtoon(standardManga))
    }

    @Test
    fun insightsBucketsAndDurationFormattingStayConsistent() {
        val bucket = DailyReadingBucket(
            dateIso = "2026-12-19",
            shortLabel = "19",
            activeSeconds = 3720L,
            pagesTurned = 48,
            sessionsCount = 2
        )
        assertEquals(48, bucket.pagesTurned)
        assertEquals("1h 2m", ReadingAnalyticsStore.formatDurationShort(bucket.activeSeconds))
    }
}
