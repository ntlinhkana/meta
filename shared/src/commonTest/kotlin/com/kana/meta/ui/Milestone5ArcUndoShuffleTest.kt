package com.kana.meta.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.platform.PlatformFs
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.LucianUndoController
import com.kana.meta.ui.components.RandomRollCandidate
import com.kana.meta.ui.components.RandomShuffleOverlayPhase
import com.kana.meta.ui.components.UndoPauseReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone5ArcUndoShuffleTest {

    @Test
    fun flyingArcControllerEnforcesCapAndTracksImpactCounts() {
        val controller = LucianFlyingArcController()
        controller.registerTarget(FlyingArcTargetKind.FAVORITE_ADD, Offset(120f, 800f))
        assertEquals(Offset(120f, 800f), controller.targetCenterOrNull(FlyingArcTargetKind.FAVORITE_ADD))

        repeat(LucianFlyingArcController.MAX_CONCURRENT_ARCS + 2) { idx ->
            controller.launchArc(
                sourceRectInRoot = Rect(0f, 0f, 100f, 140f),
                coverModel = "https://example.com/$idx.jpg",
                isMasked = idx == 0,
                targetKind = FlyingArcTargetKind.FAVORITE_REMOVE
            )
        }
        assertEquals(LucianFlyingArcController.MAX_CONCURRENT_ARCS, controller.activeArcs.size)
        assertEquals(2, controller.hitNonceFor(FlyingArcTargetKind.FAVORITE_REMOVE))
        assertEquals(2, controller.sessionHitCountFor(FlyingArcTargetKind.FAVORITE_REMOVE))

        val first = controller.activeArcs.first()
        controller.completeArc(first)
        assertEquals(3, controller.hitNonceFor(FlyingArcTargetKind.FAVORITE_REMOVE))
        controller.resetSessionCount(FlyingArcTargetKind.FAVORITE_REMOVE)
        assertEquals(0, controller.sessionHitCountFor(FlyingArcTargetKind.FAVORITE_REMOVE))
    }

    @Test
    fun undoControllerSupportsPauseUndoAndReplaceCommit() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = LucianUndoController(commitScope = scope, durationMs = 500L)
            val committed = ArrayList<String>()
            var undone = false

            controller.stageDelete(
                scopeKey = "favorite",
                itemKeys = setOf("fav:1"),
                description = "Removed #1",
                exitDelayMs = 0L,
                onUndo = { undone = true },
                onCommit = { committed.add("1") }
            )
            assertNotNull(controller.activeAction)
            assertEquals(setOf("fav:1"), controller.hiddenKeys)

            controller.setPaused(UndoPauseReason.PRESSED, true)
            assertFalse(controller.tickDelta(100L))
            assertEquals(500L, controller.remainingMs)

            controller.setPaused(UndoPauseReason.PRESSED, false)
            assertFalse(controller.tickDelta(100L))
            assertEquals(400L, controller.remainingMs)

            assertTrue(controller.undo())
            assertTrue(undone)
            assertNull(controller.activeAction)
            assertTrue(committed.isEmpty())

            controller.stageDelete(
                scopeKey = "favorite",
                itemKeys = setOf("fav:2"),
                description = "Removed #2",
                exitDelayMs = 0L,
                onCommit = { committed.add("2") }
            )
            controller.stageDelete(
                scopeKey = "favorite",
                itemKeys = setOf("fav:3"),
                description = "Removed #3",
                exitDelayMs = 0L,
                onCommit = { committed.add("3") }
            )
            assertEquals(listOf("2"), committed)
            assertTrue(controller.commitNow())
            assertEquals(listOf("2", "3"), committed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun shuffleCandidateAndPhasesStayDistinct() {
        val candidate = RandomRollCandidate(
            galleryId = 177013,
            title = "Sample",
            coverModel = "cover.jpg",
            isMasked = false,
            randomMode = "RANDOM"
        )
        assertEquals(177013, candidate.galleryId)
        assertEquals(4, RandomShuffleOverlayPhase.entries.size)
    }

    @Test
    fun databaseRandomSummaryUnionsJsonTagIdsWithGalleryTags() = runBlocking {
        val tmpDir = PlatformFs.createTempDir("m5_random_summary")
        val helper = EntriesDatabaseHelper(databasePath = tmpDir / "Entries.db")
        try {
            val db = MetaDatabase(helper)
            val rawDb = helper.writableDatabase
            rawDb.exec(
                "INSERT INTO Tags (idTag, name, count, type, status, online) VALUES (?, ?, ?, ?, ?, ?)",
                listOf(101, "english", 1000, 5, 0, 0)
            )
            val summaryJson = """favorite-summary:{"thumbnail":"galleries/999/thumb.jpg","num_pages":24,"tag_ids":[101,55555]}"""
            rawDb.exec(
                "INSERT INTO Gallery (idGallery, mediaId, title_eng, title_jp, title_pretty, favorite_count, pages, upload, maxW, maxH, minW, minH) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                listOf(42, 999, "English Title", "JP Title", "Pretty Title", 0, summaryJson, 0, 0, 0, 0, 0)
            )
            rawDb.exec(
                "INSERT INTO GalleryTags (id_gallery, id_tag) VALUES (?, ?)",
                listOf(42, 101)
            )

            val fetched = db.getGallerySummaryByIdForRandom(42, TitleType.PRETTY)
            assertNotNull(fetched)
            assertEquals(42, fetched.id)
            assertTrue(101 in fetched.rawTagIds)
            assertTrue(55555 in fetched.rawTagIds)
        } finally {
            runCatching { helper.close() }
            runCatching { PlatformFs.deleteRecursively(tmpDir) }
        }
    }
}
