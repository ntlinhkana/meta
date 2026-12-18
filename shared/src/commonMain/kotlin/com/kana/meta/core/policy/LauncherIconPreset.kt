package com.kana.meta.core.policy

enum class LauncherIconPreset(
    val storageKey: String,
    val displayLabel: String,
    val iosIconName: String?,
    val bgColorArgb: Long,
    val fgColorArgb: Long
) {
    DEFAULT(
        storageKey = "default",
        displayLabel = "Classic Violet",
        iosIconName = null,
        bgColorArgb = 0xFF8660C2L,
        fgColorArgb = 0xFFFFFFFFL
    ),
    OLED(
        storageKey = "oled",
        displayLabel = "OLED Black",
        iosIconName = "OledIcon",
        bgColorArgb = 0xFF08090CL,
        fgColorArgb = 0xFFF5F7FFL
    ),
    CRIMSON(
        storageKey = "crimson",
        displayLabel = "Editorial Crimson",
        iosIconName = "CrimsonIcon",
        bgColorArgb = 0xFF9E1F3BL,
        fgColorArgb = 0xFFFFF6F7L
    ),
    COBALT(
        storageKey = "cobalt",
        displayLabel = "Fluent Cobalt",
        iosIconName = "CobaltIcon",
        bgColorArgb = 0xFF18468BL,
        fgColorArgb = 0xFFEAF4FFL
    ),
    PAPER(
        storageKey = "paper",
        displayLabel = "Manga Paper",
        iosIconName = "PaperIcon",
        bgColorArgb = 0xFFF4EFE6L,
        fgColorArgb = 0xFF1A1715L
    ),
    CALCULATOR(
        storageKey = "calculator",
        displayLabel = "Calculator Disguise",
        iosIconName = "CalculatorIcon",
        bgColorArgb = 0xFF23272EL,
        fgColorArgb = 0xFF56D364L
    );

    companion object {
        fun fromStorageKey(raw: String?, legacyFakeCalculator: Boolean): LauncherIconPreset {
            if (legacyFakeCalculator && (raw.isNullOrBlank() || raw.trim().equals(CALCULATOR.storageKey, ignoreCase = true))) {
                return CALCULATOR
            }
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.storageKey == cleaned }
                ?: if (legacyFakeCalculator) CALCULATOR else DEFAULT
        }
    }
}

enum class PinLockGracePeriod(
    val storageKey: Int,
    val displayLabel: String,
    val durationMs: Long
) {
    IMMEDIATELY(0, "Immediately", 0L),
    SECONDS_30(1, "30 seconds", 30_000L),
    MINUTE_1(2, "1 minute", 60_000L),
    MINUTES_5(3, "5 minutes", 300_000L),
    ON_SCREEN_OFF(4, "On screen off", -1L);

    companion object {
        fun fromStorageKey(key: Int): PinLockGracePeriod {
            return entries.firstOrNull { it.storageKey == key } ?: SECONDS_30
        }
    }
}

object PinLockGracePolicy {
    fun shouldLockOnResume(
        pinLockEnabled: Boolean,
        gracePeriod: PinLockGracePeriod,
        backgroundedAtEpochMs: Long,
        nowEpochMs: Long,
        screenLockedDuringBackground: Boolean
    ): Boolean {
        if (!pinLockEnabled) return false
        if (screenLockedDuringBackground) return true
        if (backgroundedAtEpochMs <= 0L) return false
        if (gracePeriod == PinLockGracePeriod.ON_SCREEN_OFF) return false
        if (gracePeriod == PinLockGracePeriod.IMMEDIATELY) return true
        val elapsed = (nowEpochMs - backgroundedAtEpochMs).coerceAtLeast(0L)
        return elapsed >= gracePeriod.durationMs
    }
}

object DisguisePrivacyPolicy {
    fun maskAppName(disguiseActive: Boolean): String {
        return if (disguiseActive) "Calculator" else "Meta"
    }

    fun maskNotification(
        disguiseActive: Boolean,
        title: String,
        body: String
    ): Pair<String, String> {
        if (!disguiseActive) return title to body
        val lowerTitle = title.lowercase()
        val maskedTitle = when {
            "update" in lowerTitle -> "System Utility"
            "export" in lowerTitle -> "File Task Complete"
            else -> "Calculator"
        }
        val maskedBody = when {
            "update" in lowerTitle -> "Updating data..."
            "export" in lowerTitle -> "Processing files complete"
            "fail" in lowerTitle || "fail" in body.lowercase() || "error" in lowerTitle -> "Operation paused"
            "complete" in lowerTitle || "saved" in lowerTitle || "finished" in lowerTitle -> "Processing complete"
            else -> "Processing background data..."
        }
        return maskedTitle to maskedBody
    }
}
