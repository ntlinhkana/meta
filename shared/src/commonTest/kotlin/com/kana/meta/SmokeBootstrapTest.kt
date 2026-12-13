package com.kana.meta

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmokeBootstrapTest {
    @Test
    fun runtimeBridgeDefaultsAndModalGuardsAreSafe() {
        assertFalse(MetaIosRuntimeBridge.shouldHideInMultitasking())
        assertEquals(0xFF000000L, MetaIosRuntimeBridge.currentThemeBackgroundHex())
        assertFalse(MetaIosRuntimeBridge.isSystemModalOrAuthActive())
        assertFalse(MetaIosRuntimeBridge.hasPendingDownloads())
        assertFalse(MetaIosRuntimeBridge.isTagSyncDue())

        MetaIosRuntimeBridge.beginSystemModalOrAuth()
        assertTrue(MetaIosRuntimeBridge.isSystemModalOrAuthActive())
        MetaIosRuntimeBridge.beginSystemModalOrAuth()
        MetaIosRuntimeBridge.endSystemModalOrAuth()
        assertTrue(MetaIosRuntimeBridge.isSystemModalOrAuthActive())
        MetaIosRuntimeBridge.endSystemModalOrAuth()
        assertFalse(MetaIosRuntimeBridge.isSystemModalOrAuthActive())

        MetaIosRuntimeBridge.beginSystemModalOrAuth()
        MetaIosRuntimeBridge.beginSystemModalOrAuth()
        MetaIosRuntimeBridge.resetStaleSystemModalsIfIdle()
        assertFalse(MetaIosRuntimeBridge.isSystemModalOrAuthActive())

        var flushed = false
        MetaIosRuntimeBridge.flushBackgroundState { flushed = true }
        assertTrue(flushed)

        var observedDark: Boolean? = null
        MetaIosRuntimeBridge.registerThemeObserver { observedDark = it }
        assertEquals(true, observedDark)
        MetaIosRuntimeBridge.notifyThemeChanged(false)
        assertEquals(false, observedDark)
        assertEquals(0xFFF7F7FAL, MetaIosRuntimeBridge.currentThemeBackgroundHex())
        MetaIosRuntimeBridge.notifyThemeChanged(true)
        assertEquals(true, observedDark)
        assertEquals(0xFF000000L, MetaIosRuntimeBridge.currentThemeBackgroundHex())

        MetaIosRuntimeBridge.onMemoryWarning()
        MetaIosRuntimeBridge.onEnterBackground()
    }

    @Test
    fun coldStartDeepLinkIsBufferedBeforeContainerInitAndConsumedOnce() {
        MetaIosRuntimeBridge.consumePendingColdStartDeepLink()
        MetaIosRuntimeBridge.onDeepLink("   ")
        assertNull(MetaIosRuntimeBridge.consumePendingColdStartDeepLink())

        MetaIosRuntimeBridge.onDeepLink("meta://g/177013")
        assertEquals("meta://g/177013", MetaIosRuntimeBridge.consumePendingColdStartDeepLink())
        assertNull(MetaIosRuntimeBridge.consumePendingColdStartDeepLink())
    }
}
