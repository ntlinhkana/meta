package com.maxwai.nclientv3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RelatedGalleriesContractTest {

    @Test
    public void extraKeysAreDistinctAndNamespaced() {
        assertNotNull(RelatedGalleriesActivity.EXTRA_RELATED);
        assertNotNull(RelatedGalleriesActivity.EXTRA_SOURCE_TITLE);
        assertTrue(RelatedGalleriesActivity.EXTRA_RELATED.startsWith("com.meta.reader."));
        assertTrue(RelatedGalleriesActivity.EXTRA_SOURCE_TITLE.startsWith("com.meta.reader."));
        assertTrue(!RelatedGalleriesActivity.EXTRA_RELATED.equals(RelatedGalleriesActivity.EXTRA_SOURCE_TITLE));
    }

    @Test
    public void extractRelatedHandlesNullIntentSafely() {
        assertEquals(0, RelatedGalleriesActivity.extractRelated(null).size());
    }
}
