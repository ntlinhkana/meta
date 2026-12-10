package com.maxwai.nclientv3.utility;

import androidx.annotation.NonNull;

import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.TagStatus;
import com.maxwai.nclientv3.api.enums.TagType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-JVM onboarding rules and curated starter tag descriptors (real nhentai tag IDs)
 * so first-launch Step 4 works immediately even before ScrapeTags finishes downloading tags.json.
 */
public final class OnboardingDefaults {
    public static final int SCROLL_MODE_PAGED = 0;
    public static final int SCROLL_MODE_VERTICAL = 1;
    public static final int SCROLL_MODE_WEBTOON = 2;

    public static final class StarterTagSpec {
        public final int id;
        @NonNull
        public final String name;
        public final int count;

        StarterTagSpec(int id, @NonNull String name, int count) {
            this.id = id;
            this.name = name;
            this.count = count;
        }
    }

    private static final List<StarterTagSpec> STARTER_SPECS;

    static {
        List<StarterTagSpec> specs = new ArrayList<>();
        specs.add(new StarterTagSpec(35762, "sole female", 206097));
        specs.add(new StarterTagSpec(35763, "sole male", 184731));
        specs.add(new StarterTagSpec(20905, "full color", 82512));
        specs.add(new StarterTagSpec(8739, "story arc", 25578));
        specs.add(new StarterTagSpec(8693, "uncensored", 23142));
        specs.add(new StarterTagSpec(50585, "webtoon", 7503));
        specs.add(new StarterTagSpec(10988, "anthology", 12192));
        specs.add(new StarterTagSpec(23237, "tankoubon", 38502));
        specs.add(new StarterTagSpec(21572, "multi-work series", 55188));
        specs.add(new StarterTagSpec(19954, "yuri", 34121));
        specs.add(new StarterTagSpec(23895, "yaoi", 63843));
        specs.add(new StarterTagSpec(8010, "group", 117000));
        specs.add(new StarterTagSpec(27473, "mosaic censorship", 66261));
        specs.add(new StarterTagSpec(8368, "full censorship", 35422));
        specs.add(new StarterTagSpec(8653, "netorare", 43801));
        specs.add(new StarterTagSpec(27217, "guro", 5507));
        specs.add(new StarterTagSpec(2820, "scat", 10000));
        STARTER_SPECS = Collections.unmodifiableList(specs);
    }

    private OnboardingDefaults() {
    }

    @NonNull
    public static List<StarterTagSpec> getStarterTagSpecs() {
        return STARTER_SPECS;
    }

    @NonNull
    public static List<Tag> createStarterTags() {
        List<Tag> out = new ArrayList<>(STARTER_SPECS.size());
        for (StarterTagSpec spec : STARTER_SPECS) {
            out.add(new Tag(spec.name, spec.count, spec.id, TagType.TAG, TagStatus.DEFAULT));
        }
        return out;
    }

    public static int clampScrollMode(int rawMode) {
        return Math.max(SCROLL_MODE_PAGED, Math.min(SCROLL_MODE_WEBTOON, rawMode));
    }

    public static int clampColumnCount(int rawColumns) {
        return Math.max(1, Math.min(4, rawColumns));
    }

    /**
     * Direction (LTR vs RTL) is only relevant when Paged (horizontal) mode is selected.
     */
    public static boolean shouldShowDirectionSelector(int scrollMode) {
        return clampScrollMode(scrollMode) == SCROLL_MODE_PAGED;
    }
}
