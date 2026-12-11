package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.model.SortType
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.policy.DeepLinkParser
import com.maxwai.nclientv3.core.policy.DeepLinkTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {

    @Test
    fun parsesHomeFavoritesAndRandomUrls() {
        assertEquals(DeepLinkTarget.Home, DeepLinkParser.parse("https://nhentai.net/"))
        assertEquals(DeepLinkTarget.Favorites, DeepLinkParser.parse("https://nhentai.net/favorites/"))
        assertEquals(DeepLinkTarget.Random, DeepLinkParser.parse("https://nhentai.net/random/"))
    }

    @Test
    fun parsesGalleryDetailAndDirectReaderPageUrls() {
        assertEquals(
            DeepLinkTarget.GalleryDetail(702542),
            DeepLinkParser.parse("https://nhentai.net/g/702542/")
        )
        assertEquals(
            DeepLinkTarget.ReaderPage(702542, 14),
            DeepLinkParser.parse("https://nhentai.net/g/702542/14/")
        )
        assertNull(DeepLinkParser.parse("https://nhentai.net/g/notanumber/"))
    }

    @Test
    fun parsesSearchAndTagUrlsWithSort() {
        assertEquals(
            DeepLinkTarget.Search("yuri", SortType.POPULAR_WEEKLY),
            DeepLinkParser.parse("https://nhentai.net/search/?q=yuri&sort=popular-week")
        )
        assertEquals(
            DeepLinkTarget.TagFeed(TagType.ARTIST, "example artist", SortType.POPULAR_ALL_TIME),
            DeepLinkParser.parse("https://nhentai.net/artist/example-artist/popular")
        )
        assertEquals(
            DeepLinkTarget.TagFeed(TagType.PARODY, "touhou project", SortType.RECENT_ALL_TIME),
            DeepLinkParser.parse("https://nhentai.net/parody/touhou-project/")
        )
        assertEquals(
            DeepLinkTarget.TagFeed(TagType.TAG, "full color", SortType.POPULAR_MONTH),
            DeepLinkParser.parse("https://nhentai.net/tag/full-color/?sort=popular-month")
        )
    }

    @Test
    fun parsesManageTagsRoutesAndRejectsForeignHosts() {
        assertEquals(DeepLinkTarget.ManageTags(1), DeepLinkParser.parse("https://nhentai.net/tags"))
        assertEquals(DeepLinkTarget.ManageTags(2), DeepLinkParser.parse("https://nhentai.net/artists"))
        assertEquals(DeepLinkTarget.ManageTags(3), DeepLinkParser.parse("https://nhentai.net/characters"))
        assertEquals(DeepLinkTarget.ManageTags(4), DeepLinkParser.parse("https://nhentai.net/parodies"))
        assertEquals(DeepLinkTarget.ManageTags(5), DeepLinkParser.parse("https://nhentai.net/groups"))
        assertNull(DeepLinkParser.parse("https://evil-nhentai.net/g/123456/"))
        assertNull(DeepLinkParser.parse("https://example.com/"))
    }
}
