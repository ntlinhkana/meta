package com.kana.meta

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmokeBootstrapTest {
    @Test
    fun runtimeBridgeDefaultsAndModalGuardsAreSafe() {
        assertFalse(MetaIosRuntimeBridge.shouldHideInMultitasking())
        assertEquals(0xFF000000L, MetaIosRuntimeBridge.currentThemeBackgroundHex())
        assertFalse(MetaIosRuntimeBridge.isSystemModalOrAuthActive())

        MetaIosRuntimeBridge.beginSystemModalOrAuth()
        assertTrue(MetaIosRuntimeBridge.isSystemModalOrAuthActive())
        MetaIosRuntimeBridge.beginSystemModalOrAuth()
        MetaIosRuntimeBridge.endSystemModalOrAuth()
        assertTrue(MetaIosRuntimeBridge.isSystemModalOrAuthActive())
        MetaIosRuntimeBridge.endSystemModalOrAuth()
        assertFalse(MetaIosRuntimeBridge.isSystemModalOrAuthActive())

        var flushed = false
        MetaIosRuntimeBridge.flushBackgroundState { flushed = true }
        assertTrue(flushed)

        var observedDark: Boolean? = null
        MetaIosRuntimeBridge.registerThemeObserver { observedDark = it }
        assertEquals(true, observedDark)
        MetaIosRuntimeBridge.notifyThemeChanged(false)
        assertEquals(false, observedDark)
        MetaIosRuntimeBridge.notifyThemeChanged(true)
        assertEquals(true, observedDark)

        MetaIosRuntimeBridge.onDeepLink("meta://g/177013")
        MetaIosRuntimeBridge.onMemoryWarning()
        MetaIosRuntimeBridge.onEnterBackground()
    }
}
