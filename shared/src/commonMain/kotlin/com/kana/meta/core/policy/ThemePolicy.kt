package com.kana.meta.core.policy

import com.kana.meta.core.model.ThemeMode

object ThemePolicy {

    fun resolveStartupMode(themeSelectPref: String?, blackThemeFlag: Boolean): ThemeMode {
        return ThemeMode.fromPrefValue(themeSelectPref, blackThemeFlag)
    }

    fun resolveCycleNextMode(currentMode: ThemeMode): ThemeMode {
        return when (currentMode) {
            ThemeMode.LIGHT -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.AMOLED
            ThemeMode.AMOLED -> ThemeMode.LIGHT
        }
    }

    fun resolveQuickToggleTarget(currentMode: ThemeMode, lastDarkPref: String?): ThemeMode {
        return resolveCycleNextMode(currentMode)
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
