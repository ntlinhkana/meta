package com.kana.meta.core

import com.kana.meta.MetaIosRuntimeBridge
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.platform.PlatformCoilMemoryPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosReliabilityAuditParityTest {

    @Test
    fun otaTeamIdSuffixPolicyAcceptsSideloadedAndRejectsDebugOrForeign() {
        assertTrue(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta", "com.kana.meta"))
        assertTrue(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.A1B2C3D4E5", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.debug", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.abcde12345", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.SHORT", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("com.kana.meta.TOO_LONG_123", "com.kana.meta"))
        assertFalse(OtaUpdatePolicy.isPackageCompatibleForInPlaceUpdate("org.example.meta", "com.kana.meta"))
    }

    @Test
    fun coilMemoryPolicyEnforcesJetsamTiersAcrossAllRamSizes() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib
        assertEquals(32L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(2L * gib))
        assertEquals(56L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(3L * gib))
        assertEquals(96L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(4L * gib))
        assertEquals(144L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(6L * gib))
        assertEquals(192L * mib, PlatformCoilMemoryPolicy.recommendedMemoryCacheBytes(8L * gib))
        assertEquals(2, PlatformCoilMemoryPolicy.recommendedDecoderParallelism(2L * gib))
        assertEquals(2, PlatformCoilMemoryPolicy.recommendedDecoderParallelism(3L * gib))
        assertEquals(3, PlatformCoilMemoryPolicy.recommendedDecoderParallelism(4L * gib))
        assertEquals(4, PlatformCoilMemoryPolicy.recommendedTier1PreloadAhead(2L * gib))
        assertEquals(4, PlatformCoilMemoryPolicy.recommendedTier1PreloadAhead(3L * gib))
        assertEquals(8, PlatformCoilMemoryPolicy.recommendedTier1PreloadAhead(6L * gib))
    }

    @Test
    fun chinaDohDomainEndpointsResolveToCorrectProviders() {
        assertEquals(DohProvider.ALIDNS, DohProvider.fromEndpointUrl("https://dns.alidns.com/dns-query"))
        assertEquals(DohProvider.DNSPOD, DohProvider.fromEndpointUrl("https://doh.pub/dns-query"))
        assertTrue(DohProvider.ALIDNS.orderedEndpoints().contains("https://dns.alidns.com/dns-query"))
        assertTrue(DohProvider.DNSPOD.orderedEndpoints().contains("https://doh.pub/dns-query"))
    }

    @Test
    fun runtimeBridgeWebViewProxyCallbacksAreTokenizedAndIgnoreStaleTokens() {
        MetaIosRuntimeBridge.resetWebViewProxyStateForTest()
        try {
            val results = mutableListOf<String>()
            val dispatched = mutableListOf<Pair<Long, Int>>()
            MetaIosRuntimeBridge.applyWebViewProxyPort(18081) { ok -> results.add("first:$ok") }
            MetaIosRuntimeBridge.applyWebViewProxyPort(18082) { ok -> results.add("second:$ok") }
            MetaIosRuntimeBridge.registerWebViewProxyHandler { token, port ->
                dispatched.add(token to port)
            }
            assertEquals(2, dispatched.size)
            assertEquals(18081, dispatched[0].second)
            assertEquals(18082, dispatched[1].second)

            MetaIosRuntimeBridge.notifyWebViewProxyApplied(999L, true)
            assertTrue(results.isEmpty())

            MetaIosRuntimeBridge.notifyWebViewProxyApplied(dispatched[1].first, true)
            MetaIosRuntimeBridge.notifyWebViewProxyApplied(dispatched[0].first, false)
            MetaIosRuntimeBridge.notifyWebViewProxyApplied(dispatched[1].first, false)
            assertEquals(listOf("second:true", "first:false"), results)
        } finally {
            MetaIosRuntimeBridge.resetWebViewProxyStateForTest()
        }
    }
}
