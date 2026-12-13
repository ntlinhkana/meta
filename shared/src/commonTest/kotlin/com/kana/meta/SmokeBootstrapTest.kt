package com.kana.meta

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SmokeBootstrapTest {
    @Test
    fun runtimeBridgeDefaultsAreSafe() {
        assertFalse(MetaIosRuntimeBridge.shouldHideInMultitasking())
        assertEquals(0xFF000000L, MetaIosRuntimeBridge.currentThemeBackgroundHex())
        MetaIosRuntimeBridge.onDeepLink("meta://g/177013")
        MetaIosRuntimeBridge.onMemoryWarning()
        MetaIosRuntimeBridge.onEnterBackground()
    }
}
