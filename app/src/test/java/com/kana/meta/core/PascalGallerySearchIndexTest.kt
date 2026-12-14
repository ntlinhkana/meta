package com.kana.meta.core

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PascalGallerySearchIndexTest {

    private fun sampleLocalGalleries(): List<LocalGalleryItem> {
        val shindolTags = TagList.fromFlatList(
            listOf(
                Tag(1, "shindol", 450, TagType.ARTIST),
                Tag(2, "english", 200_000, TagType.LANGUAGE),
                Tag(3, "sole female", 180_000, TagType.TAG)
            )
        )
        val reZeroTags = TagList.fromFlatList(
            listOf(
                Tag(4, "re:zero", 2_400, TagType.PARODY),
                Tag(5, "rem", 1_900, TagType.CHARACTER),
                Tag(6, "japanese", 250_000, TagType.LANGUAGE)
            )
        )
        val kanaTags = TagList.fromFlatList(
            listOf(
                Tag(7, "kana", 120, TagType.ARTIST),
                Tag(8, "full color", 42_000, TagType.TAG),
                Tag(9, "english", 200_000, TagType.LANGUAGE),
                Tag(10, "original", 120_000, TagType.PARODY)
            )
        )
        return listOf(
            makeLocal(
                id = 177013,
                folder = "/storage/Download/177013",
                title = "Metamorphosis",
                englishTitle = "[ShindoL] Henshin | Metamorphosis [English]",
                artist = "shindol",
                tags = shindolTags,
                language = Language.ENGLISH,
                dateMillis = 1_700_000_100L
            ),
            makeLocal(
                id = 401234,
                folder = "/storage/Download/401234",
                title = "Rem Morning Routine",
                englishTitle = "(C95) [Circle] Rem's Quiet Morning (Re:Zero kara Hajimeru Isekai Seikatsu)",
                artist = "ayaya",
                tags = reZeroTags,
                language = Language.JAPANESE,
                dateMillis = 1_700_000_200L
            ),
            makeLocal(
                id = 691551,
                folder = "/storage/Download/691551",
                title = "Summer Sketchbook",
                englishTitle = "[Kana] Summer Sketchbook Full Color [English]",
                artist = "kana",
                tags = kanaTags,
                language = Language.ENGLISH,
                dateMillis = 1_700_000_300L
            ),
            makeLocal(
                id = -1,
                folder = "/storage/Download/Bare Legacy Folder Archive",
                title = "Bare Legacy Folder Archive",
                englishTitle = "",
                artist = "",
                tags = TagList(),
                language = Language.UNKNOWN,
                dateMillis = 1_700_000_050L
            )
        )
    }

    private fun makeLocal(
        id: Int,
        folder: String,
        title: String,
        englishTitle: String,
        artist: String,
        tags: TagList,
        language: Language,
        dateMillis: Long
    ): LocalGalleryItem {
        val detail = if (id > 0) {
            GalleryDetail(
                id = id,
                mediaId = id,
                titlePretty = title,
                titleEnglish = englishTitle,
                titleJapanese = "",
                favoriteCount = 100,
                uploadDateMillis = dateMillis,
                pageCount = 24,
                coverUrl = "$folder/001.jpg",
                thumbnailUrl = "$folder/001.jpg",
                pages = emptyList(),
                tags = tags,
                language = language,
                isLocal = true,
                localFolderPath = folder
            )
        } else {
            null
        }
        return LocalGalleryItem(
            id = id,
            folderPath = folder,
            folderName = folder.substringAfterLast('/'),
            title = title,
            coverFilePath = "$folder/001.jpg",
            pageFiles = emptyList(),
            uploadDateMillis = dateMillis,
            lastModifiedMillis = dateMillis,
            favoriteCount = 100,
            tags = tags,
            language = language,
            hasNomediaMetadata = detail != null,
            detail = detail,
            sortTitle = title,
            sortDateMillis = dateMillis,
            sortPageCount = 24,
            sortArtist = artist,
            sortGroup = ""
        )
    }

    @Test
    fun localGallerySearch_handlesTyposWordSwapsAndExactNumericId() = runBlocking {
        val index = PascalGallerySearchIndex(isNativeAvailable = { false })
        val locals = sampleLocalGalleries()

        val shindolHits = index.searchLocalGalleries("shindlo metamorposis", locals, limit = 10)
        assertTrue(shindolHits.isNotEmpty())
        assertEquals(177013, shindolHits.first().id)

        val remHits = index.searchLocalGalleries("rem re zro", locals, limit = 10)
        assertTrue(remHits.isNotEmpty())
        assertEquals(401234, remHits.first().id)

        val multiTokenHits = index.searchLocalGalleries("color full english kana", locals, limit = 10)
        assertTrue(multiTokenHits.isNotEmpty())
        assertEquals(691551, multiTokenHits.first().id)

        val idHits = index.searchLocalGalleries("#691551", locals, limit = 10)
        assertTrue(idHits.isNotEmpty())
        assertEquals(691551, idHits.first().id)

        val bareFolderHits = index.searchLocalGalleries("legacy foldr archve", locals, limit = 10)
        assertTrue(bareFolderHits.isNotEmpty())
        assertEquals("/storage/Download/Bare Legacy Folder Archive", bareFolderHits.first().folderPath)

        val downloadedSummaries = index.searchDownloadedSummaries("shindlo", limit = 5)
        assertTrue(downloadedSummaries.isNotEmpty())
        assertEquals(177013, downloadedSummaries.first().id)
        assertTrue(downloadedSummaries.first().isLocal)
    }

    @Test
    fun multiCorpusSlots_areStrictlyIsolatedAcrossDownloadedFavoritesHistoryAndRandom() = runBlocking {
        val index = PascalGallerySearchIndex(isNativeAvailable = { false })
        val locals = sampleLocalGalleries()
        val favs = listOf(
            GallerySummary(id = 510001, title = "Starlight Sonata", thumbnailUrl = "", language = Language.ENGLISH),
            GallerySummary(id = 510002, title = "Midnight Garden", thumbnailUrl = "", language = Language.JAPANESE)
        )
        val history = listOf(
            GallerySummary(id = 620001, title = "Crimson Horizon", thumbnailUrl = "", language = Language.ENGLISH)
        )
        val randoms = listOf(
            GallerySummary(id = 730001, title = "Velvet Carousel", thumbnailUrl = "", language = Language.CHINESE)
        )

        index.indexLocalGalleries(locals)
        index.indexSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, favs)
        index.indexSummaries(PascalGallerySearchIndex.CORPUS_HISTORY, history)
        index.indexSummaries(PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY, randoms)

        assertEquals(4, index.indexedCount(PascalGallerySearchIndex.CORPUS_DOWNLOADED))
        assertEquals(2, index.indexedCount(PascalGallerySearchIndex.CORPUS_FAVORITES))
        assertEquals(1, index.indexedCount(PascalGallerySearchIndex.CORPUS_HISTORY))
        assertEquals(1, index.indexedCount(PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY))

        val favHits = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "starlite", favs)
        assertEquals(listOf(510001), favHits.map { it.id })

        val histHits = index.searchSummaries(PascalGallerySearchIndex.CORPUS_HISTORY, "crimsn", history)
        assertEquals(listOf(620001), histHits.map { it.id })

        val randHits = index.searchSummaries(PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY, "velvt carosel", randoms)
        assertEquals(listOf(730001), randHits.map { it.id })

        index.clearCorpus(PascalGallerySearchIndex.CORPUS_HISTORY)
        assertEquals(0, index.indexedCount(PascalGallerySearchIndex.CORPUS_HISTORY))
        assertEquals(4, index.indexedCount(PascalGallerySearchIndex.CORPUS_DOWNLOADED))
        assertEquals(2, index.indexedCount(PascalGallerySearchIndex.CORPUS_FAVORITES))
        assertEquals(1, index.indexedCount(PascalGallerySearchIndex.CORPUS_RANDOM_HISTORY))

        val stillDownloaded = index.searchDownloadedSummaries("metamorposis", limit = 5)
        assertEquals(listOf(177013), stillDownloaded.map { it.id })
    }

    @Test
    fun querySuggestionHelpersAndDidYouMeanRecoveryWorkEndToEnd() = runBlocking {
        assertNull(PascalGallerySearchIndex.extractActiveQueryPhrase("177013"))
        assertNull(PascalGallerySearchIndex.extractActiveQueryPhrase("#691551"))
        assertNull(PascalGallerySearchIndex.extractActiveQueryPhrase("   "))

        val single = PascalGallerySearchIndex.extractActiveQueryPhrase("shindlo")
        assertNotNull(single)
        assertEquals("shindlo", single!!.fullSpan.term)
        assertNull(single.trailingSpan)

        val multi = PascalGallerySearchIndex.extractActiveQueryPhrase("netorare shindlo")
        assertNotNull(multi)
        assertEquals("netorare shindlo", multi!!.fullSpan.term)
        assertEquals("shindlo", multi.trailingSpan?.term)
        assertEquals("netorare", PascalGallerySearchIndex.removeSpanFromQuery("netorare shindlo", multi.trailingSpan!!))

        val mixed = PascalGallerySearchIndex.extractActiveQueryPhrase("""tag:"english" shindlo""")
        assertNotNull(mixed)
        assertEquals("shindlo", mixed!!.fullSpan.term)
        assertEquals("""tag:"english"""", PascalGallerySearchIndex.removeSpanFromQuery("""tag:"english" shindlo""", mixed.fullSpan))

        val tags = listOf(
            Tag(10, "shindol", 450, TagType.ARTIST),
            Tag(11, "full color", 42_000, TagType.TAG),
            Tag(12, "sole female", 180_000, TagType.TAG),
            Tag(13, "re:zero", 2_400, TagType.PARODY)
        )
        val tagIndex = PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(tags) },
            hydrateTagsByIds = { ids -> tags.filter { it.id in ids }.associateBy { it.id } },
            isNativeAvailable = { false }
        )

        val typoRecovery = PascalGallerySearchIndex.suggestDidYouMeanTags("shindlo", tagIndex, limit = 5)
        assertTrue(typoRecovery.any { it.name == "shindol" })

        val quotedTypoRecovery = PascalGallerySearchIndex.suggestDidYouMeanTags("""artist:"shindlo"""", tagIndex, limit = 5)
        assertTrue(quotedTypoRecovery.any { it.name == "shindol" })

        val swappedRecovery = PascalGallerySearchIndex.suggestDidYouMeanTags("color full", tagIndex, limit = 5)
        assertTrue(swappedRecovery.any { it.name == "full color" })

        val numericRecovery = PascalGallerySearchIndex.suggestDidYouMeanTags("177013", tagIndex, limit = 5)
        assertFalse(numericRecovery.isNotEmpty())
    }
}
