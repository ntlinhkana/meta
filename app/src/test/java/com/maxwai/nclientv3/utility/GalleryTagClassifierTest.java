package com.maxwai.nclientv3.utility;

import static org.junit.Assert.assertEquals;

import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.components.TagList;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;

import org.junit.Test;

public class GalleryTagClassifierTest {

    @Test
    public void standardTagsStayNeutralRegardlessOfCategory() {
        assertEquals(GalleryTagClassifier.TagVisualTone.NEUTRAL,
            GalleryTagClassifier.classify("english", TagStatus.DEFAULT));
        assertEquals(GalleryTagClassifier.TagVisualTone.NEUTRAL,
            GalleryTagClassifier.classify("hiten", TagStatus.ACCEPTED));
        assertEquals(GalleryTagClassifier.TagVisualTone.NEUTRAL,
            GalleryTagClassifier.classify("story arc", TagStatus.DEFAULT));
        assertEquals(GalleryTagClassifier.TagVisualTone.NEUTRAL,
            GalleryTagClassifier.classify(null, TagStatus.DEFAULT));
    }

    @Test
    public void curatedFormatTagsUseFormatAccent() {
        assertEquals(GalleryTagClassifier.TagVisualTone.FORMAT,
            GalleryTagClassifier.classify("full color", TagStatus.DEFAULT));
        assertEquals(GalleryTagClassifier.TagVisualTone.FORMAT,
            GalleryTagClassifier.classify("  Webtoon  ", TagStatus.DEFAULT));
        assertEquals(GalleryTagClassifier.TagVisualTone.FORMAT,
            GalleryTagClassifier.classify("UNCENSORED", TagStatus.DEFAULT));
        assertEquals(GalleryTagClassifier.TagVisualTone.FORMAT,
            GalleryTagClassifier.classify("animated", TagStatus.DEFAULT));
    }

    @Test
    public void curatedWarningTagsUseWarningAccent() {
        assertEquals(GalleryTagClassifier.TagVisualTone.WARNING,
            GalleryTagClassifier.classify("guro", TagStatus.DEFAULT));
        assertEquals(GalleryTagClassifier.TagVisualTone.WARNING,
            GalleryTagClassifier.classify("Scat", TagStatus.DEFAULT));
        assertEquals(GalleryTagClassifier.TagVisualTone.WARNING,
            GalleryTagClassifier.classify("snuff", TagStatus.DEFAULT));
    }

    @Test
    public void userAvoidedAlwaysTakesPrecedence() {
        assertEquals(GalleryTagClassifier.TagVisualTone.AVOIDED,
            GalleryTagClassifier.classify("full color", TagStatus.AVOIDED));
        assertEquals(GalleryTagClassifier.TagVisualTone.AVOIDED,
            GalleryTagClassifier.classify("guro", TagStatus.AVOIDED));
        assertEquals(GalleryTagClassifier.TagVisualTone.AVOIDED,
            GalleryTagClassifier.classify("story arc", TagStatus.AVOIDED));
    }

    @Test
    public void creatorFallbackPrefersArtistThenGroupThenJaneDoe() {
        TagList empty = new TagList();
        assertEquals("Jane Doe", GalleryTagClassifier.resolveCreator(null));
        assertEquals("Jane Doe", GalleryTagClassifier.resolveCreator(empty));

        TagList groupOnly = new TagList();
        groupOnly.addTag(new Tag("hitenkei", 100, 10, TagType.GROUP, TagStatus.DEFAULT));
        assertEquals("Hitenkei", GalleryTagClassifier.resolveCreator(groupOnly));

        TagList both = new TagList();
        both.addTag(new Tag("hitenkei", 100, 10, TagType.GROUP, TagStatus.DEFAULT));
        both.addTag(new Tag("mika pikazo", 500, 11, TagType.ARTIST, TagStatus.DEFAULT));
        assertEquals("Mika Pikazo", GalleryTagClassifier.resolveCreator(both));
    }

    @Test
    public void compactCountFormattingMatchesExpectedBuckets() {
        assertEquals("412", GalleryTagClassifier.formatCompactCount(412));
        assertEquals("3.4k", GalleryTagClassifier.formatCompactCount(3420));
        assertEquals("68k", GalleryTagClassifier.formatCompactCount(68500));
        assertEquals("1.2M", GalleryTagClassifier.formatCompactCount(1_240_000));
    }
}
