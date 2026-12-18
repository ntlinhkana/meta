package com.kana.meta.core.policy

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.ThemeMode

object OnboardingDefaults {
    const val ONBOARDING_STEP_COUNT: Int = 9
    const val THEME_STEP_INDEX: Int = 5
    const val SCROLL_MODE_PAGED: Int = 0
    const val SCROLL_MODE_VERTICAL: Int = 1
    const val SCROLL_MODE_WEBTOON: Int = 2

    val onboardingThemeModes: List<ThemeMode> = listOf(
        ThemeMode.LIGHT,
        ThemeMode.DARK,
        ThemeMode.AMOLED
    )

    private val FOREIGN_APP_DATA_REGEX = Regex("^/storage/emulated/\\d+/Android/data/([^/]+)(?:/.*)?$")
    val ID_FILE_REGEX: Regex = Regex("^\\.(\\d+)$")
    val PAGE_FILE_REGEX: Regex = Regex("^0*(\\d{1,9})\\.(gif|png|jpg|jpeg|webp)$", RegexOption.IGNORE_CASE)

    data class StarterTagSpec(
        val id: Int,
        val name: String,
        val count: Int
    )

    val starterTagSpecs: List<StarterTagSpec> = listOf(
        StarterTagSpec(35762, "sole female", 206097),
        StarterTagSpec(35763, "sole male", 184731),
        StarterTagSpec(20905, "full color", 82512),
        StarterTagSpec(8739, "story arc", 25578),
        StarterTagSpec(8693, "uncensored", 23142),
        StarterTagSpec(50585, "webtoon", 7503),
        StarterTagSpec(10988, "anthology", 12192),
        StarterTagSpec(23237, "tankoubon", 38502),
        StarterTagSpec(21572, "multi-work series", 55188),
        StarterTagSpec(19954, "yuri", 34121),
        StarterTagSpec(23895, "yaoi", 63843),
        StarterTagSpec(8010, "group", 117000),
        StarterTagSpec(27473, "mosaic censorship", 66261),
        StarterTagSpec(8368, "full censorship", 35422),
        StarterTagSpec(8653, "netorare", 43801),
        StarterTagSpec(27217, "guro", 5507),
        StarterTagSpec(2820, "scat", 10000)
    )

    fun createStarterTags(): List<Tag> = starterTagSpecs.map {
        Tag(id = it.id, name = it.name, count = it.count, type = TagType.TAG, status = TagStatus.DEFAULT)
    }

    fun clampScrollMode(rawMode: Int): Int = rawMode.coerceIn(SCROLL_MODE_PAGED, SCROLL_MODE_WEBTOON)

    fun clampColumnCount(rawColumns: Int): Int = rawColumns.coerceIn(1, 4)

    fun shouldShowDirectionSelector(scrollMode: Int): Boolean =
        clampScrollMode(scrollMode) == SCROLL_MODE_PAGED

    fun shouldAutoSkipOnboarding(
        hasExplicitOnboardingKey: Boolean,
        hasLastVersion: Boolean,
        favoriteCount: Int,
        historyCount: Int,
        filteredTagCount: Int
    ): Boolean {
        if (hasExplicitOnboardingKey) return false
        return hasLastVersion || favoriteCount > 0 || historyCount > 0 || filteredTagCount > 0
    }

    fun resolveSafeSavePath(
        savedPath: String?,
        currentPackageName: String,
        defaultPackageRoot: String,
        isSavedPathReadable: Boolean,
        isIos: Boolean = false
    ): String {
        val trimmed = savedPath?.trim().orEmpty()
        if (trimmed.isEmpty()) return defaultPackageRoot
        if (isIos) {
            val lower = trimmed.lowercase()
            val isAndroidStylePath = lower.startsWith("/storage/") ||
                lower.startsWith("/sdcard/") ||
                lower.startsWith("/data/") ||
                lower.startsWith("content://")
            if (isAndroidStylePath || !isSavedPathReadable) {
                return defaultPackageRoot
            }
            return trimmed
        }
        val match = FOREIGN_APP_DATA_REGEX.matchEntire(trimmed)
        if (match != null) {
            val ownerPackage = match.groupValues[1]
            if (ownerPackage != currentPackageName && !isSavedPathReadable) {
                return defaultPackageRoot
            }
        }
        return trimmed
    }

    fun resolveHomeSortOnSettingsChange(
        configuredDefaultSort: com.kana.meta.core.model.SortType,
        currentHomeSort: com.kana.meta.core.model.SortType,
        userManuallySelectedSort: Boolean,
        homeLoadedOnce: Boolean
    ): com.kana.meta.core.model.SortType {
        return if (!userManuallySelectedSort || !homeLoadedOnce) {
            configuredDefaultSort
        } else {
            currentHomeSort
        }
    }

    fun computeQuickJumpPages(currentPage: Int, totalPages: Int): List<Int> {
        if (totalPages <= 1) return listOf(1)
        val clamped = currentPage.coerceIn(1, totalPages)
        val set = LinkedHashSet<Int>()
        set.add(1)
        if (totalPages >= 4) set.add((totalPages / 4).coerceAtLeast(1))
        if (totalPages >= 3) set.add((totalPages / 2).coerceAtLeast(1))
        if (totalPages >= 6) set.add(((totalPages * 3) / 4).coerceAtLeast(1))
        set.add(clamped)
        set.add(totalPages)
        return set.sorted()
    }
}
