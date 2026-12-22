package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.scalacore.query.QueryFacade

object LibraryShelfCoreEngine {

    private fun triStateFromCode(code: Int): TriStateFilterChipState = when (code) {
        1 -> TriStateFilterChipState.INCLUDE
        2 -> TriStateFilterChipState.EXCLUDE
        else -> TriStateFilterChipState.OFF
    }

    fun classifyProgressBucket(resumePage: Int, totalPages: Int): LibraryProgressBucket {
        return when (QueryFacade.classifyProgressBucketOrd(resumePage, totalPages)) {
            2 -> LibraryProgressBucket.COMPLETED
            1 -> LibraryProgressBucket.IN_PROGRESS
            else -> LibraryProgressBucket.UNREAD
        }
    }

    fun classifyLengthBucket(pageCount: Int): LibraryLengthBucket {
        return when (QueryFacade.classifyLengthBucketOrd(pageCount)) {
            2 -> LibraryLengthBucket.LONG
            1 -> LibraryLengthBucket.MEDIUM
            else -> LibraryLengthBucket.SHORT
        }
    }

    fun buildPresetFilter(preset: SmartShelfPreset): LibraryFilterState {
        val states = QueryFacade.presetFilterTriStates(preset.ordinal)
        val progress = LinkedHashMap<LibraryProgressBucket, TriStateFilterChipState>()
        val progressEntries = LibraryProgressBucket.entries
        for (i in progressEntries.indices) {
            val st = triStateFromCode(states[i])
            if (st != TriStateFilterChipState.OFF) progress[progressEntries[i]] = st
        }
        val formats = LinkedHashMap<LocalContainerFormat, TriStateFilterChipState>()
        val formatEntries = LocalContainerFormat.entries
        for (i in formatEntries.indices) {
            val st = triStateFromCode(states[3 + i])
            if (st != TriStateFilterChipState.OFF) formats[formatEntries[i]] = st
        }
        val languages = LinkedHashMap<Language, TriStateFilterChipState>()
        val languageEntries = Language.entries
        for (i in languageEntries.indices) {
            val st = triStateFromCode(states[7 + i])
            if (st != TriStateFilterChipState.OFF) languages[languageEntries[i]] = st
        }
        val lengths = LinkedHashMap<LibraryLengthBucket, TriStateFilterChipState>()
        val lengthEntries = LibraryLengthBucket.entries
        for (i in lengthEntries.indices) {
            val st = triStateFromCode(states[12 + i])
            if (st != TriStateFilterChipState.OFF) lengths[lengthEntries[i]] = st
        }
        return LibraryFilterState(
            progress = progress,
            formats = formats,
            languages = languages,
            lengths = lengths,
            activePreset = preset
        )
    }

    fun resolveResumePageForLocalItem(
        item: LocalGalleryItem,
        resumeById: Map<Int, Int>,
        archiveByPath: Map<String, Int>
    ): Int = QueryFacade.resolveResumePage(
        item.id,
        resumeById[item.id] ?: -1,
        archiveByPath[item.folderPath] ?: -1
    )

    fun matchesFilter(
        item: LocalGalleryItem,
        filter: LibraryFilterState,
        resumePage: Int,
        favoriteIds: Set<Int>
    ): Boolean {
        if (!filter.isActive) return true
        val progressStates = IntArray(3)
        for ((k, v) in filter.progress) progressStates[k.ordinal] = v.code
        val formatStates = IntArray(4)
        for ((k, v) in filter.formats) formatStates[k.ordinal] = v.code
        val languageStates = IntArray(5)
        for ((k, v) in filter.languages) languageStates[k.ordinal] = v.code
        val lengthStates = IntArray(3)
        for ((k, v) in filter.lengths) lengthStates[k.ordinal] = v.code
        val pageCount = QueryFacade.effectiveLocalPageCount(item.pageFiles.size, item.sortPageCount)
        return QueryFacade.matchesLibraryFilter(
            item.id,
            item.id in favoriteIds,
            pageCount,
            item.containerFormat.ordinal,
            item.language.ordinal,
            resumePage,
            progressStates,
            formatStates,
            languageStates,
            lengthStates,
            filter.favoritesOnly
        )
    }

    fun buildContinueReadingRail(
        allItems: List<LocalGalleryItem>,
        resumeById: Map<Int, Int>,
        archiveByPath: Map<String, Int>,
        maxCount: Int = 18
    ): List<Pair<LocalGalleryItem, Int>> {
        if (allItems.isEmpty() || (resumeById.isEmpty() && archiveByPath.isEmpty())) return emptyList()
        val n = allItems.size
        val totalPages = IntArray(n)
        val resumePages = IntArray(n)
        val lastModifiedMs = LongArray(n)
        for (i in 0 until n) {
            val item = allItems[i]
            totalPages[i] = QueryFacade.effectiveLocalPageCount(item.pageFiles.size, item.sortPageCount)
            resumePages[i] = resolveResumePageForLocalItem(item, resumeById, archiveByPath)
            lastModifiedMs[i] = item.lastModifiedMillis
        }
        val indices = QueryFacade.selectContinueReadingIndices(
            totalPages,
            resumePages,
            lastModifiedMs,
            maxCount
        )
        if (indices.isEmpty()) return emptyList()
        val out = ArrayList<Pair<LocalGalleryItem, Int>>(indices.size)
        for (idx in indices) {
            out.add(allItems[idx] to resumePages[idx])
        }
        return out
    }

    fun buildGroupedSections(
        items: List<LocalGalleryItem>,
        groupBy: LibraryGroupBy,
        collapsedKeys: Set<String>,
        storageFolderLabelResolver: (String) -> String = LibraryShelfPolicy::resolveStorageFolderLabel
    ): List<LibraryGroupedSection> {
        if (groupBy == LibraryGroupBy.NONE || items.isEmpty()) return emptyList()
        val n = items.size
        val primaryTagNames: Array<String>
        val languageOrds: IntArray
        val folderPaths: Array<String>

        when (groupBy) {
            LibraryGroupBy.ARTIST -> {
                primaryTagNames = extractFirstTagNames(items, TagType.ARTIST)
                languageOrds = CelebiMarshal.EMPTY_INTS
                folderPaths = CelebiMarshal.EMPTY_STRINGS
            }
            LibraryGroupBy.GROUP -> {
                primaryTagNames = extractFirstTagNames(items, TagType.GROUP)
                languageOrds = CelebiMarshal.EMPTY_INTS
                folderPaths = CelebiMarshal.EMPTY_STRINGS
            }
            LibraryGroupBy.PARODY -> {
                primaryTagNames = extractFirstTagNames(items, TagType.PARODY)
                languageOrds = CelebiMarshal.EMPTY_INTS
                folderPaths = CelebiMarshal.EMPTY_STRINGS
            }
            LibraryGroupBy.CHARACTER -> {
                primaryTagNames = extractFirstTagNames(items, TagType.CHARACTER)
                languageOrds = CelebiMarshal.EMPTY_INTS
                folderPaths = CelebiMarshal.EMPTY_STRINGS
            }
            LibraryGroupBy.CATEGORY -> {
                primaryTagNames = extractFirstTagNames(items, TagType.CATEGORY)
                languageOrds = CelebiMarshal.EMPTY_INTS
                folderPaths = CelebiMarshal.EMPTY_STRINGS
            }
            LibraryGroupBy.LANGUAGE -> {
                primaryTagNames = extractFirstTagNames(items, TagType.LANGUAGE)
                languageOrds = IntArray(n) { items[it].language.ordinal }
                folderPaths = CelebiMarshal.EMPTY_STRINGS
            }
            LibraryGroupBy.STORAGE_FOLDER -> {
                primaryTagNames = CelebiMarshal.EMPTY_STRINGS
                languageOrds = CelebiMarshal.EMPTY_INTS
                val paths = CelebiMarshal.allocStrings(n)
                for (i in 0 until n) {
                    paths[i] = storageFolderLabelResolver(items[i].folderPath)
                }
                folderPaths = paths
            }
            LibraryGroupBy.NONE -> return emptyList()
        }

        val collapsedArr = if (collapsedKeys.isEmpty()) CelebiMarshal.EMPTY_STRINGS else collapsedKeys.toTypedArray()
        val dtos = QueryFacade.buildLibraryGroups(
            n,
            groupBy.storageKey,
            primaryTagNames,
            languageOrds,
            folderPaths,
            collapsedArr,
            true
        )
        if (dtos.isEmpty()) return emptyList()
        val out = ArrayList<LibraryGroupedSection>(dtos.size)
        for (dto in dtos) {
            val sectionItems = if (dto.collapsed) {
                emptyList()
            } else {
                CelebiMarshal.gatherByIndices(items, dto.itemIndices)
            }
            out.add(
                LibraryGroupedSection(
                    groupKey = dto.groupKey,
                    title = dto.title,
                    totalCount = dto.totalCount,
                    collapsed = dto.collapsed,
                    items = sectionItems
                )
            )
        }
        return out
    }

    private fun extractFirstTagNames(items: List<LocalGalleryItem>, type: TagType): Array<String> {
        val n = items.size
        val out = CelebiMarshal.allocStrings(n)
        for (i in 0 until n) {
            out[i] = firstNonBlankTagName(items[i], type)
        }
        return out
    }

    private fun firstNonBlankTagName(item: LocalGalleryItem, type: TagType): String {
        val list = item.tags.forType(type)
        for (i in list.indices) {
            val name = list[i].name
            if (name.isNotBlank()) return name
        }
        return ""
    }
}
