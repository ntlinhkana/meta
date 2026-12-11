package com.maxwai.nclientv3.core.policy

import com.maxwai.nclientv3.core.model.ThemeMode

object ThemePolicy {

    fun resolveStartupMode(themeSelectPref: String?, blackThemeFlag: Boolean): ThemeMode {
        return ThemeMode.fromPrefValue(themeSelectPref, blackThemeFlag)
    }

    fun resolveQuickToggleTarget(currentMode: ThemeMode, lastDarkPref: String?): ThemeMode {
        if (currentMode.isDark) {
            return ThemeMode.LIGHT
        }
        return if (lastDarkPref.equals(ThemeMode.AMOLED.prefValue, ignoreCase = true)) {
            ThemeMode.AMOLED
        } else {
            ThemeMode.DARK
        }
    }

    fun resolveNextLastDarkPref(targetMode: ThemeMode, previousLastDark: String?): String {
        return when (targetMode) {
            ThemeMode.AMOLED -> ThemeMode.AMOLED.prefValue
            ThemeMode.DARK -> ThemeMode.DARK.prefValue
            ThemeMode.LIGHT -> if (previousLastDark.equals(ThemeMode.AMOLED.prefValue, ignoreCase = true)) {
                ThemeMode.AMOLED.prefValue
            } else {
                ThemeMode.DARK.prefValue
            }
        }
    }

    fun toBlackThemeFlag(mode: ThemeMode): Boolean = mode == ThemeMode.AMOLED
}
