package com.maxwai.nclientv3.core.policy

object HistoryPruningPolicy {
    const val UNLIMITED: Int = 0
    const val MAX_SLIDER_CAP: Int = 1000

    fun computeEffectiveCap(configuredCap: Int, existingRowCount: Int, userExplicitlyLowered: Boolean = false): Int {
        if (configuredCap <= UNLIMITED) return UNLIMITED
        if (userExplicitlyLowered) return configuredCap
        return maxOf(configuredCap, existingRowCount)
    }

    fun rowsToPrune(currentRowCount: Int, effectiveCap: Int): Int {
        if (effectiveCap <= UNLIMITED) return 0
        return (currentRowCount - effectiveCap).coerceAtLeast(0)
    }

    fun shouldAutoRaiseStoredCap(configuredCap: Int, existingRowCount: Int): Boolean {
        return configuredCap > UNLIMITED && existingRowCount > configuredCap
    }
}
