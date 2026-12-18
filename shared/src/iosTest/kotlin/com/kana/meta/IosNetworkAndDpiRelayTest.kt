package com.kana.meta

import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.platform.DpiRelayHandler
import com.kana.meta.platform.PlatformDpiRelay
import com.kana.meta.platform.PlatformNetworkMonitor
import com.kana.meta.platform.PlatformSystemDns
import com.kana.meta.platform.iosnet.meta_net_close
import com.kana.meta.platform.iosnet.meta_net_connect_ip
import com.kana.meta.platform.iosnet.meta_net_read
import com.kana.meta.platform.iosnet.meta_net_write_all
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class IosNetworkAndDpiRelayTest {

    @Test
    fun dpiRelayBindsLoopbackPortAndRejectsDisallowedHostWith403() {
        val relay = PlatformDpiRelay(
            object : DpiRelayHandler {
                override fun resolveMode(targetHost: String): IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT
                override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig? = null
                override fun isBypassActive(): Boolean = true
                override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> = listOf("127.0.0.1")
                override fun shouldApplyDesync(targetHost: String): Boolean = true
                override fun isAllowedHost(targetHost: String): Boolean = IspBypassPolicy.isAllowedProxyTargetHost(targetHost)
            }
        )
        val port = relay.start()
        assertTrue(port in 1..65535, "Expected valid loopback port, got $port")
        var fd = -1
        try {
            fd = meta_net_connect_ip("127.0.0.1", port, 3000)
            assertTrue(fd >= 0, "Expected loopback connect to succeed")
            val req = "CONNECT disallowed.example.com:443 HTTP/1.1\r\n\r\n".encodeToByteArray()
            val wrote = req.usePinned { pinned ->
                meta_net_write_all(fd, pinned.addressOf(0).reinterpret<UByteVar>(), req.size, 3000)
            }
            assertTrue(wrote == 0, "Expected write_all to succeed")
            val respBuf = ByteArray(256)
            val n = respBuf.usePinned { pinned ->
                meta_net_read(fd, pinned.addressOf(0).reinterpret<UByteVar>(), respBuf.size, 3000)
            }
            assertTrue(n > 0, "Expected HTTP response from loopback relay")
            val text = respBuf.decodeToString(0, n)
            assertTrue(text.startsWith("HTTP/1.1 403 Forbidden"), "Unexpected reply: $text")
        } finally {
            if (fd >= 0) meta_net_close(fd)
            relay.stop()
        }
    }

    @Test
    fun systemDnsAndNetworkMonitorOperateCleanlyOnDarwin() {
        val resolved = PlatformSystemDns.resolve("localhost")
        assertTrue(resolved.contains("127.0.0.1") || resolved.contains("::1"), "Unexpected localhost DNS: $resolved")

        val monitor = PlatformNetworkMonitor()
        try {
            val fp = monitor.networkFingerprint()
            assertTrue(fp.isNotBlank(), "Expected non-blank networkFingerprint")
        } finally {
            monitor.stop()
        }
    }
}
