package com.kana.meta

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.cache.MetaLz4Codec
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.data.storage.LocalLibraryScanner
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.platform.PlatformFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IosPascalConcurrencyAndApfsUtf8Test {

    @Test
    fun twelveParallelWorkersStressPascalAtomicsTagsAndLz4(): Unit = runBlocking<Unit> {
        val sampleTags = listOf(
            Tag(1, "sole female", 206000, TagType.TAG),
            Tag(2, "full color", 95000, TagType.TAG),
            Tag(3, "schoolgirl uniform", 68000, TagType.TAG),
            Tag(4, "mikoto", 5000, TagType.CHARACTER),
            Tag(5, "shindol", 2500, TagType.ARTIST)
        )
        val corpus = CompactTagCorpus.fromTags(sampleTags)
        assertEquals(
            sampleTags.size,
            PascalEngine.loadTagIndex(corpus.ids, corpus.types, corpus.counts, corpus.nameOffsets, corpus.nameBytes)
        )

        val gCount = 128
        val ids = IntArray(gCount) { 1000 + it }
        val scores = IntArray(gCount) { 100 + it }
        val offsets = IntArray(gCount * 8 + 1)
        val textBuf = StringBuilder()
        for (i in 0 until gCount) {
            val fieldBase = i * 8
            val title = "Atomic Gallery $i alpha beta gamma"
            offsets[fieldBase] = textBuf.length
            textBuf.append(title)
            for (f in 1..7) {
                offsets[fieldBase + f] = textBuf.length
            }
        }
        val utf8Bytes = textBuf.toString().encodeToByteArray()
        offsets[gCount * 8] = utf8Bytes.size
        assertEquals(gCount, PascalEngine.loadGalleryCorpus(0, ids, scores, offsets, utf8Bytes))

        val dictPayload = "{\"gallery\":\"meta_lz4_dict_seed\",\"tag\":\"sole female\",\"lang\":\"english\"}".repeat(8).encodeToByteArray()
        assertTrue(PascalEngine.setLz4PresetDict(dictPayload))

        val sampleJson = "{\"gallery\":\"meta_lz4_dict_seed\",\"id\":123456,\"tag\":\"sole female\",\"pages\":24}".repeat(6).encodeToByteArray()

        try {
            val results = (0 until 12).map { worker ->
                async(Dispatchers.Default) {
                    repeat(25) { iter ->
                        val gHits = PascalEngine.searchGalleryCorpus(0, "alpha beta".encodeToByteArray(), 16)
                        assertTrue(gHits.isNotEmpty(), "Worker $worker iter $iter returned empty gallery hits")

                        val tHits = PascalEngine.searchTags("sole".encodeToByteArray(), -1, 0, 5)
                        assertTrue(tHits.contains(1), "Worker $worker iter $iter missed tag id 1")

                        val compressed = MetaLz4Codec.compressBlock(sampleJson, usePresetDict = true)
                        assertNotNull(compressed, "Worker $worker iter $iter lz4 compress failed")
                        val decompressed = MetaLz4Codec.decompressBlock(compressed, sampleJson.size, usePresetDict = true)
                        assertNotNull(decompressed, "Worker $worker iter $iter lz4 decompress failed")
                        assertTrue(sampleJson.contentEquals(decompressed), "Worker $worker iter $iter lz4 roundtrip mismatch")
                    }
                    true
                }
            }.awaitAll()
            assertEquals(12, results.count { it })
        } finally {
            PascalEngine.clearGalleryCorpus(0)
            PascalEngine.setLz4PresetDict(null)
        }
    }

    @Test
    fun apfsNfdDirectoriesNormalizeAndMatchCrossNfcAndNfdQueries(): Unit = runBlocking<Unit> {
        val fs = PlatformFs.fileSystem
        val root = PlatformFs.createTempDir("meta_ios_apfs_nfc")
        try {
            val nfdJp = "か\u3099ぱ\u309A"
            val nfcJp = PlatformFs.normalizeUnicodeNfc(nfdJp)
            val nfdVi = "Tie\u0302\u0301ng Vie\u0323\u0302t"
            val nfcVi = PlatformFs.normalizeUnicodeNfc(nfdVi)

            val jpDir = root / "$nfdJp 777001"
            val viDir = root / "$nfdVi 777002"
            fs.createDirectories(jpDir)
            fs.createDirectories(viDir)
            fs.write(jpDir / ".777001") {}
            fs.write(jpDir / "001.jpg") { write(ByteArray(64) { 1 }) }
            fs.write(viDir / ".777002") {}
            fs.write(viDir / "001.jpg") { write(ByteArray(64) { 2 }) }

            val scanner = LocalLibraryScanner(fs = fs)
            val items = scanner.scanFolder(root)
            assertEquals(2, items.size, "Expected 2 scanned APFS Unicode galleries, got ${items.map { it.title }}")

            val searchIndex = PascalGallerySearchIndex()
            val hitJpFromNfc = searchIndex.searchLocalGalleries(nfcJp, items)
            val hitJpFromNfd = searchIndex.searchLocalGalleries(nfdJp, items)
            val hitViFromNfc = searchIndex.searchLocalGalleries(nfcVi, items)
            val hitViFromNfd = searchIndex.searchLocalGalleries(nfdVi, items)

            assertTrue(hitJpFromNfc.any { it.id == 777001 }, "NFC Japanese query missed NFD folder")
            assertTrue(hitJpFromNfd.any { it.id == 777001 }, "NFD Japanese query missed NFD folder")
            assertTrue(hitViFromNfc.any { it.id == 777002 }, "NFC Vietnamese query missed NFD folder")
            assertTrue(hitViFromNfd.any { it.id == 777002 }, "NFD Vietnamese query missed NFD folder")
        } finally {
            runCatching { fs.deleteRecursively(root) }
        }
    }
}
