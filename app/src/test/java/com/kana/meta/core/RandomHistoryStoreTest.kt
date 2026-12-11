package com.kana.meta.core

import com.kana.meta.core.model.Language
import com.kana.meta.data.prefs.RandomHistoryCodec
import com.kana.meta.data.prefs.RandomHistoryItem
import com.kana.meta.data.prefs.RandomHistoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RandomHistoryStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleItem(id: Int, title: String = "Gallery #$id", rolledAt: Long = id * 1000L): RandomHistoryItem {
        return RandomHistoryItem(
            id = id,
            mediaId = id + 100,
            title = title,
            coverUrl = "https://t.nhentai.net/galleries/${id + 100}/thumb.jpg",
            pageCount = 24,
            language = Language.ENGLISH,
            author = "Artist $id",
            parody = "Original",
            rolledAtMs = rolledAt
        )
    }

    @Test
    fun record_deduplicatesAndBumpsReRolledGalleryToTop() {
        var list = emptyList<RandomHistoryItem>()
        list = RandomHistoryCodec.record(list, sampleItem(10))
        list = RandomHistoryCodec.record(list, sampleItem(20))
        list = RandomHistoryCodec.record(list, sampleItem(30))
        list = RandomHistoryCodec.record(list, sampleItem(10, rolledAt = 99999L))

        assertEquals(listOf(10, 30, 20), list.map { it.id })
        assertEquals(99999L, list.first().rolledAtMs)
    }

    @Test
    fun record_enforcesMaxCapacityOf200() {
        var list = emptyList<RandomHistoryItem>()
        for (i in 1..235) {
            list = RandomHistoryCodec.record(list, sampleItem(i))
        }
        assertEquals(RandomHistoryCodec.MAX_ITEMS, list.size)
        assertEquals(235, list.first().id)
        assertEquals(36, list.last().id)
    }

    @Test
    fun encodeAndDecode_preservesSpecialCharactersAndSummaryFields() {
        val tricky = sampleItem(77, title = "Line \"One\"\nTab\tSlash\\End")
        val json = RandomHistoryCodec.encodeJson(listOf(tricky))
        assertTrue(json.contains("\\\"One\\\""))
        assertTrue(json.contains("\\n"))

        val summary = tricky.toGallerySummary()
        assertEquals(77, summary.id)
        assertEquals("Artist 77", summary.authorDisplay)
        assertEquals("Original", summary.parodyDisplay)
        assertEquals(Language.ENGLISH, summary.language)
    }

    @Test
    fun fileStore_clearAndRemoveWorkStrictlyOnRandomList() {
        val file = File(tempFolder.root, "meta_random_history.json")
        val store = RandomHistoryStore(file)
        store.recordItem(sampleItem(1))
        store.recordItem(sampleItem(2))
        assertEquals(2, store.items.value.size)

        store.remove(1)
        assertEquals(listOf(2), store.items.value.map { it.id })

        store.clearAll()
        assertTrue(store.items.value.isEmpty())
    }
}
