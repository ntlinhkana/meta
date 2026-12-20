package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.data.tags.OfflineSimilarityEngine
import java.util.Locale

object LibraryShelfCoreEngine {

    fun classifyProgressBucket(resumePage: Int, totalPages: Int): LibraryProgressBucket {
        return when {
            totalPages > 0 && resumePage >= totalPages -> LibraryProgressBucket.COMPLETED
            resumePage > 1 -> LibraryProgressBucket.IN_PROGRESS
            else -> LibraryProgressBucket.UNREAD
        }
    }

    fun classifyLengthBucket(pageCount: Int): LibraryLengthBucket {
        return when {
            pageCount >= 80 -> LibraryLengthBucket.LONG
            pageCount >= 25 -> LibraryLengthBucket.MEDIUM
            else -> LibraryLengthBucket.SHORT
        }
    }

    fun buildPresetFilter(preset: SmartShelfPreset): LibraryFilterState {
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
        val progressBucket = classifyProgressBucket(resumePage, pageCount)
        if (!facetMatches(progressBucket, filter.progress)) return false

        if (!facetMatches(item.containerFormat, filter.formats)) return false

        val effectiveLang = if (item.language == Language.ALL) Language.UNKNOWN else item.language
        if (!facetMatches(effectiveLang, filter.languages)) return false

        val lengthBucket = classifyLengthBucket(pageCount)
        if (!facetMatches(lengthBucket, filter.lengths)) return false

        return true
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
        collapsedKeys: Set<String>,
        storageFolderLabelResolver: (String) -> String = LibraryShelfPolicy::resolveStorageFolderLabel
    ): List<LibraryGroupedSection> {
        if (groupBy == LibraryGroupBy.NONE || items.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, ArrayList<LocalGalleryItem>>()
        val labelCountsByKey = HashMap<String, HashMap<String, Int>>()
        val unspecifiedKey = "__unspecified__"
        val unspecifiedBucket = ArrayList<LocalGalleryItem>()

        val swapEligible = groupBy == LibraryGroupBy.ARTIST || groupBy == LibraryGroupBy.CHARACTER

        for (item in items) {
            val rawValues: List<String> = extractGroupValues(item, groupBy, storageFolderLabelResolver)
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

    private fun extractGroupValues(
        item: LocalGalleryItem,
        groupBy: LibraryGroupBy,
        storageFolderLabelResolver: (String) -> String
    ): List<String> {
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
            LibraryGroupBy.STORAGE_FOLDER -> listOf(storageFolderLabelResolver(item.folderPath))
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
