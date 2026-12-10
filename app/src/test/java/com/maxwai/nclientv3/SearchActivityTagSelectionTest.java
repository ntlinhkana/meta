package com.maxwai.nclientv3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-JVM tests verifying advanced search preserves BOTH included (ACCEPTED)
 * and excluded (AVOIDED) tags while dropping DEFAULT tags.
 */
public class SearchActivityTagSelectionTest {

    @Test
    public void retainsBothAcceptedAndAvoidedTags() {
        Tag included = new Tag("full color", 1000, 1, TagType.TAG, TagStatus.ACCEPTED);
        Tag excluded = new Tag("mosaic censorship", 2000, 2, TagType.TAG, TagStatus.AVOIDED);
        Tag untouched = new Tag("anthology", 500, 3, TagType.TAG, TagStatus.DEFAULT);

        ArrayList<Tag> selected = SearchActivity.collectSelectedTags(
            Arrays.asList(included, excluded, untouched, null)
        );

        assertEquals(2, selected.size());
        assertTrue(selected.contains(included));
        assertTrue(selected.contains(excluded));
        assertEquals("tag:\"full color\"", included.toQueryTag());
        assertEquals("-tag:\"mosaic censorship\"", excluded.toQueryTag());
    }

    @Test
    public void returnsEmptyListWhenOnlyDefaultOrNull() {
        List<Tag> defaults = Arrays.asList(
            new Tag("english", 100, 12227, TagType.LANGUAGE, TagStatus.DEFAULT),
            null
        );
        assertTrue(SearchActivity.collectSelectedTags(defaults).isEmpty());
        assertTrue(SearchActivity.collectSelectedTags(null).isEmpty());
    }
}
