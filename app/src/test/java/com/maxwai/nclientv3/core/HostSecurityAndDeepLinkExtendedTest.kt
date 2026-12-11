package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.model.SortType
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.policy.DeepLinkParser
import com.maxwai.nclientv3.core.policy.DeepLinkTarget
import com.maxwai.nclientv3.core.policy.HostSecurityPolicy
import com.maxwai.nclientv3.core.util.UrlUtils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostSecurityAndDeepLinkExtendedTest {

    @After
    fun tearDown() {
        UrlUtils.configuredMirror = UrlUtils.ORIGINAL_HOST
    }

    @Test
    fun hostSecurityValidatesExactAndSubdomainsAndBlocksLookalikes() {
        assertTrue(HostSecurityPolicy.belongsToSite("nhentai.net", "nhentai.net"))
        assertTrue(HostSecurityPolicy.belongsToSite("i3.nhentai.net", "nhentai.net"))
        assertFalse(HostSecurityPolicy.belongsToSite("evilnhentai.net", "nhentai.net"))
        assertFalse(HostSecurityPolicy.belongsToSite("nhentai.net.evil.com", "nhentai.net"))
        assertFalse(HostSecurityPolicy.belongsToSite(null, "nhentai.net"))
    }

    @Test
    fun challengeNavigationAllowsNhentaiAndCaptchaHostsOnly() {
        assertTrue(HostSecurityPolicy.isAllowedChallengeNavigationUrl("https://nhentai.net/login/"))
        assertTrue(HostSecurityPolicy.isAllowedChallengeNavigationUrl("https://challenges.cloudflare.com/turnstile"))
        assertTrue(HostSecurityPolicy.isAllowedChallengeNavigationUrl("https://hcaptcha.com/challenge"))
        assertFalse(HostSecurityPolicy.isAllowedChallengeNavigationUrl("javascript:alert(1)"))
        assertFalse(HostSecurityPolicy.isAllowedChallengeNavigationUrl("https://phishing.example.com/login"))
        assertFalse(HostSecurityPolicy.isAllowedChallengeNavigationUrl(""))
    }

    @Test
    fun deepLinkParserCoversAllPrimaryRoutes() {
        assertEquals(DeepLinkTarget.Home, DeepLinkParser.parse("https://nhentai.net/"))
        assertEquals(DeepLinkTarget.Favorites, DeepLinkParser.parse("https://nhentai.net/favorites/"))
        assertEquals(DeepLinkTarget.Random, DeepLinkParser.parse("https://nhentai.net/random/"))
        assertEquals(DeepLinkTarget.GalleryDetail(424242), DeepLinkParser.parse("https://nhentai.net/g/424242/"))
        assertEquals(DeepLinkTarget.ReaderPage(424242, 12), DeepLinkParser.parse("https://nhentai.net/g/424242/12/"))
    }

    @Test
    fun deepLinkParserCoversAllTagAndDirectoryRoutes() {
        assertEquals(
            DeepLinkTarget.TagFeed(TagType.ARTIST, "some artist", SortType.POPULAR_WEEKLY),
            DeepLinkParser.parse("https://nhentai.net/artist/some-artist/popular-week")
        )
        assertEquals(
            DeepLinkTarget.TagFeed(TagType.PARODY, "blue archive", SortType.POPULAR_ALL_TIME),
            DeepLinkParser.parse("https://nhentai.net/parody/blue-archive/?sort=popular")
        )
        assertEquals(
            DeepLinkTarget.Search("full color", SortType.POPULAR_DAILY),
            DeepLinkParser.parse("https://nhentai.net/search/?q=full+color&sort=popular-today")
        )
        assertEquals(DeepLinkTarget.ManageTags(1), DeepLinkParser.parse("https://nhentai.net/tags/"))
        assertEquals(DeepLinkTarget.ManageTags(2), DeepLinkParser.parse("https://nhentai.net/artists/"))
        assertEquals(DeepLinkTarget.ManageTags(3), DeepLinkParser.parse("https://nhentai.net/characters/"))
        assertEquals(DeepLinkTarget.ManageTags(4), DeepLinkParser.parse("https://nhentai.net/parodies/"))
        assertEquals(DeepLinkTarget.ManageTags(5), DeepLinkParser.parse("https://nhentai.net/groups/"))
    }

    @Test
    fun deepLinkParserRejectsForeignDomainsAndInvalidGalleryIds() {
        assertNull(DeepLinkParser.parse("https://example.com/g/12345/"))
        assertNull(DeepLinkParser.parse("https://nhentai.net/g/notanumber/"))
        assertNull(DeepLinkParser.parse("https://nhentai.net/g/0/"))
        assertNull(DeepLinkParser.parse("not a url"))
    }
}
