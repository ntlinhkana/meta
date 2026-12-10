package com.maxwai.nclientv3.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class RelatedQueryPlannerTest {

    private static final class FakeGallery {
        final int id;
        final Language lang;
        final List<Tag> tags;

        FakeGallery(int id, Language lang, Tag... tags) {
            this.id = id;
            this.lang = lang;
            this.tags = Arrays.asList(tags);
        }
    }

    private static final RelatedQueryPlanner.CandidateAdapter<FakeGallery> FAKE_ADAPTER =
        new RelatedQueryPlanner.CandidateAdapter<>() {
            @Override
            public int getId(FakeGallery item) {
                return item.id;
            }

            @Override
            public Language getLanguage(FakeGallery item) {
                return item.lang;
            }

            @Override
            public Collection<Tag> getTags(FakeGallery item) {
                return item.tags;
            }
        };

    @Test
    public void boilerplateTagsReceiveZeroWeight() {
        assertTrue(RelatedQueryPlanner.isBoilerplate(new Tag("translated", 200000, 1, TagType.LANGUAGE, TagStatus.DEFAULT)));
        assertTrue(RelatedQueryPlanner.isBoilerplate(new Tag("english", 150000, 2, TagType.LANGUAGE, TagStatus.DEFAULT)));
        assertTrue(RelatedQueryPlanner.isBoilerplate(new Tag("doujinshi", 300000, 3, TagType.CATEGORY, TagStatus.DEFAULT)));
        assertTrue(RelatedQueryPlanner.isBoilerplate(new Tag("sole female", 180000, 4, TagType.TAG, TagStatus.DEFAULT)));
        assertTrue(RelatedQueryPlanner.isBoilerplate(new Tag("mosaic censorship", 90000, 5, TagType.TAG, TagStatus.DEFAULT)));

        assertEquals(0.0, RelatedQueryPlanner.computeTagWeight(new Tag("sole female", 180000, 4, TagType.TAG, TagStatus.DEFAULT)), 0.0001);
        assertEquals(0.0, RelatedQueryPlanner.computeTagWeight(new Tag("original", 95000, 6, TagType.PARODY, TagStatus.DEFAULT)), 0.0001);
    }

    @Test
    public void rarerDistinctiveTagsAndIdentityAnchorsOutweighGenericTags() {
        Tag parody = new Tag("blue archive", 2400, 10, TagType.PARODY, TagStatus.DEFAULT);
        Tag artist = new Tag("sensei artist", 120, 11, TagType.ARTIST, TagStatus.DEFAULT);
        Tag rareTag = new Tag("time stop", 800, 12, TagType.TAG, TagStatus.DEFAULT);
        Tag commonTag = new Tag("big breasts", 140000, 13, TagType.TAG, TagStatus.DEFAULT);

        double wParody = RelatedQueryPlanner.computeTagWeight(parody);
        double wArtist = RelatedQueryPlanner.computeTagWeight(artist);
        double wRare = RelatedQueryPlanner.computeTagWeight(rareTag);
        double wCommon = RelatedQueryPlanner.computeTagWeight(commonTag);

        assertTrue(wRare > wCommon);
        assertTrue(wParody > wCommon);
        assertTrue(wArtist > wRare);
    }

    @Test
    public void buildsMultiTierCascadeWithAvoidedTagsAndLanguageFallback() {
        List<Tag> sourceTags = Arrays.asList(
            new Tag("english", 150000, 1, TagType.LANGUAGE, TagStatus.DEFAULT),
            new Tag("sole female", 180000, 2, TagType.TAG, TagStatus.DEFAULT),
            new Tag("blue archive", 2400, 10, TagType.PARODY, TagStatus.DEFAULT),
            new Tag("hanako urawa", 320, 11, TagType.CHARACTER, TagStatus.DEFAULT),
            new Tag("kuro sensei", 90, 12, TagType.ARTIST, TagStatus.DEFAULT),
            new Tag("schoolgirl uniform", 65000, 13, TagType.TAG, TagStatus.DEFAULT),
            new Tag("stockings", 55000, 14, TagType.TAG, TagStatus.DEFAULT),
            new Tag("halo", 1500, 15, TagType.TAG, TagStatus.DEFAULT)
        );
        List<Tag> avoided = Collections.singletonList(
            new Tag("guro", 4000, 99, TagType.TAG, TagStatus.AVOIDED)
        );

        RelatedQueryPlanner.Plan plan = RelatedQueryPlanner.buildPlan(
            500001,
            sourceTags,
            Language.ENGLISH,
            Language.ALL,
            avoided
        );

        assertTrue(plan.tiers.size() >= 6);
        assertEquals(1, plan.tiers.get(0).tierNumber);
        assertTrue(plan.tiers.get(0).query.contains("tag:\"halo\""));
        assertTrue(plan.tiers.get(0).query.contains("language:\"english\""));
        assertTrue(plan.tiers.get(0).query.contains("-tag:\"guro\""));

        boolean hasParodyTier = plan.tiers.stream().anyMatch(t -> t.tierNumber == 2 && t.query.contains("parody:\"blue archive\""));
        boolean hasArtistTier = plan.tiers.stream().anyMatch(t -> t.tierNumber == 2 && t.query.contains("artist:\"kuro sensei\""));
        boolean hasSharedThemesTier = plan.tiers.stream().anyMatch(t -> t.tierNumber == 3 && t.query.contains("tag:\"halo\"") && t.query.contains("tag:\"stockings\""));
        boolean hasAllLangFallback = plan.tiers.stream().anyMatch(t -> !t.query.contains("language:\"english\""));

        assertTrue(hasParodyTier);
        assertTrue(hasArtistTier);
        assertTrue(hasSharedThemesTier);
        assertTrue(hasAllLangFallback);
    }

    @Test
    public void deduplicatesSourceAndSeenItemsAndRanksByRelevance() {
        Tag parody = new Tag("blue archive", 2400, 10, TagType.PARODY, TagStatus.DEFAULT);
        Tag rareTag = new Tag("halo", 1500, 15, TagType.TAG, TagStatus.DEFAULT);
        Tag stockings = new Tag("stockings", 55000, 14, TagType.TAG, TagStatus.DEFAULT);
        Tag avoided = new Tag("guro", 4000, 99, TagType.TAG, TagStatus.AVOIDED);

        RelatedQueryPlanner.Plan plan = RelatedQueryPlanner.buildPlan(
            100,
            Arrays.asList(parody, rareTag, stockings),
            Language.ENGLISH,
            Language.ALL,
            Collections.singletonList(avoided)
        );

        FakeGallery selfItem = new FakeGallery(100, Language.ENGLISH, parody, rareTag);
        FakeGallery lowMatch = new FakeGallery(101, Language.JAPANESE, stockings);
        FakeGallery highMatch = new FakeGallery(102, Language.ENGLISH, parody, rareTag, stockings);
        FakeGallery duplicateHigh = new FakeGallery(102, Language.ENGLISH, parody, rareTag);
        FakeGallery blacklisted = new FakeGallery(103, Language.ENGLISH, parody, avoided);

        Set<Integer> seen = new HashSet<>();
        seen.add(100);

        List<FakeGallery> ranked = RelatedQueryPlanner.filterAndRankCandidates(
            plan,
            Arrays.asList(selfItem, lowMatch, highMatch, duplicateHigh, blacklisted),
            seen,
            true,
            FAKE_ADAPTER
        );

        assertEquals(2, ranked.size());
        assertEquals(102, ranked.get(0).id);
        assertEquals(101, ranked.get(1).id);
        assertFalse(ranked.stream().anyMatch(g -> g.id == 100 || g.id == 103));
    }
}
