package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.model.SortType
import com.maxwai.nclientv3.ui.navigation.MetaRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetaRoutesTest {

    private val hostileInputs = listOf(
        "fate/grand order",
        "artist:\"a/b?c=1#2&d=3%25+4\"",
        "/storage/emulated/0/NClientV3/Download/My [Manga] #1 (100%)/",
        "東方Project / 艦隊これくしょん -艦これ-",
        "a + b = c & ? / # %",
        "tag:\"full color\" -tag:\"guro\"",
        "emoji_🔥_test"
    )

    @Test
    fun encodeAndDecodeRoundTripAllHostileCharacters() {
        for (raw in hostileInputs) {
            val encoded = MetaRoutes.encodeArg(raw)
            assertFalse("Must not contain slash: $encoded", encoded.contains('/'))
            assertFalse("Must not contain question mark: $encoded", encoded.contains('?'))
            assertFalse("Must not contain hash: $encoded", encoded.contains('#'))
            assertFalse("Must not contain percent: $encoded", encoded.contains('%'))
            assertFalse("Must not contain plus: $encoded", encoded.contains('+'))
            assertFalse("Must not contain spaces: $encoded", encoded.contains(' '))
            assertEquals(raw, MetaRoutes.decodeArg(encoded))
        }
    }

    @Test
    fun encodeEmptyAndNullProduceEmptyString() {
        assertEquals("", MetaRoutes.encodeArg(null))
        assertEquals("", MetaRoutes.encodeArg(""))
        assertEquals("", MetaRoutes.decodeArg(null))
        assertEquals("", MetaRoutes.decodeArg(""))
    }

    @Test
    fun decodePreservesLegacyUnencodedStringGracefully() {
        assertEquals("plain_slug", MetaRoutes.decodeArg("plain_slug"))
    }

    @Test
    fun routeBuildersEmbedSafeArgsWithoutPathSplitting() {
        val slashTag = "fate/grand order"
        val feedRoute = MetaRoutes.feedSub(slashTag, SortType.POPULAR_WEEKLY, slashTag)
        assertTrue(feedRoute.startsWith("feed_sub?query=b64_"))
        assertFalse(feedRoute.contains("fate/grand"))

        val detailRoute = MetaRoutes.galleryDetail(12345, "/storage/emulated/0/NClientV3/Download/A/B")
        assertTrue(detailRoute.startsWith("gallery/12345?localPath=b64_"))
        assertEquals(1, detailRoute.count { it == '/' })

        val readerRoute = MetaRoutes.reader(12345, 7, "/storage/emulated/0/NClientV3/Download/A#1")
        assertTrue(readerRoute.startsWith("reader/12345?page=7&localPath=b64_"))
        assertFalse(readerRoute.contains('#'))
    }
}
