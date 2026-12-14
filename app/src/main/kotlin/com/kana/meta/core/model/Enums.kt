package com.kana.meta.core.model

import java.util.Locale

enum class SortType(
    val urlAddition: String?,
    val prefValue: String,
    val displayLabel: String
) {
    RECENT_ALL_TIME(null, "recent", "Recent"),
    POPULAR_ALL_TIME("popular", "popular", "Popular"),
    POPULAR_WEEKLY("popular-week", "popular-week", "Weekly Popular"),
    POPULAR_DAILY("popular-today", "popular-today", "Daily Popular"),
    POPULAR_MONTH("popular-month", "popular-month", "Monthly Popular");

    companion object {
        fun findFromAddition(addition: String?): SortType {
            val normalized = addition?.trim().orEmpty()
            if (normalized.isEmpty()) return RECENT_ALL_TIME
            var bestMatch: SortType? = null
            var bestLen = -1
            for (sort in entries) {
                val url = sort.urlAddition
                if (url != null && normalized.contains(url) && url.length > bestLen) {
                    bestMatch = sort
                    bestLen = url.length
                }
            }
            return bestMatch ?: RECENT_ALL_TIME
        }

        fun fromPreferenceValue(raw: String?): SortType {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return RECENT_ALL_TIME
            return entries.firstOrNull { it.prefValue.equals(trimmed, ignoreCase = true) }
                ?: findFromAddition(trimmed)
        }

        fun fromLegacyOrdinal(ordinal: Int): SortType {
            return entries.getOrNull(ordinal) ?: RECENT_ALL_TIME
        }
    }
}

enum class Language(val displayName: String, val queryTag: String?) {
    ENGLISH("English", "language:\"english\""),
    CHINESE("Chinese", "language:\"chinese\""),
    JAPANESE("Japanese", "language:\"japanese\""),
    ALL("All Languages", null),
    UNKNOWN("Unknown", null);

    companion object {
        val selectable: List<Language> = listOf(ALL, ENGLISH, JAPANESE, CHINESE)

        fun fromOrdinal(ordinal: Int): Language {
            val resolved = entries.getOrNull(ordinal) ?: ALL
            return if (resolved == UNKNOWN) ALL else resolved
        }

        fun fromPrefName(raw: String?): Language {
            if (raw.isNullOrBlank()) return ALL
            val parsed = entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: ALL
            return if (parsed == UNKNOWN) ALL else parsed
        }
    }
}

enum class TagType(val id: Int, val single: String, val plural: String?) {
    UNKNOWN(0, "", null),
    PARODY(1, "parody", "parodies"),
    CHARACTER(2, "character", "characters"),
    TAG(3, "tag", "tags"),
    ARTIST(4, "artist", "artists"),
    GROUP(5, "group", "groups"),
    LANGUAGE(6, "language", null),
    CATEGORY(7, "category", null);

    companion object {
        fun fromId(id: Int): TagType = when (id) {
            0 -> UNKNOWN
            1 -> PARODY
            2 -> CHARACTER
            3 -> TAG
            4 -> ARTIST
            5 -> GROUP
            6 -> LANGUAGE
            7 -> CATEGORY
            else -> UNKNOWN
        }

        fun fromSingleName(name: String?): TagType {
            if (name.isNullOrEmpty()) return UNKNOWN
            return when (name) {
                "tag" -> TAG
                "parody" -> PARODY
                "character" -> CHARACTER
                "artist" -> ARTIST
                "group" -> GROUP
                "language" -> LANGUAGE
                "category" -> CATEGORY
                else -> when (name.trim().lowercase(Locale.ROOT)) {
                    "tag" -> TAG
                    "parody" -> PARODY
                    "character" -> CHARACTER
                    "artist" -> ARTIST
                    "group" -> GROUP
                    "language" -> LANGUAGE
                    "category" -> CATEGORY
                    else -> UNKNOWN
                }
            }
        }
    }
}

enum class TagStatus {
    DEFAULT,
    AVOIDED,
    ACCEPTED;

    fun nextCycle(): TagStatus = when (this) {
        DEFAULT -> ACCEPTED
        ACCEPTED -> AVOIDED
        AVOIDED -> DEFAULT
    }

    companion object {
        fun fromOrdinal(ordinal: Int): TagStatus = entries.getOrNull(ordinal) ?: DEFAULT
    }
}

enum class TitleType(val prefValue: String, val displayLabel: String) {
    PRETTY("pretty", "Pretty"),
    ENGLISH("english", "English"),
    JAPANESE("japanese", "Japanese");

    companion object {
        fun fromPrefValue(raw: String?): TitleType {
            return entries.firstOrNull { it.prefValue.equals(raw?.trim(), ignoreCase = true) } ?: PRETTY
        }
    }
}

enum class DataUsageType(val displayLabel: String) {
    NONE("None"),
    THUMBNAIL("Thumbnails"),
    FULL("Full");

    companion object {
        fun fromOrdinal(ordinal: Int): DataUsageType = entries.getOrNull(ordinal) ?: FULL
    }
}

enum class ReadingMode(val prefValue: Int, val displayLabel: String) {
    PAGED(0, "Paged"),
    VERTICAL(1, "Vertical"),
    WEBTOON(2, "Webtoon");

    companion object {
        fun fromPrefValue(raw: Int): ReadingMode = entries.getOrNull(raw.coerceIn(0, 2)) ?: PAGED
    }
}

enum class ThemeMode(val prefValue: String, val isDark: Boolean, val isAmoled: Boolean) {
    LIGHT("light", false, false),
    DARK("dark", true, false),
    AMOLED("black", true, true);

    companion object {
        fun fromPrefValue(raw: String?, blackFlag: Boolean = false): ThemeMode {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when {
                normalized == "light" -> LIGHT
                normalized == "black" -> AMOLED
                normalized == "dark" -> if (blackFlag) AMOLED else DARK
                blackFlag -> AMOLED
                else -> LIGHT
            }
        }
    }
}

enum class DownloadStatus {
    NOT_STARTED,
    DOWNLOADING,
    PAUSED,
    FINISHED,
    CANCELED
}

data class LocalSortConfig(
    val type: Type = Type.DATE,
    val descending: Boolean = true
) {
    enum class Type(val displayLabel: String) {
        TITLE("Title"),
        DATE("Date"),
        PAGE_COUNT("Page Count"),
        ARTIST("Artist"),
        GROUP("Group"),
        RANDOM("Random")
    }

    fun encode(): Int {
        val raw = type.ordinal and MASK_TYPE
        return if (descending) (raw or MASK_DESCENDING) else raw
    }

    companion object {
        const val MASK_DESCENDING: Int = -128
        private const val MASK_TYPE: Int = 127

        fun decode(encoded: Int): LocalSortConfig {
            val typeIndex = (encoded and MASK_TYPE) % Type.entries.size
            val desc = (encoded and MASK_DESCENDING) != 0
            return LocalSortConfig(Type.entries[typeIndex], desc)
        }
    }
}

object SpecialTagIds {
    const val LANGUAGE_JAPANESE: Int = 6346
    const val LANGUAGE_ENGLISH: Int = 12227
    const val LANGUAGE_CHINESE: Int = 29963
    const val INVALID_ID: Int = -1
}
