package com.maxwai.nclientv3.utility;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TagFilterPolicyTest {

    @Test
    public void querySignature_normalizesNullAndWhitespace() {
        TagFilterPolicy.QuerySignature a = new TagFilterPolicy.QuerySignature(null, 1, false, 25, 0);
        TagFilterPolicy.QuerySignature b = new TagFilterPolicy.QuerySignature("   ", 1, false, 25, 0);
        TagFilterPolicy.QuerySignature c = new TagFilterPolicy.QuerySignature("  sole female ", 1, false, 25, 0);
        TagFilterPolicy.QuerySignature d = new TagFilterPolicy.QuerySignature("sole female", 1, false, 25, 0);

        assertEquals("", a.getNormalizedQuery());
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertEquals(c, d);
        assertFalse(TagFilterPolicy.shouldReload(a, b));
        assertFalse(TagFilterPolicy.shouldReload(c, d));
    }

    @Test
    public void querySignature_detectsEveryDimensionChange() {
        TagFilterPolicy.QuerySignature base = new TagFilterPolicy.QuerySignature("cat", 1, false, 25, 3);

        assertTrue(TagFilterPolicy.shouldReload(null, base));
        assertFalse(TagFilterPolicy.shouldReload(base, new TagFilterPolicy.QuerySignature("cat", 1, false, 25, 3)));

        assertTrue(TagFilterPolicy.shouldReload(base, new TagFilterPolicy.QuerySignature("catgirl", 1, false, 25, 3)));
        assertTrue(TagFilterPolicy.shouldReload(base, new TagFilterPolicy.QuerySignature("cat", 2, false, 25, 3)));
        assertTrue(TagFilterPolicy.shouldReload(base, new TagFilterPolicy.QuerySignature("cat", 1, true, 25, 3)));
        assertTrue(TagFilterPolicy.shouldReload(base, new TagFilterPolicy.QuerySignature("cat", 1, false, 50, 3)));
        assertTrue(TagFilterPolicy.shouldReload(base, new TagFilterPolicy.QuerySignature("cat", 1, false, 25, 4)));
    }

    @Test
    public void withDataRevision_updatesOnlyRevisionWithoutMutatingOriginal() {
        TagFilterPolicy.QuerySignature v1 = new TagFilterPolicy.QuerySignature("yuri", TagFilterPolicy.SCOPE_APPLIED, true, 0, 1);
        TagFilterPolicy.QuerySignature v2 = v1.withDataRevision(2);

        assertEquals(1, v1.getDataRevision());
        assertEquals(2, v2.getDataRevision());
        assertEquals(v1.getNormalizedQuery(), v2.getNormalizedQuery());
        assertEquals(v1.getScopeId(), v2.getScopeId());
        assertEquals(v1.isSortByName(), v2.isSortByName());
        assertEquals(v1.getMinCount(), v2.getMinCount());
        assertNotEquals(v1, v2);
    }

    @Test
    public void shouldApplyResult_rejectsStaleGenerationsAndClosedAdapters() {
        assertTrue(TagFilterPolicy.shouldApplyResult(5, 5, false));
        assertFalse(TagFilterPolicy.shouldApplyResult(4, 5, false));
        assertFalse(TagFilterPolicy.shouldApplyResult(5, 5, true));
        assertFalse(TagFilterPolicy.shouldApplyResult(4, 5, true));
    }

    @Test
    public void tabScrollPolicy_disablesSmoothScrollAcrossTabs() {
        assertFalse(TagFilterPolicy.shouldUseSmoothTabScroll(0, 1));
        assertFalse(TagFilterPolicy.shouldUseSmoothTabScroll(0, 5));
        assertFalse(TagFilterPolicy.shouldUseSmoothTabScroll(6, 0));
    }

    @Test
    public void debounceDelay_appliesOnlyDuringUserTyping() {
        assertEquals(TagFilterPolicy.TYPING_DEBOUNCE_MS, TagFilterPolicy.resolveDebounceDelayMs(true));
        assertEquals(0L, TagFilterPolicy.resolveDebounceDelayMs(false));
    }
}
