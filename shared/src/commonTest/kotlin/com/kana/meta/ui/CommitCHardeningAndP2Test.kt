package com.kana.meta.ui

import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import com.kana.meta.data.cache.ImageCacheTtlIndex
import com.kana.meta.data.cache.ManagedCoilDiskCache
import com.kana.meta.data.prefs.MaxImageCacheSizeOption
import com.kana.meta.platform.PlatformCoilMemoryPolicy
import com.kana.meta.platform.PlatformFs
import com.kana.meta.ui.components.ExportJobPhase
import com.kana.meta.ui.components.ExportJobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoilApi::class)
class CommitCHardeningAndP2Test {

    @Test
    fun platformCoilMemoryPolicyCoversAllFourRamTiers() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib
        assertEquals(32L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(2L * gib))
        assertEquals(56L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(3L * gib))
        assertEquals(96L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(4L * gib))
        assertEquals(144L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(6L * gib))
        assertEquals(192L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(8L * gib))
        assertEquals(2, PlatformCoilMemoryPolicy.recommendedDecoderParallelism(2L * gib))
        assertEquals(2, PlatformCoilMemoryPolicy.recommendedDecoderParallelism(3L * gib))
        assertEquals(3, PlatformCoilMemoryPolicy.recommendedDecoderParallelism(4L * gib))
        assertEquals(4, PlatformCoilMemoryPolicy.recommendedTier1PreloadAhead(2L * gib))
        assertEquals(4, PlatformCoilMemoryPolicy.recommendedTier1PreloadAhead(3L * gib))
        assertEquals(8, PlatformCoilMemoryPolicy.recommendedTier1PreloadAhead(4L * gib))
        assertEquals(1024L * mib, MaxImageCacheSizeOption.GB_1.maxBytes)
    }

    @Test
    fun managedCoilDiskCacheTracksSnapshotReEditAndTrimsOnCommit() = runBlocking {
        val root = PlatformFs.fileSystem.canonicalize(".".toPath()) / "build" / "tmp_commitc_${Random.nextInt(100_000, 999_999)}"
        PlatformFs.fileSystem.createDirectories(root)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var now = 1_000L
            val fake = FakeDiskCache(root, entrySizeBytes = 100L)
            val ttlIndex = ImageCacheTtlIndex(
                indexPath = root / ImageCacheTtlIndex.FILE_NAME,
                coilCacheDir = root,
                ioScope = scope,
                clockMs = { now }
            )
            var maxBytes = 150L
            val managed = ManagedCoilDiskCache(
                delegate = fake,
                ttlIndex = ttlIndex,
                maxSizeBytesProvider = { maxBytes },
                trimScope = scope,
                clockMs = { now }
            )

            now = 1_000L
            managed.openEditor("old")?.commit()
            assertEquals(100L, managed.size)

            now = 2_000L
            val snap = managed.openEditor("new")?.commitAndOpenSnapshot()
            assertNotNull(snap)
            assertEquals(200L, managed.size)

            now = 3_000L
            val reEditor = snap.closeAndOpenEditor()
            assertNotNull(reEditor)
            reEditor.commit()

            delay(1_850L)
            assertTrue(managed.size <= maxBytes)
            assertFalse(fake.hasKey("old"))
            assertTrue(fake.hasKey("new"))

            maxBytes = 50L
            val evicted = managed.trimToMaxBytes(maxBytes = maxBytes, allowFullClearFallback = false)
            assertEquals(1, evicted)
            assertEquals(0L, managed.size)
        } finally {
            scope.cancel()
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun exportJobStateSupportsMultiFileBackgroundAndRetryFields() {
        val p1 = "/exports/a.zip".toPath()
        val p2 = "/exports/b.zip".toPath()
        val state = ExportJobState(
            phase = ExportJobPhase.DONE,
            title = "2 ZIP files ready",
            formatLabel = "ZIP",
            progress = 1f,
            currentItem = 20,
            totalItems = 20,
            outputPath = p1,
            outputPaths = listOf(p1, p2),
            completedJobs = 2,
            totalJobs = 2,
            activeJobIndex = 2,
            modalDismissed = false,
            canRetry = false,
            outputBytes = 4096L
        )
        assertEquals(2, state.outputPaths.size)
        assertEquals(2, state.completedJobs)
        assertEquals(2, state.totalJobs)
        assertFalse(state.modalDismissed)
        assertFalse(state.canRetry)

        val bg = state.copy(phase = ExportJobPhase.EXPORTING, modalDismissed = true, canRetry = true)
        assertTrue(bg.modalDismissed)
        assertTrue(bg.canRetry)
    }

    private class FakeDiskCache(
        override val directory: Path,
        private val entrySizeBytes: Long
    ) : DiskCache {
        private val entries = LinkedHashSet<String>()
        override val fileSystem: FileSystem = PlatformFs.fileSystem
        override val maxSize: Long = 10_000L
        override val size: Long get() = entries.size * entrySizeBytes

        fun hasKey(key: String): Boolean = key in entries

        override fun openSnapshot(key: String): DiskCache.Snapshot? {
            if (key !in entries) return null
            return FakeSnapshot(key)
        }

        override fun openEditor(key: String): DiskCache.Editor = FakeEditor(key)

        override fun remove(key: String): Boolean = entries.remove(key)

        override fun clear() {
            entries.clear()
        }

        override fun shutdown() {
            entries.clear()
        }

        private inner class FakeSnapshot(private val key: String) : DiskCache.Snapshot {
            override val metadata: Path = directory / "${key}.0"
            override val data: Path = directory / "${key}.1"
            override fun close() {}
            override fun closeAndOpenEditor(): DiskCache.Editor = FakeEditor(key)
        }

        private inner class FakeEditor(private val key: String) : DiskCache.Editor {
            override val metadata: Path = directory / "${key}.0"
            override val data: Path = directory / "${key}.1"
            override fun commit() {
                entries.add(key)
            }
            override fun commitAndOpenSnapshot(): DiskCache.Snapshot {
                entries.add(key)
                return FakeSnapshot(key)
            }
            override fun abort() {}
        }
    }
}
