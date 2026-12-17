package com.kana.meta.core.model

import androidx.compose.runtime.Immutable
import com.kana.meta.data.archive.LocalContainerFormat

@Immutable
data class Size(
    val width: Int = 0,
    val height: Int = 0
)

@Immutable
data class Tag(
    val id: Int,
    val name: String,
    val count: Int = 0,
    val type: TagType = TagType.TAG,
    val status: TagStatus = TagStatus.DEFAULT,
    val online: Boolean = false
) {
    fun toQueryTag(overrideStatus: TagStatus = status): String {
        val prefix = if (overrideStatus == TagStatus.AVOIDED) "-" else ""
        val typePrefix = if (type.single.isNotEmpty()) "${type.single}:" else ""
        return "$prefix$typePrefix\"$name\""
    }
}

@Immutable
data class TagList(
    val tagsByType: Map<TagType, List<Tag>> = emptyMap()
) {
    val allTags: List<Tag> by lazy {
        tagsByType.values.flatten()
    }

    fun forType(type: TagType): List<Tag> = tagsByType[type].orEmpty()

    fun isEmpty(): Boolean {
        if (tagsByType.isEmpty()) return true
        for (bucket in tagsByType.values) {
            if (bucket.isNotEmpty()) return false
        }
        return true
    }

    fun hasAnyId(ids: Set<Int>): Boolean {
        if (ids.isEmpty() || tagsByType.isEmpty()) return false
        for (bucket in tagsByType.values) {
            for (i in bucket.indices) {
                if (ids.contains(bucket[i].id)) return true
            }
        }
        return false
    }

    fun language(): Language {
        val langTags = forType(TagType.LANGUAGE)
        for (tag in langTags) {
            when {
                tag.id == SpecialTagIds.LANGUAGE_ENGLISH || tag.name.equals("english", true) -> return Language.ENGLISH
                tag.id == SpecialTagIds.LANGUAGE_CHINESE || tag.name.equals("chinese", true) -> return Language.CHINESE
                tag.id == SpecialTagIds.LANGUAGE_JAPANESE || tag.name.equals("japanese", true) -> return Language.JAPANESE
            }
        }
        return Language.UNKNOWN
    }

    fun primaryParody(): String? {
        val parodies = forType(TagType.PARODY)
        if (parodies.isEmpty()) return null
        val first = parodies.firstOrNull { it.name.isNotBlank() }?.name?.trim() ?: return null
        return if (first.equals("original", ignoreCase = true)) "Original" else formatTagTitleCase(first)
    }

    fun primaryArtistOrGroup(): String? {
        val artist = forType(TagType.ARTIST).firstOrNull { it.name.isNotBlank() }?.name?.trim()
        if (!artist.isNullOrEmpty()) return formatTagTitleCase(artist)
        val group = forType(TagType.GROUP).firstOrNull { it.name.isNotBlank() }?.name?.trim()
        return if (!group.isNullOrEmpty()) formatTagTitleCase(group) else null
    }

    fun creatorAndGroupDisplay(): String? {
        val group = forType(TagType.GROUP)
            .firstOrNull { it.name.isNotBlank() }
            ?.name?.trim()
            ?.let(::formatTagTitleCase)
        val artist = forType(TagType.ARTIST)
            .firstOrNull { it.name.isNotBlank() }
            ?.name?.trim()
            ?.let(::formatTagTitleCase)
        return when {
            !group.isNullOrEmpty() && !artist.isNullOrEmpty() -> {
                if (group.equals(artist, ignoreCase = true)) artist else "$group · $artist"
            }
            !group.isNullOrEmpty() -> group
            !artist.isNullOrEmpty() -> artist
            else -> null
        }
    }

    companion object {
        private val TAG_COUNT_DESC_COMPARATOR = Comparator<Tag> { a, b ->
            b.count.compareTo(a.count)
        }

        fun fromFlatList(tags: Collection<Tag>): TagList {
            if (tags.isEmpty()) return TagList()
            val grouped = LinkedHashMap<TagType, ArrayList<Tag>>(TagType.entries.size)
            for (tag in tags) {
                val bucket = grouped[tag.type] ?: ArrayList<Tag>(4).also { grouped[tag.type] = it }
                var duplicate = false
                for (i in 0 until bucket.size) {
                    val existing = bucket[i]
                    if (existing.id == tag.id && existing.name.equals(tag.name, ignoreCase = true)) {
                        duplicate = true
                        break
                    }
                }
                if (!duplicate) {
                    bucket.add(tag)
                }
            }
            for (bucket in grouped.values) {
                if (bucket.size > 1) {
                    bucket.sortWith(TAG_COUNT_DESC_COMPARATOR)
                }
            }
            return TagList(grouped)
        }

        private fun formatTagTitleCase(raw: String): String {
            val sb = StringBuilder(raw.length)
            var capNext = true
            for (c in raw) {
                if (capNext && c.isLetter()) {
                    sb.append(c.uppercaseChar())
                    capNext = false
                } else {
                    sb.append(c)
                    capNext = (c == ' ' || c == '-' || c == '/')
                }
            }
            return sb.toString()
        }
    }
}

@Immutable
data class Page(
    val index: Int,
    val imageUrl: String,
    val thumbUrl: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val localPath: String? = null
)

@Immutable
data class GallerySummary(
    val id: Int,
    val mediaId: Int = 0,
    val title: String,
    val thumbnailUrl: String,
    val pageCount: Int = 0,
    val language: Language = Language.UNKNOWN,
    val tags: TagList = TagList(),
    val statusName: String? = null,
    val statusColorArgb: Int? = null,
    val isLocal: Boolean = false,
    val localFolderPath: String? = null,
    val needsHydration: Boolean = false,
    val searchTitles: String = "",
    val formatBadge: String? = null,
    val titlePretty: String = "",
    val titleEnglish: String = "",
    val titleJapanese: String = "",
    val rawTagIds: Set<Int> = emptySet()
) {
    val authorDisplay: String?
        get() = tags.creatorAndGroupDisplay()

    val parodyDisplay: String?
        get() = tags.primaryParody()

    fun resolvePreferredTitle(preferred: TitleType): String {
        val candidates = when (preferred) {
            TitleType.PRETTY -> listOf(titlePretty, titleEnglish, titleJapanese)
            TitleType.ENGLISH -> listOf(titleEnglish, titlePretty, titleJapanese)
            TitleType.JAPANESE -> listOf(titleJapanese, titlePretty, titleEnglish)
        }
        return candidates.firstOrNull { it.trim().length > 2 }?.trim()
            ?: candidates.firstOrNull { it.isNotBlank() }?.trim()
            ?: title.takeIf { it.isNotBlank() }
            ?: "Gallery #$id"
    }

    fun withPreferredTitle(preferred: TitleType): GallerySummary {
        if (titlePretty.isBlank() && titleEnglish.isBlank() && titleJapanese.isBlank()) {
            return this
        }
        val nextTitle = resolvePreferredTitle(preferred)
        return if (nextTitle == title) this else copy(title = nextTitle)
    }

    companion object {
        fun combineSearchTitles(vararg titles: String?): String {
            if (titles.isEmpty()) return ""
            val seen = LinkedHashSet<String>(titles.size)
            val sb = StringBuilder(96)
            for (raw in titles) {
                if (raw.isNullOrBlank()) continue
                val parts = raw.split('|')
                for (part in parts) {
                    val trimmed = part.trim()
                    if (trimmed.isEmpty()) continue
                    if (seen.add(trimmed.lowercase())) {
                        if (sb.isNotEmpty()) sb.append(" | ")
                        sb.append(trimmed)
                    }
                }
            }
            return sb.toString()
        }
    }
}

@Immutable
data class GalleryDetail(
    val id: Int,
    val mediaId: Int,
    val titlePretty: String,
    val titleEnglish: String,
    val titleJapanese: String,
    val favoriteCount: Int,
    val uploadDateMillis: Long,
    val pageCount: Int,
    val coverUrl: String,
    val thumbnailUrl: String,
    val pages: List<Page>,
    val tags: TagList,
    val language: Language,
    val related: List<GallerySummary> = emptyList(),
    val onlineFavorite: Boolean = false,
    val isLocal: Boolean = false,
    val localFolderPath: String? = null,
    val maxSize: Size = Size(),
    val minSize: Size = Size(),
    val commentCount: Int = -1
) {
    fun displayTitle(preferred: TitleType = TitleType.PRETTY): String {
        val candidates = when (preferred) {
            TitleType.PRETTY -> listOf(titlePretty, titleEnglish, titleJapanese)
            TitleType.ENGLISH -> listOf(titleEnglish, titlePretty, titleJapanese)
            TitleType.JAPANESE -> listOf(titleJapanese, titlePretty, titleEnglish)
        }
        return candidates.firstOrNull { it.trim().length > 2 }?.trim()
            ?: candidates.firstOrNull { it.isNotBlank() }?.trim()
            ?: "Gallery #$id"
    }

    fun toSummary(preferred: TitleType = TitleType.PRETTY): GallerySummary = GallerySummary(
        id = id,
        mediaId = mediaId,
        title = displayTitle(preferred),
        thumbnailUrl = thumbnailUrl.ifBlank { coverUrl },
        pageCount = pageCount,
        language = language,
        tags = tags,
        isLocal = isLocal,
        localFolderPath = localFolderPath,
        searchTitles = GallerySummary.combineSearchTitles(titlePretty, titleEnglish, titleJapanese),
        titlePretty = titlePretty,
        titleEnglish = titleEnglish,
        titleJapanese = titleJapanese
    )
}

interface SortableLocalItem {
    val sortTitle: String
    val sortDateMillis: Long
    val sortPageCount: Int
    val sortArtist: String
    val sortGroup: String
}

@Immutable
data class LocalGalleryItem(
    val id: Int,
    val folderPath: String,
    val folderName: String,
    val title: String,
    val coverFilePath: String,
    val pageFiles: List<Page>,
    val uploadDateMillis: Long,
    val lastModifiedMillis: Long,
    val favoriteCount: Int,
    val tags: TagList,
    val language: Language,
    val hasNomediaMetadata: Boolean,
    val detail: GalleryDetail?,
    override val sortTitle: String,
    override val sortDateMillis: Long,
    override val sortPageCount: Int,
    override val sortArtist: String,
    override val sortGroup: String,
    val totalSizeBytes: Long = 0L,
    val containerFormat: LocalContainerFormat = LocalContainerFormat.FOLDER
) : SortableLocalItem {
    fun toSummary(): GallerySummary = GallerySummary(
        id = id,
        mediaId = detail?.mediaId ?: 0,
        title = title,
        thumbnailUrl = coverFilePath,
        pageCount = pageFiles.size,
        language = language,
        tags = tags,
        isLocal = true,
        localFolderPath = folderPath,
        searchTitles = GallerySummary.combineSearchTitles(
            detail?.titlePretty,
            detail?.titleEnglish,
            detail?.titleJapanese,
            title,
            folderName
        ),
        formatBadge = containerFormat.badgeLabel,
        titlePretty = detail?.titlePretty?.takeIf { it.isNotBlank() } ?: title,
        titleEnglish = detail?.titleEnglish.orEmpty(),
        titleJapanese = detail?.titleJapanese.orEmpty()
    )
}

@Immutable
data class Ranges(
    val fromPage: Int = UNDEFINED,
    val toPage: Int = UNDEFINED,
    val fromDate: Int = UNDEFINED,
    val fromDateUnit: TimeUnit? = null,
    val toDate: Int = UNDEFINED,
    val toDateUnit: TimeUnit? = null
) {
    enum class TimeUnit(val label: String, val code: Char) {
        HOUR("Hours", 'h'),
        DAY("Days", 'd'),
        WEEK("Weeks", 'w'),
        MONTH("Months", 'm'),
        YEAR("Years", 'y')
    }

    val isDefault: Boolean
        get() = fromPage == UNDEFINED && toPage == UNDEFINED && fromDate == UNDEFINED && toDate == UNDEFINED

    fun toQuery(): String {
        val sb = StringBuilder()
        if (fromPage != UNDEFINED && toPage != UNDEFINED && fromPage == toPage) {
            sb.append("pages:").append(fromPage).append(' ')
        } else {
            if (fromPage != UNDEFINED) sb.append("pages:>=").append(fromPage).append(' ')
            if (toPage != UNDEFINED) sb.append("pages:<=").append(toPage).append(' ')
        }
        if (fromDate != UNDEFINED && toDate != UNDEFINED && fromDate == toDate && fromDateUnit != null) {
            sb.append("uploaded:").append(fromDate).append(fromDateUnit.code)
        } else {
            if (fromDate != UNDEFINED && fromDateUnit != null) {
                sb.append("uploaded:>=").append(fromDate).append(fromDateUnit.code).append(' ')
            }
            if (toDate != UNDEFINED && toDateUnit != null) {
                sb.append("uploaded:<=").append(toDate).append(toDateUnit.code)
            }
        }
        return sb.toString().trim()
    }

    companion object {
        const val UNDEFINED: Int = -1
    }
}

@Immutable
data class CommentItem(
    val id: Int,
    val galleryId: Int,
    val posterId: Int,
    val posterUsername: String,
    val posterSlug: String,
    val posterAvatarUrl: String?,
    val isStaff: Boolean,
    val isSuperuser: Boolean,
    val postDateMillis: Long,
    val body: String
)

@Immutable
data class RecentFavoriteItem(
    val id: Int,
    val mediaId: Int,
    val title: String,
    val thumbnailUrl: String,
    val pageCount: Int
)

@Immutable
data class RecentCommentItem(
    val commentId: Int,
    val galleryId: Int,
    val galleryTitle: String,
    val galleryThumbUrl: String?,
    val postDateMillis: Long,
    val body: String
)

@Immutable
data class UserProfileData(
    val id: Int,
    val username: String,
    val slug: String,
    val avatarUrl: String?,
    val about: String,
    val joinDateMillis: Long,
    val isStaff: Boolean,
    val isSuperuser: Boolean,
    val favoriteTags: List<Tag>,
    val recentFavorites: List<RecentFavoriteItem>,
    val recentComments: List<RecentCommentItem>
)

@Immutable
data class TimestampedGallerySummary(
    val summary: GallerySummary,
    val timestampMillis: Long
)

@Immutable
data class ReadingStatus(
    val name: String,
    val colorArgb: Int
) {
    companion object {
        const val DEFAULT_NONE: String = "None"
    }
}

@Immutable
data class FeedPage(
    val galleries: List<GallerySummary>,
    val page: Int,
    val totalPages: Int
)

enum class GalleryDownloadFormat(
    val prefValue: String,
    val label: String,
    val fileExtension: String?
) {
    FOLDER("folder", "Folder (NClientV3)", null),
    CBZ("cbz", "CBZ Archive", "cbz"),
    ZIP("zip", "ZIP Archive", "zip");

    companion object {
        fun fromPrefValue(raw: String?): GalleryDownloadFormat {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.prefValue == cleaned } ?: FOLDER
        }
    }
}

enum class GalleryExportFormat(
    val prefValue: String,
    val label: String,
    val fileExtension: String
) {
    CBZ("cbz", "CBZ", "cbz"),
    ZIP("zip", "ZIP", "zip"),
    PDF("pdf", "PDF", "pdf");

    companion object {
        fun fromPrefValue(raw: String?): GalleryExportFormat {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.prefValue == cleaned } ?: ZIP
        }
    }
}

enum class AutoBackupFrequency(
    val prefValue: String,
    val label: String,
    val intervalMillis: Long
) {
    OFF("off", "Off", 0L),
    DAILY("daily", "Daily", 86_400_000L),
    WEEKLY("weekly", "Weekly", 7L * 86_400_000L),
    MONTHLY("monthly", "Monthly", 30L * 86_400_000L);

    companion object {
        fun fromPrefValue(raw: String?): AutoBackupFrequency {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.prefValue == cleaned } ?: OFF
        }
    }
}

@Immutable
data class ActiveDownloadState(
    val galleryId: Int,
    val title: String,
    val thumbnailUrl: String,
    val status: DownloadStatus,
    val downloadedPages: Int,
    val totalPages: Int,
    val rangeStart: Int = -1,
    val rangeEnd: Int = -1,
    val queueOrder: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Int = -1,
    val errorMessage: String? = null,
    val downloadFormat: GalleryDownloadFormat = GalleryDownloadFormat.FOLDER
) {
    val progressPercent: Int
        get() = if (totalPages <= 0) 0 else ((downloadedPages * 100) / totalPages).coerceIn(0, 100)
}
