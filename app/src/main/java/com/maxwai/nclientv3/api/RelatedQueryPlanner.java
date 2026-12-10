package com.maxwai.nclientv3.api;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.Language;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-JVM tag-weighted multi-tier recommendation planner and relevance re-ranker
 * for generating 4+ rich pages (~100+ unique items) of related galleries.
 */
public final class RelatedQueryPlanner {

    private static final int UNKNOWN_TAG_COUNT_FALLBACK = 500;
    private static final int MAX_AVOIDED_QUERY_TAGS = 12;
    private static final double LANGUAGE_MATCH_BONUS = 0.35;

    private static final Set<String> BOILERPLATE_STOP_LIST = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "translated",
        "english",
        "japanese",
        "chinese",
        "doujinshi",
        "manga",
        "misc",
        "artistcg",
        "gamecg",
        "imageset",
        "western",
        "non-h",
        "mosaic censorship",
        "full censorship",
        "sole female",
        "sole male",
        "digital",
        "tankoubon",
        "rewrite",
        "multi-work series",
        "story arc",
        "incomplete",
        "sample",
        "replaced"
    )));

    public static final class QueryTier {
        public final int tierNumber;
        @NonNull
        public final String label;
        @NonNull
        public final String query;
        public final int maxPages;

        public QueryTier(int tierNumber, @NonNull String label, @NonNull String query, int maxPages) {
            this.tierNumber = tierNumber;
            this.label = label;
            this.query = query;
            this.maxPages = maxPages;
        }
    }

    public static final class WeightedTag {
        @NonNull
        public final Tag tag;
        public final double weight;

        public WeightedTag(@NonNull Tag tag, double weight) {
            this.tag = tag;
            this.weight = weight;
        }
    }

    public static final class Plan {
        public final int sourceGalleryId;
        @NonNull
        public final Language preferredLanguage;
        @NonNull
        public final List<QueryTier> tiers;
        @NonNull
        public final Map<String, Double> tagWeights;
        @NonNull
        public final Set<String> avoidedTagKeys;

        Plan(
            int sourceGalleryId,
            @NonNull Language preferredLanguage,
            @NonNull List<QueryTier> tiers,
            @NonNull Map<String, Double> tagWeights,
            @NonNull Set<String> avoidedTagKeys
        ) {
            this.sourceGalleryId = sourceGalleryId;
            this.preferredLanguage = preferredLanguage;
            this.tiers = Collections.unmodifiableList(tiers);
            this.tagWeights = Collections.unmodifiableMap(tagWeights);
            this.avoidedTagKeys = Collections.unmodifiableSet(avoidedTagKeys);
        }
    }

    public interface CandidateAdapter<T> {
        int getId(@NonNull T item);

        @Nullable
        Language getLanguage(@NonNull T item);

        @Nullable
        Collection<Tag> getTags(@NonNull T item);
    }

    private static final class ScoredCandidate<T> {
        final T item;
        final double score;
        final int order;

        ScoredCandidate(T item, double score, int order) {
            this.item = item;
            this.score = score;
            this.order = order;
        }
    }

    private RelatedQueryPlanner() {
    }

    public static boolean isBoilerplate(@Nullable Tag tag) {
        if (tag == null || tag.getName() == null) return true;
        String lower = tag.getName().trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return true;
        TagType type = tag.getType();
        if (type == TagType.LANGUAGE || type == TagType.CATEGORY || type == TagType.UNKNOWN) {
            return true;
        }
        return BOILERPLATE_STOP_LIST.contains(lower);
    }

    @NonNull
    public static String tagKey(@NonNull Tag tag) {
        String single = tag.getType() == null ? "" : tag.getType().getSingle();
        String name = tag.getName() == null ? "" : tag.getName().trim().toLowerCase(Locale.ROOT);
        return single + ":" + name;
    }

    public static double computeTagWeight(@Nullable Tag tag) {
        if (tag == null || isBoilerplate(tag)) return 0.0;
        TagType type = tag.getType();
        String lowerName = tag.getName().trim().toLowerCase(Locale.ROOT);

        double typeMultiplier;
        if (type == TagType.PARODY) {
            if ("original".equals(lowerName)) return 0.0;
            typeMultiplier = 4.2;
        } else if (type == TagType.CHARACTER) {
            typeMultiplier = 4.0;
        } else if (type == TagType.ARTIST) {
            typeMultiplier = 3.8;
        } else if (type == TagType.GROUP) {
            typeMultiplier = 3.2;
        } else if (type == TagType.TAG) {
            typeMultiplier = 2.2;
        } else {
            return 0.0;
        }

        int effectiveCount = tag.getCount() > 0 ? tag.getCount() : UNKNOWN_TAG_COUNT_FALLBACK;
        double idf = 1.0 / Math.log(effectiveCount + 2.0);
        return typeMultiplier * idf;
    }

    @NonNull
    public static Plan buildPlan(
        int sourceGalleryId,
        @Nullable Collection<Tag> sourceTags,
        @Nullable Language sourceLanguage,
        @Nullable Language userOnlyLanguage,
        @Nullable Collection<Tag> globalAvoidedTags
    ) {
        List<WeightedTag> parodies = new ArrayList<>();
        List<WeightedTag> characters = new ArrayList<>();
        List<WeightedTag> artists = new ArrayList<>();
        List<WeightedTag> groups = new ArrayList<>();
        List<WeightedTag> contentTags = new ArrayList<>();
        Map<String, Double> weightMap = new HashMap<>();

        if (sourceTags != null) {
            for (Tag tag : sourceTags) {
                double weight = computeTagWeight(tag);
                if (weight <= 0.0) continue;
                String key = tagKey(tag);
                weightMap.put(key, Math.max(weight, weightMap.getOrDefault(key, 0.0)));

                WeightedTag wt = new WeightedTag(tag, weight);
                TagType type = tag.getType();
                if (type == TagType.PARODY) parodies.add(wt);
                else if (type == TagType.CHARACTER) characters.add(wt);
                else if (type == TagType.ARTIST) artists.add(wt);
                else if (type == TagType.GROUP) groups.add(wt);
                else if (type == TagType.TAG) contentTags.add(wt);
            }
        }

        Comparator<WeightedTag> byWeightDesc = (a, b) -> {
            int cmp = Double.compare(b.weight, a.weight);
            if (cmp != 0) return cmp;
            return Integer.compare(a.tag.getCount(), b.tag.getCount());
        };
        parodies.sort(byWeightDesc);
        characters.sort(byWeightDesc);
        artists.sort(byWeightDesc);
        groups.sort(byWeightDesc);
        contentTags.sort(byWeightDesc);

        Language effectiveUserLang = normalizeLanguage(userOnlyLanguage);
        Language effectiveSourceLang = normalizeLanguage(sourceLanguage);
        Language preferredLang = effectiveUserLang != Language.ALL ? effectiveUserLang : effectiveSourceLang;
        boolean strictUserLang = effectiveUserLang != Language.ALL;

        Set<String> avoidedKeys = new HashSet<>();
        List<String> avoidedClauses = new ArrayList<>();
        if (globalAvoidedTags != null) {
            for (Tag t : globalAvoidedTags) {
                if (t == null || t.getName() == null || t.getName().trim().isEmpty()) continue;
                avoidedKeys.add(tagKey(t));
                if (avoidedClauses.size() < MAX_AVOIDED_QUERY_TAGS) {
                    avoidedClauses.add(t.toQueryTag(TagStatus.AVOIDED));
                }
            }
        }

        List<WeightedTag> identityAnchors = new ArrayList<>();
        if (!parodies.isEmpty()) identityAnchors.add(parodies.get(0));
        if (!characters.isEmpty()) identityAnchors.add(characters.get(0));
        if (!artists.isEmpty()) identityAnchors.add(artists.get(0));
        if (!groups.isEmpty()) identityAnchors.add(groups.get(0));
        identityAnchors.sort(byWeightDesc);

        List<QueryTier> tiers = new ArrayList<>();
        LinkedHashSet<String> seenQueries = new LinkedHashSet<>();

        Tag primaryAnchor = identityAnchors.isEmpty() ? null : identityAnchors.get(0).tag;
        Tag topTag1 = contentTags.size() > 0 ? contentTags.get(0).tag : null;
        Tag topTag2 = contentTags.size() > 1 ? contentTags.get(1).tag : null;
        Tag topTag3 = contentTags.size() > 2 ? contentTags.get(2).tag : null;

        if (primaryAnchor != null && topTag1 != null) {
            List<String> clauses = new ArrayList<>();
            clauses.add(primaryAnchor.toQueryTag(TagStatus.ACCEPTED));
            clauses.add(topTag1.toQueryTag(TagStatus.ACCEPTED));
            addTierIfNew(tiers, seenQueries, 1, "Exact match",
                assembleQuery(clauses, preferredLang, avoidedClauses), 4);
        }

        if (!parodies.isEmpty()) {
            addTierIfNew(tiers, seenQueries, 2, "Same parody",
                assembleQuery(Collections.singletonList(parodies.get(0).tag.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses), 5);
        }
        if (!characters.isEmpty()) {
            addTierIfNew(tiers, seenQueries, 2, "Same character",
                assembleQuery(Collections.singletonList(characters.get(0).tag.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses), 4);
        }
        if (!artists.isEmpty()) {
            addTierIfNew(tiers, seenQueries, 2, "Same artist",
                assembleQuery(Collections.singletonList(artists.get(0).tag.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses), 5);
        } else if (!groups.isEmpty()) {
            addTierIfNew(tiers, seenQueries, 2, "Same group",
                assembleQuery(Collections.singletonList(groups.get(0).tag.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses), 4);
        }

        if (topTag1 != null && topTag2 != null) {
            List<String> pair = Arrays.asList(
                topTag1.toQueryTag(TagStatus.ACCEPTED),
                topTag2.toQueryTag(TagStatus.ACCEPTED)
            );
            addTierIfNew(tiers, seenQueries, 3, "Shared themes",
                assembleQuery(pair, preferredLang, avoidedClauses), 5);
        }
        if (topTag1 != null && topTag3 != null) {
            List<String> pairAlt = Arrays.asList(
                topTag1.toQueryTag(TagStatus.ACCEPTED),
                topTag3.toQueryTag(TagStatus.ACCEPTED)
            );
            addTierIfNew(tiers, seenQueries, 3, "Shared themes",
                assembleQuery(pairAlt, preferredLang, avoidedClauses), 4);
        }

        if (topTag1 != null) {
            addTierIfNew(tiers, seenQueries, 4, "Broad discovery",
                assembleQuery(Collections.singletonList(topTag1.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses), 6);
        }
        if (topTag2 != null) {
            addTierIfNew(tiers, seenQueries, 4, "Broad discovery",
                assembleQuery(Collections.singletonList(topTag2.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses), 6);
        }

        if (!strictUserLang && preferredLang != Language.ALL) {
            if (!parodies.isEmpty()) {
                addTierIfNew(tiers, seenQueries, 4, "All languages",
                    assembleQuery(Collections.singletonList(parodies.get(0).tag.toQueryTag(TagStatus.ACCEPTED)),
                        Language.ALL, avoidedClauses), 4);
            } else if (topTag1 != null) {
                addTierIfNew(tiers, seenQueries, 4, "All languages",
                    assembleQuery(Collections.singletonList(topTag1.toQueryTag(TagStatus.ACCEPTED)),
                        Language.ALL, avoidedClauses), 5);
            }
        }

        return new Plan(sourceGalleryId, preferredLang, tiers, weightMap, avoidedKeys);
    }

    public static <T> double scoreCandidate(
        @NonNull Plan plan,
        @Nullable Language candidateLanguage,
        @Nullable Collection<Tag> candidateTags
    ) {
        double score = 0.0;
        int overlapCount = 0;
        int tagCount = 0;

        if (candidateTags != null) {
            for (Tag tag : candidateTags) {
                if (tag == null) continue;
                tagCount++;
                Double w = plan.tagWeights.get(tagKey(tag));
                if (w != null && w > 0.0) {
                    score += w;
                    overlapCount++;
                }
            }
        }

        if (overlapCount > 0) {
            score += (overlapCount * 0.25) / Math.sqrt(tagCount + 1.0);
        }

        if (plan.preferredLanguage != Language.ALL && candidateLanguage == plan.preferredLanguage) {
            score += LANGUAGE_MATCH_BONUS;
        }
        return score;
    }

    @NonNull
    public static <T> List<T> filterAndRankCandidates(
        @NonNull Plan plan,
        @NonNull List<T> candidates,
        @NonNull Set<Integer> seenIds,
        boolean removeAvoided,
        @NonNull CandidateAdapter<T> adapter
    ) {
        List<ScoredCandidate<T>> scored = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            T item = candidates.get(i);
            if (item == null) continue;
            int id = adapter.getId(item);
            if (id <= 0 || id == plan.sourceGalleryId || seenIds.contains(id)) {
                continue;
            }
            Collection<Tag> tags = adapter.getTags(item);
            if (removeAvoided && hasAvoidedTag(plan, tags)) {
                continue;
            }
            seenIds.add(id);
            double score = scoreCandidate(plan, adapter.getLanguage(item), tags);
            scored.add(new ScoredCandidate<>(item, score, i));
        }

        scored.sort((a, b) -> {
            int cmp = Double.compare(b.score, a.score);
            if (cmp != 0) return cmp;
            return Integer.compare(a.order, b.order);
        });

        List<T> result = new ArrayList<>(scored.size());
        for (ScoredCandidate<T> sc : scored) {
            result.add(sc.item);
        }
        return result;
    }

    private static boolean hasAvoidedTag(@NonNull Plan plan, @Nullable Collection<Tag> tags) {
        if (tags == null || plan.avoidedTagKeys.isEmpty()) return false;
        for (Tag t : tags) {
            if (t != null && plan.avoidedTagKeys.contains(tagKey(t))) {
                return true;
            }
        }
        return false;
    }

    private static void addTierIfNew(
        @NonNull List<QueryTier> tiers,
        @NonNull LinkedHashSet<String> seenQueries,
        int tierNumber,
        @NonNull String label,
        @NonNull String query,
        int maxPages
    ) {
        String trimmed = query.trim();
        if (trimmed.isEmpty() || !seenQueries.add(trimmed)) return;
        tiers.add(new QueryTier(tierNumber, label, trimmed, maxPages));
    }

    @NonNull
    private static String assembleQuery(
        @NonNull List<String> positiveClauses,
        @NonNull Language lang,
        @NonNull List<String> avoidedClauses
    ) {
        StringBuilder sb = new StringBuilder();
        for (String clause : positiveClauses) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(clause);
        }
        String langClause = languageQueryClause(lang);
        if (langClause != null) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(langClause);
        }
        for (String avoided : avoidedClauses) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(avoided);
        }
        return sb.toString();
    }

    @Nullable
    private static String languageQueryClause(@NonNull Language language) {
        switch (language) {
            case ENGLISH:
                return "language:\"english\"";
            case JAPANESE:
                return "language:\"japanese\"";
            case CHINESE:
                return "language:\"chinese\"";
            case ALL:
            case UNKNOWN:
            default:
                return null;
        }
    }

    @NonNull
    private static Language normalizeLanguage(@Nullable Language language) {
        if (language == null || language == Language.UNKNOWN) {
            return Language.ALL;
        }
        return language;
    }
}
