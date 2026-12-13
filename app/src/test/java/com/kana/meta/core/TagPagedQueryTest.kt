package com.kana.meta.core

import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.TagFilterPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TagPagedQueryTest {

    @Test
    fun buildPagedSql_buildsIndexedChunkedQueryWithLimitAndOffset() {
        val q = TagFilterPolicy.buildPagedSql(
            query = "  sole ",
            type = TagType.TAG,
            onlyApplied = false,
            onlyOnline = false,
            sortByName = false,
            minCount = 20,
            limit = TagFilterPolicy.PAGE_SIZE,
            offset = 320
        )
        assertTrue(q.sql.contains("AND type=?"))
        assertTrue(q.sql.contains("AND count>=?"))
        assertTrue(q.sql.contains("AND name LIKE ?"))
        assertTrue(q.sql.contains("ORDER BY count DESC, name ASC"))
        assertTrue(q.sql.endsWith("LIMIT 160 OFFSET 320"))
        assertEquals(listOf(TagType.TAG.id.toString(), "20", "%sole%"), q.args)
    }

    @Test
    fun buildPagedSql_supportsAppliedAndOnlineScopes() {
        val applied = TagFilterPolicy.buildPagedSql(
            query = "",
            type = null,
            onlyApplied = true,
            onlyOnline = false,
            sortByName = true,
            minCount = 50,
            limit = 160,
            offset = 0
        )
        assertTrue(applied.sql.contains("AND status IN (1, 2)"))
        assertFalse(applied.sql.contains("count>=?"))
        assertTrue(applied.sql.contains("ORDER BY name ASC"))
        assertTrue(applied.sql.endsWith("LIMIT 160"))

        val online = TagFilterPolicy.buildPagedSql(
            query = "",
            type = null,
            onlyApplied = false,
            onlyOnline = true,
            sortByName = false,
            minCount = 0,
            limit = 160,
            offset = 160
        )
        assertTrue(online.sql.contains("AND online=1"))
        assertTrue(online.sql.endsWith("LIMIT 160 OFFSET 160"))
    }

    @Test
    fun prefetchThresholdAndTabTransitionChoreography_behaveAsSpecified() {
        assertFalse(TagFilterPolicy.shouldPrefetchNextChunk(lastVisibleIndex = 100, totalLoaded = 160, isLoadingMore = false, hasMore = true))
        assertTrue(TagFilterPolicy.shouldPrefetchNextChunk(lastVisibleIndex = 136, totalLoaded = 160, isLoadingMore = false, hasMore = true))
        assertFalse(TagFilterPolicy.shouldPrefetchNextChunk(lastVisibleIndex = 150, totalLoaded = 160, isLoadingMore = true, hasMore = true))
        assertFalse(TagFilterPolicy.shouldPrefetchNextChunk(lastVisibleIndex = 150, totalLoaded = 160, isLoadingMore = false, hasMore = false))

        assertTrue(TagFilterPolicy.shouldAnimateTabTransition(currentPage = 1, targetPage = 2))
        assertTrue(TagFilterPolicy.shouldAnimateTabTransition(currentPage = 3, targetPage = 2))
        assertFalse(TagFilterPolicy.shouldAnimateTabTransition(currentPage = 0, targetPage = 4))
    }
}
