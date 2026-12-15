package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.data.tags.OfflineSimilarityEngine
import java.io.File
import java.util.Collections
import java.util.Locale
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
        fun classify(resumePage: Int, totalPages: Int): LibraryProgressBucket {
            return when {
                totalPages > 0 && resumePage >= totalPages -> COMPLETED
                resumePage > 1 -> IN_PROGRESS
                else -> UNREAD
            }
        }
    }
}

enum class LibraryLengthBucket(val label: String) {
    SHORT("Short <25P"),
    MEDIUM("Medium 25–80P"),
    LONG("Long 80P+");

    companion object {
        fun classify(pageCount: Int): LibraryLengthBucket {
            return when {
                pageCount >= 80 -> LONG
                pageCount >= 25 -> MEDIUM
                else -> SHORT
            }
        }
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

        fun fromPreset(preset: SmartShelfPreset): LibraryFilterState {
            return when (preset) {
                SmartShelfPreset.UNREAD_SHORT -> LibraryFilterState(
                    progress = mapOf(LibraryProgressBucket.UNREAD to TriStateFilterChipState.INCLUDE),
                    lengths = mapOf(LibraryLengthBucket.SHORT to TriStateFilterChipState.INCLUDE),
                    activePreset = preset
                )
                SmartShelfPreset.IN_PROGRESS -> LibraryFilterState(
                    progress = mapOf(LibraryProgressBucket.IN_PROGRESS to TriStateFilterChipState.INCLUDE),
                    activePreset = preset
                )
                SmartShelfPreset.LONG_EPICS -> LibraryFilterState(
                    lengths = mapOf(LibraryLengthBucket.LONG to TriStateFilterChipState.INCLUDE),
                    activePreset = preset
                )
                SmartShelfPreset.ARCHIVES_ONLY -> LibraryFilterState(
                    formats = mapOf(
                        LocalContainerFormat.CBZ to TriStateFilterChipState.INCLUDE,
                        LocalContainerFormat.ZIP to TriStateFilterChipState.INCLUDE,
                        LocalContainerFormat.PDF to TriStateFilterChipState.INCLUDE
                    ),
                    activePreset = preset
                )
            }
        }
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
    ): Int {
        return if (item.id > 0) {
            resumeById[item.id] ?: archiveByPath[item.folderPath] ?: 0
        } else {
            archiveByPath[item.folderPath] ?: 0
        }
    }

    fun matchesFilter(
        item: LocalGalleryItem,
        filter: LibraryFilterState,
        resumePage: Int,
        favoriteIds: Set<Int>
    ): Boolean {
        if (!filter.isActive) return true
        if (filter.favoritesOnly && (item.id <= 0 || item.id !in favoriteIds)) {
            return false
        }
        val pageCount = item.pageFiles.size.coerceAtLeast(item.sortPageCount)
        val progressBucket = LibraryProgressBucket.classify(resumePage, pageCount)
        if (!facetMatches(progressBucket, filter.progress)) return false

        if (!facetMatches(item.containerFormat, filter.formats)) return false

        val effectiveLang = if (item.language == Language.ALL) Language.UNKNOWN else item.language
        if (!facetMatches(effectiveLang, filter.languages)) return false

        val lengthBucket = LibraryLengthBucket.classify(pageCount)
        if (!facetMatches(lengthBucket, filter.lengths)) return false

        return true
    }

    private fun <T> facetMatches(value: T, rules: Map<T, TriStateFilterChipState>): Boolean {
        if (rules.isEmpty()) return true
        if (rules[value] == TriStateFilterChipState.EXCLUDE) return false
        var hasAnyInclude = false
        var matchedInclude = false
        for ((k, st) in rules) {
            if (st == TriStateFilterChipState.INCLUDE) {
                hasAnyInclude = true
                if (k == value) {
                    matchedInclude = true
                    break
                }
            }
        }
        return !hasAnyInclude || matchedInclude
    }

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
    ): List<Pair<LocalGalleryItem, Int>> {
        if (allItems.isEmpty() || (resumeById.isEmpty() && archiveByPath.isEmpty())) return emptyList()
        val candidates = ArrayList<Pair<LocalGalleryItem, Int>>()
        for (item in allItems) {
            val total = item.pageFiles.size.coerceAtLeast(item.sortPageCount)
            val resume = resolveResumePageForLocalItem(item, resumeById, archiveByPath)
            if (resume > 1 && (total <= 0 || resume < total)) {
                candidates.add(item to resume)
            }
        }
        if (candidates.isEmpty()) return emptyList()
        candidates.sortByDescending { it.first.lastModifiedMillis }
        return if (candidates.size > maxCount) candidates.subList(0, maxCount) else candidates
    }

    fun buildGroupedSections(
        items: List<LocalGalleryItem>,
        groupBy: LibraryGroupBy,
        collapsedKeys: Set<String>
    ): List<LibraryGroupedSection> {
        if (groupBy == LibraryGroupBy.NONE || items.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, ArrayList<LocalGalleryItem>>()
        val labelCountsByKey = HashMap<String, HashMap<String, Int>>()
        val unspecifiedKey = "__unspecified__"
        val unspecifiedBucket = ArrayList<LocalGalleryItem>()

        val swapEligible = groupBy == LibraryGroupBy.ARTIST || groupBy == LibraryGroupBy.CHARACTER

        for (item in items) {
            val rawValues: List<String> = extractGroupValues(item, groupBy)
            if (rawValues.isEmpty()) {
                unspecifiedBucket.add(item)
                continue
            }
            val primaryRaw = rawValues.first().trim()
            if (primaryRaw.isEmpty()) {
                unspecifiedBucket.add(item)
                continue
            }
            val key = if (swapEligible) {
                "${groupBy.storageKey}:${OfflineSimilarityEngine.canonicalizeTwoTokenSwapKey(primaryRaw)}"
            } else {
                "${groupBy.storageKey}:${primaryRaw.lowercase(Locale.ROOT)}"
            }
            buckets.getOrPut(key) { ArrayList() }.add(item)
            val displayForm = formatGroupDisplayLabel(primaryRaw, groupBy)
            val forms = labelCountsByKey.getOrPut(key) { HashMap(2) }
            forms[displayForm] = (forms[displayForm] ?: 0) + 1
        }

        val sections = ArrayList<LibraryGroupedSection>(buckets.size + 1)
        for ((key, bucketItems) in buckets) {
            val bestLabel = labelCountsByKey[key]?.maxByOrNull { it.value }?.key ?: key.substringAfter(':')
            val isCollapsed = key in collapsedKeys
            sections.add(
                LibraryGroupedSection(
                    groupKey = key,
                    title = bestLabel,
                    totalCount = bucketItems.size,
                    collapsed = isCollapsed,
                    items = if (isCollapsed) emptyList() else bucketItems
                )
            )
        }
        sections.sortWith(
            compareByDescending<LibraryGroupedSection> { it.totalCount }
                .thenBy { it.title.lowercase(Locale.ROOT) }
        )
        if (unspecifiedBucket.isNotEmpty()) {
            val fullUnspecKey = "${groupBy.storageKey}:$unspecifiedKey"
            val isCollapsed = fullUnspecKey in collapsedKeys
            sections.add(
                LibraryGroupedSection(
                    groupKey = fullUnspecKey,
                    title = "Unspecified",
                    totalCount = unspecifiedBucket.size,
                    collapsed = isCollapsed,
                    items = if (isCollapsed) emptyList() else unspecifiedBucket
                )
            )
        }
        return sections
    }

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

    private fun extractGroupValues(item: LocalGalleryItem, groupBy: LibraryGroupBy): List<String> {
        return when (groupBy) {
            LibraryGroupBy.NONE -> emptyList()
            LibraryGroupBy.ARTIST -> item.tags.forType(TagType.ARTIST).map { it.name }.filter { it.isNotBlank() }
            LibraryGroupBy.GROUP -> item.tags.forType(TagType.GROUP).map { it.name }.filter { it.isNotBlank() }
            LibraryGroupBy.PARODY -> item.tags.forType(TagType.PARODY).map { it.name }.filter { it.isNotBlank() }
            LibraryGroupBy.CHARACTER -> item.tags.forType(TagType.CHARACTER).map { it.name }.filter { it.isNotBlank() }
            LibraryGroupBy.CATEGORY -> item.tags.forType(TagType.CATEGORY).map { it.name }.filter { it.isNotBlank() }
            LibraryGroupBy.LANGUAGE -> {
                if (item.language != Language.UNKNOWN && item.language != Language.ALL) {
                    listOf(item.language.displayName)
                } else {
                    item.tags.forType(TagType.LANGUAGE).map { it.name }.filter { it.isNotBlank() }
                }
            }
            LibraryGroupBy.STORAGE_FOLDER -> {
                val parent = File(item.folderPath).parentFile
                val label = parent?.name?.takeIf { it.isNotBlank() } ?: item.folderPath
                listOf(label)
            }
        }
    }

    private fun formatGroupDisplayLabel(raw: String, groupBy: LibraryGroupBy): String {
        if (groupBy == LibraryGroupBy.STORAGE_FOLDER || groupBy == LibraryGroupBy.LANGUAGE) {
            return raw
        }
        val sb = StringBuilder(raw.length)
        var capNext = true
        for (c in raw) {
            if (capNext && c.isLetter()) {
                sb.append(c.uppercaseChar())
                capNext = false
            } else {
                sb.append(c)
                capNext = c == ' ' || c == '-' || c == '/'
            }
        }
        return sb.toString()
    }
}
