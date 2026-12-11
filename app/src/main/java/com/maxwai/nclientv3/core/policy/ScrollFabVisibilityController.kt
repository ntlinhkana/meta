package com.maxwai.nclientv3.core.policy

class ScrollFabVisibilityController(thresholdPx: Int) {

    enum class Action {
        NONE,
        SHOW,
        HIDE
    }

    private val threshold: Int = thresholdPx.coerceAtLeast(1)
    var isVisible: Boolean = true
        private set
    private var accumulatedDy: Int = 0

    fun onScrolled(dy: Int): Action {
        if (dy == 0) return Action.NONE
        if ((dy > 0 && accumulatedDy < 0) || (dy < 0 && accumulatedDy > 0)) {
            accumulatedDy = 0
        }
        accumulatedDy += dy
        if (accumulatedDy > threshold && isVisible) {
            isVisible = false
            accumulatedDy = 0
            return Action.HIDE
        }
        if (accumulatedDy < -threshold && !isVisible) {
            isVisible = true
            accumulatedDy = 0
            return Action.SHOW
        }
        return Action.NONE
    }

    fun forceVisible() {
        isVisible = true
        accumulatedDy = 0
    }
}
