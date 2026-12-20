package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.archive.LocalContainerFormat
import java.io.File
import java.util.Collections
import java.util.Random

enum class TriStateFilterChipState(val code: Int) {
    OFF(0),
    INCLUDE(1),
    EXCLUDE(2);

    fun nextOnTap(): TriStateFilterChipState = when (this) {
        OFF -> INCLUDE
        INCLUDE -> OFF
        EXCLUDE -> OFF
    }

    fun nextOnLongPress(): TriStateFilterChipState = when (this) {
        OFF, INCLUDE -> EXCLUDE
        EXCLUDE -> OFF
    }
}

enum class LibraryProgressBucket(val label: String) {
    UNREAD("Unread"),
    IN_PROGRESS("In Progress"),
    COMPLETED("Completed");

    companion object {
        fun classify(resumePage: Int, totalPages: Int): LibraryProgressBucket =
            LibraryShelfCoreEngine.classifyProgressBucket(resumePage, totalPages)
    }
}

enum class LibraryLengthBucket(val label: String) {
    SHORT("Short <25P"),
    MEDIUM("Medium 25–80P"),
    LONG("Long 80P+");

    companion object {
        fun classify(pageCount: Int): LibraryLengthBucket =
            LibraryShelfCoreEngine.classifyLengthBucket(pageCount)
    }
}

enum class LibraryGroupBy(val storageKey: Int, val label: String) {
    NONE(0, "None"),
    ARTIST(1, "Artist"),
    GROUP(2, "Group / Circle"),
    PARODY(3, "Parody / Series"),
    CHARACTER(4, "Character"),
    CATEGORY(5, "Category"),
    LANGUAGE(6, "Language"),
    STORAGE_FOLDER(7, "Storage Folder");

    companion object {
        fun fromStorageKey(key: Int): LibraryGroupBy {
            return entries.firstOrNull { it.storageKey == key } ?: NONE
        }
    }
}

enum class LibraryDisplayMode(val storageKey: Int, val label: String, val subtitle: String) {
    COMFORTABLE(0, "Comfortable", "2-line title, creator, flag & parody"),
    COMPACT(1, "Compact", "1-line title with tighter metadata"),
    COVER_POSTER(2, "Cover Poster", "Edge-to-edge cover art with subtle overlay"),
    DETAILED_LIST(3, "Detailed List", "Full-width row with format, size & 1-tap resume");

    companion object {
        fun fromStorageKey(key: Int): LibraryDisplayMode {
            return entries.firstOrNull { it.storageKey == key } ?: COMFORTABLE
        }
    }
}

enum class SmartShelfPreset(val label: String) {
    UNREAD_SHORT("Unread Short Reads"),
    IN_PROGRESS("In Progress"),
    LONG_EPICS("Long Epics 80P+"),
    ARCHIVES_ONLY("Archives (CBZ / PDF)")
}

@Immutable
data class LibraryFilterState(
    val progress: Map<LibraryProgressBucket, TriStateFilterChipState> = emptyMap(),
    val formats: Map<LocalContainerFormat, TriStateFilterChipState> = emptyMap(),
    val languages: Map<Language, TriStateFilterChipState> = emptyMap(),
    val lengths: Map<LibraryLengthBucket, TriStateFilterChipState> = emptyMap(),
    val favoritesOnly: Boolean = false,
    val activePreset: SmartShelfPreset? = null
) {
    val activeChipCount: Int
        get() = progress.values.count { it != TriStateFilterChipState.OFF } +
            formats.values.count { it != TriStateFilterChipState.OFF } +
            languages.values.count { it != TriStateFilterChipState.OFF } +
            lengths.values.count { it != TriStateFilterChipState.OFF } +
            (if (favoritesOnly) 1 else 0)

    val isActive: Boolean
        get() = activeChipCount > 0

    fun stateOfProgress(bucket: LibraryProgressBucket): TriStateFilterChipState =
        progress[bucket] ?: TriStateFilterChipState.OFF

    fun stateOfFormat(format: LocalContainerFormat): TriStateFilterChipState =
        formats[format] ?: TriStateFilterChipState.OFF

    fun stateOfLanguage(lang: Language): TriStateFilterChipState =
        languages[lang] ?: TriStateFilterChipState.OFF

    fun stateOfLength(bucket: LibraryLengthBucket): TriStateFilterChipState =
        lengths[bucket] ?: TriStateFilterChipState.OFF

    fun withProgress(bucket: LibraryProgressBucket, next: TriStateFilterChipState): LibraryFilterState {
        val updated = LinkedHashMap(progress)
        if (next == TriStateFilterChipState.OFF) updated.remove(bucket) else updated[bucket] = next
        return copy(progress = updated, activePreset = null)
    }

    fun withFormat(format: LocalContainerFormat, next: TriStateFilterChipState): LibraryFilterState {
        val updated = LinkedHashMap(formats)
        if (next == TriStateFilterChipState.OFF) updated.remove(format) else updated[format] = next
        return copy(formats = updated, activePreset = null)
    }

    fun withLanguage(lang: Language, next: TriStateFilterChipState): LibraryFilterState {
        val updated = LinkedHashMap(languages)
        if (next == TriStateFilterChipState.OFF) updated.remove(lang) else updated[lang] = next
        return copy(languages = updated, activePreset = null)
    }

    fun withLength(bucket: LibraryLengthBucket, next: TriStateFilterChipState): LibraryFilterState {
        val updated = LinkedHashMap(lengths)
        if (next == TriStateFilterChipState.OFF) updated.remove(bucket) else updated[bucket] = next
        return copy(lengths = updated, activePreset = null)
    }

    companion object {
        val EMPTY = LibraryFilterState()

        fun fromPreset(preset: SmartShelfPreset): LibraryFilterState =
            LibraryShelfCoreEngine.buildPresetFilter(preset)
    }
}

@Immutable
data class LibraryGroupedSection(
    val groupKey: String,
    val title: String,
    val totalCount: Int,
    val collapsed: Boolean,
    val items: List<LocalGalleryItem>
)

object LibraryShelfPolicy {

    fun resolveResumePageForLocalItem(
        item: LocalGalleryItem,
        resumeById: Map<Int, Int>,
        archiveByPath: Map<String, Int>
    ): Int = LibraryShelfCoreEngine.resolveResumePageForLocalItem(item, resumeById, archiveByPath)

    fun matchesFilter(
        item: LocalGalleryItem,
        filter: LibraryFilterState,
        resumePage: Int,
        favoriteIds: Set<Int>
    ): Boolean = LibraryShelfCoreEngine.matchesFilter(item, filter, resumePage, favoriteIds)

    fun sortDeterministicRandom(items: List<LocalGalleryItem>, seed: Long): List<LocalGalleryItem> {
        if (items.size <= 1) return items
        val copy = ArrayList(items)
        Collections.shuffle(copy, Random(seed))
        return copy
    }

    fun buildContinueReadingRail(
        allItems: List<LocalGalleryItem>,
        resumeById: Map<Int, Int>,
        archiveByPath: Map<String, Int>,
        maxCount: Int = 18
    ): List<Pair<LocalGalleryItem, Int>> =
        LibraryShelfCoreEngine.buildContinueReadingRail(allItems, resumeById, archiveByPath, maxCount)

    fun buildGroupedSections(
        items: List<LocalGalleryItem>,
        groupBy: LibraryGroupBy,
        collapsedKeys: Set<String>
    ): List<LibraryGroupedSection> =
        LibraryShelfCoreEngine.buildGroupedSections(items, groupBy, collapsedKeys, ::resolveStorageFolderLabel)

    fun formatLocalItemSubtitle(item: LocalGalleryItem): String {
        val parts = ArrayList<String>(3)
        val badge = item.containerFormat.badgeLabel ?: "Folder"
        parts.add(badge)
        if (item.pageFiles.isNotEmpty()) {
            parts.add("${item.pageFiles.size}P")
        }
        if (item.totalSizeBytes > 0L) {
            parts.add(FormattingUtils.formatByteSize(item.totalSizeBytes))
        }
        return parts.joinToString(" · ")
    }

    fun resolveStorageFolderLabel(folderPath: String): String {
        val parent = File(folderPath).parentFile
        return parent?.name?.takeIf { it.isNotBlank() } ?: folderPath
    }
}
