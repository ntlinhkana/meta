package com.maxwai.nclientv3.utility;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.components.TagList;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Deterministic, O(1) metadata & tag presentation helpers for Gallery Detail and Manga Reader.
 *
 * Avoids arbitrary per-category tag coloring: standard tags stay calm and neutral, while
 * accents apply strictly to curated Format tags, curated Content-Warning tags, or user-AVOIDED tags.
 */
public final class GalleryTagClassifier {
    public static final String FALLBACK_CREATOR = "Jane Doe";

    public enum TagVisualTone {
        NEUTRAL,
        FORMAT,
        WARNING,
        AVOIDED
    }

    private static final Set<String> FORMAT_TAGS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "full color",
        "webtoon",
        "animated",
        "uncensored"
    )));

    private static final Set<String> WARNING_TAGS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "guro",
        "scat",
        "insect",
        "snuff",
        "ryona",
        "cannibalism",
        "gore",
        "amputee",
        "necrophilia",
        "bestiality"
    )));

    private GalleryTagClassifier() {
    }

    @NonNull
    public static TagVisualTone classify(@Nullable String rawTagName, @Nullable TagStatus status) {
        if (status == TagStatus.AVOIDED) {
            return TagVisualTone.AVOIDED;
        }
        if (rawTagName == null) {
            return TagVisualTone.NEUTRAL;
        }
        String normalized = rawTagName.trim().toLowerCase(Locale.US);
        if (normalized.isEmpty()) {
            return TagVisualTone.NEUTRAL;
        }
        if (WARNING_TAGS.contains(normalized)) {
            return TagVisualTone.WARNING;
        }
        if (FORMAT_TAGS.contains(normalized)) {
            return TagVisualTone.FORMAT;
        }
        return TagVisualTone.NEUTRAL;
    }

    @NonNull
    public static TagVisualTone classify(@Nullable Tag tag) {
        if (tag == null) return TagVisualTone.NEUTRAL;
        return classify(tag.getName(), tag.getStatus());
    }

    /**
     * Resolves creator display text once in O(1): primary ARTIST -> primary GROUP -> "Jane Doe".
     */
    @NonNull
    public static String resolveCreator(@Nullable TagList tags) {
        String artistOrGroup = resolveArtistOrGroup(tags);
        return artistOrGroup != null ? artistOrGroup : FALLBACK_CREATOR;
    }

    /**
     * Resolves primary ARTIST -> primary GROUP, returning null when neither is present.
     */
    @Nullable
    public static String resolveArtistOrGroup(@Nullable TagList tags) {
        if (tags == null) return null;
        String artist = firstFormattedName(tags.retrieveForType(TagType.ARTIST));
        if (artist != null) return artist;
        return firstFormattedName(tags.retrieveForType(TagType.GROUP));
    }

    @Nullable
    private static String firstFormattedName(@Nullable List<Tag> list) {
        if (list == null || list.isEmpty()) return null;
        for (Tag t : list) {
            if (t == null || t.getName() == null) continue;
            String trimmed = t.getName().trim();
            if (!trimmed.isEmpty()) return formatDisplayName(trimmed);
        }
        return null;
    }

    @NonNull
    public static String formatDisplayName(@NonNull String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return trimmed;
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean capNext = true;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (capNext && Character.isLetter(c)) {
                sb.append(Character.toUpperCase(c));
                capNext = false;
            } else {
                sb.append(c);
                capNext = (c == ' ' || c == '-' || c == '/');
            }
        }
        return sb.toString();
    }

    @NonNull
    public static String formatCompactCount(int count) {
        if (count >= 1_000_000) {
            return String.format(Locale.US, "%.1fM", count / 1_000_000f);
        }
        if (count >= 10_000) {
            return String.format(Locale.US, "%dk", count / 1000);
        }
        if (count >= 1_000) {
            return String.format(Locale.US, "%.1fk", count / 1000f);
        }
        return Integer.toString(Math.max(0, count));
    }
}
