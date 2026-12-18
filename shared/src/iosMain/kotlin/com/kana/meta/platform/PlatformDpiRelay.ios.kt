package com.kana.meta.platform

import com.kana.meta.MetaIosRuntimeBridge
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.TlsClientHelloDesync
import com.kana.meta.platform.iosnet.meta_net_accept
import com.kana.meta.platform.iosnet.meta_net_close
import com.kana.meta.platform.iosnet.meta_net_connect_ip
import com.kana.meta.platform.iosnet.meta_net_listen_loopback
import com.kana.meta.platform.iosnet.meta_net_read
import com.kana.meta.platform.iosnet.meta_net_relay_bidirectional
import com.kana.meta.platform.iosnet.meta_net_resolve_system
import com.kana.meta.platform.iosnet.meta_net_send_oob
import com.kana.meta.platform.iosnet.meta_net_sleep_ms
import com.kana.meta.platform.iosnet.meta_net_write_all
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

@OptIn(ExperimentalForeignApi::class)
actual object PlatformSystemDns {
    actual fun resolve(hostname: String): List<String> {
        val clean = IspBypassPolicy.normalizeHost(hostname)
        if (clean.isEmpty()) return emptyList()
        val buf = ByteArray(2048)
        val count = buf.usePinned { pinned ->
            meta_net_resolve_system(clean, pinned.addressOf(0), buf.size)
        }
        if (count <= 0) return emptyList()
        val zeroIdx = buf.indexOf(0.toByte()).let { if (it < 0) buf.size else it }
        if (zeroIdx <= 0) return emptyList()
        return buf.decodeToString(0, zeroIdx)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }
}

actual object PlatformWebViewProxy {
    actual fun applyLoopbackProxyPort(port: Int, onApplied: (Boolean) -> Unit) {
        MetaIosRuntimeBridge.applyWebViewProxyPort(port, onApplied)
    }
}

@OptIn(ExperimentalForeignApi::class)
actual class PlatformDpiRelay actual constructor(
    private val handler: DpiRelayHandler
) {
    private class StopFlagHolder {
        private val lock = PlatformLock()
        private var refCount: Int = 1
        private var freed: Boolean = false
        private val rawVar: IntVar = nativeHeap.alloc<IntVar>().apply { value = 0 }
        val ptr: CPointer<IntVar> = rawVar.ptr

        fun signalStop() {
            rawVar.value = 1
        }

        fun acquire(): Boolean = lock.withLock {
            if (freed) {
                false
            } else {
                refCount += 1
                true
            }
        }

        fun release() {
            val shouldFree = lock.withLock {
                if (freed) {
                    false
                } else {
                    refCount -= 1
                    if (refCount <= 0) {
                        freed = true
                        true
                    } else {
                        false
                    }
                }
            }
            if (shouldFree) {
                nativeHeap.free(rawVar)
            }
        }
    }

    private val lifecycleLock = PlatformLock()
    private val relayScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var serverFd: Int = -1

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var running: Boolean = false

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var activeStopFlag: StopFlagHolder? = null

    actual val boundPort: Int
        get() = activePort

    actual fun start(): Int {
        if (running && serverFd >= 0 && activePort > 0) {
            return activePort
        }
        return lifecycleLock.withLock {
            if (running && serverFd >= 0 && activePort > 0) {
                return@withLock activePort
            }
            val portResult = memScoped {
                val pVar = alloc<IntVar>()
                pVar.value = 0
                val fd = meta_net_listen_loopback(64, pVar.ptr)
                fd to pVar.value
            }
            val fd = portResult.first
            val port = portResult.second
            if (fd < 0 || port <= 0) {
                if (fd >= 0) meta_net_close(fd)
                activePort = 0
                return@withLock 0
            }
            val holder = StopFlagHolder()
            serverFd = fd
            activePort = port
            activeStopFlag = holder
            running = true
            acceptJob = relayScope.launch {
                runAcceptLoop(fd)
            }
            port
        }
    }

    actual fun closeAllTunnels() {
        lifecycleLock.withLock {
            val prev = activeStopFlag
            prev?.signalStop()
            if (running) {
                activeStopFlag = StopFlagHolder()
            } else {
                activeStopFlag = null
            }
            prev?.release()
        }
    }

    actual fun stop() {
        val jobToCancel: Job?
        val fdToClose: Int
        val flagToRelease: StopFlagHolder?
        lifecycleLock.withLock {
            running = false
            fdToClose = serverFd
            serverFd = -1
            activePort = 0
            jobToCancel = acceptJob
            acceptJob = null
            flagToRelease = activeStopFlag
            activeStopFlag = null
        }
        flagToRelease?.signalStop()
        flagToRelease?.release()
        if (fdToClose >= 0) {
            meta_net_close(fdToClose)
        }
        jobToCancel?.cancel()
    }

    private fun currentStopHolderAcquired(): StopFlagHolder? {
        return lifecycleLock.withLock {
            val holder = activeStopFlag ?: return@withLock null
            if (holder.acquire()) holder else null
        }
    }

    private fun runAcceptLoop(listenFd: Int) {
        while (running && serverFd == listenFd) {
            val clientFd = meta_net_accept(listenFd, 400)
            if (clientFd == -2) continue
            if (clientFd < 0) break
            relayScope.launch {
                handleClient(clientFd)
            }
        }
    }

    private fun handleClient(clientFd: Int) {
        var upstreamFd = -1
        var holder: StopFlagHolder? = null
        try {
            val headerResult = readConnectHeaders(clientFd) ?: return
            val parsed = DpiRelayProtocol.parseConnectTarget(headerResult.first)
            if (parsed == null) {
                writeAll(clientFd, "HTTP/1.1 400 Bad Request\r\n\r\n".encodeToByteArray())
                return
            }
            val (targetHost, targetPort) = parsed
            if (targetPort !in 1..65535 || !handler.isAllowedHost(targetHost)) {
                writeAll(clientFd, "HTTP/1.1 403 Forbidden\r\n\r\n".encodeToByteArray())
                return
            }

            val customProxy = handler.activeCustomProxy(activePort)
            if (customProxy != null) {
                if (customProxy.validationError(activePort) != null) {
                    writeAll(clientFd, "HTTP/1.1 502 Bad Gateway\r\n\r\n".encodeToByteArray())
                    return
                }
                val proxyRes = connectCustomProxy(customProxy, targetHost, targetPort)
                if (proxyRes == null) {
                    writeAll(clientFd, "HTTP/1.1 502 Bad Gateway\r\n\r\n".encodeToByteArray())
                    return
                }
                upstreamFd = proxyRes.first
                val upstreamLeftover = proxyRes.second
                if (!writeAll(clientFd, DpiRelayProtocol.CONNECT_OK_RESPONSE)) return
                if (upstreamLeftover.isNotEmpty() && !writeAll(clientFd, upstreamLeftover)) return
                if (headerResult.second.isNotEmpty() && !writeAll(upstreamFd, headerResult.second)) return
                holder = currentStopHolderAcquired()
                meta_net_relay_bidirectional(clientFd, upstreamFd, holder?.ptr)
                return
            }

            val bypassActive = handler.isBypassActive()
            val resolvedIps = if (bypassActive) {
                handler.resolveTargetIps(targetHost, true)
            } else {
                PlatformSystemDns.resolve(targetHost)
            }
            val orderedIps = DpiRelayProtocol.orderCandidateIps(
                ips = resolvedIps,
                allowLoopback = handler.allowLoopbackTargetForTest()
            ) { handler.isIpOnCooldown(it) }
            if (orderedIps.isEmpty()) {
                writeAll(clientFd, "HTTP/1.1 502 Bad Gateway\r\n\r\n".encodeToByteArray())
                return
            }

            var connectedIp = ""
            for (idx in orderedIps.indices) {
                val ip = orderedIps[idx]
                val timeout = if (idx < orderedIps.lastIndex) {
                    DpiRelayProtocol.UPSTREAM_FAST_CONNECT_TIMEOUT_MS
                } else {
                    DpiRelayProtocol.UPSTREAM_CONNECT_TIMEOUT_MS
                }
                val fd = meta_net_connect_ip(ip, targetPort, timeout)
                if (fd >= 0) {
                    upstreamFd = fd
                    connectedIp = ip
                    handler.onUpstreamIpSucceeded(ip)
                    break
                } else {
                    handler.onUpstreamIpFailed(ip)
                }
            }
            if (upstreamFd < 0) {
                writeAll(clientFd, "HTTP/1.1 502 Bad Gateway\r\n\r\n".encodeToByteArray())
                return
            }

            if (!writeAll(clientFd, DpiRelayProtocol.CONNECT_OK_RESPONSE)) return

            val activeMode = handler.resolveMode(targetHost)
            val shouldDesync = bypassActive &&
                activeMode != IspBypassMode.DOH_ONLY &&
                handler.shouldApplyDesync(targetHost)

            if (shouldDesync) {
                val ok = forwardFirstPacketWithDesync(
                    clientFd = clientFd,
                    prefetched = headerResult.second,
                    upstreamFd = upstreamFd,
                    mode = activeMode
                )
                if (!ok) {
                    if (connectedIp.isNotEmpty()) handler.onUpstreamIpFailed(connectedIp)
                    return
                }
            } else if (headerResult.second.isNotEmpty()) {
                if (!writeAll(upstreamFd, headerResult.second)) {
                    if (connectedIp.isNotEmpty()) handler.onUpstreamIpFailed(connectedIp)
                    return
                }
            }

            holder = currentStopHolderAcquired()
            meta_net_relay_bidirectional(clientFd, upstreamFd, holder?.ptr)
        } catch (_: Throwable) {
        } finally {
            holder?.release()
            if (upstreamFd >= 0) meta_net_close(upstreamFd)
            meta_net_close(clientFd)
        }
    }

    private fun readConnectHeaders(fd: Int): Pair<String, ByteArray>? {
        val acc = ByteArray(DpiRelayProtocol.MAX_CONNECT_HEADER_BYTES)
        var accLen = 0
        val scratch = ByteArray(2048)
        while (accLen < acc.size) {
            val maxRead = minOf(scratch.size, acc.size - accLen)
            val n = readChunk(fd, scratch, maxRead, DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS)
            if (n <= 0) return null
            scratch.copyInto(acc, destinationOffset = accLen, startIndex = 0, endIndex = n)
            accLen += n
            val headerEnd = DpiRelayProtocol.findHeaderTerminatorEnd(acc, accLen)
            if (headerEnd > 0) {
                val headerText = acc.decodeToString(0, headerEnd)
                val leftover = if (headerEnd < accLen) {
                    acc.copyOfRange(headerEnd, accLen)
                } else {
                    ByteArray(0)
                }
                return headerText to leftover
            }
        }
        return null
    }

    private fun forwardFirstPacketWithDesync(
        clientFd: Int,
        prefetched: ByteArray,
        upstreamFd: Int,
        mode: IspBypassMode
    ): Boolean {
        val buf = ByteArray(IspBypassPolicy.MAX_CLIENT_HELLO_BUFFER_BYTES)
        var totalRead = 0
        if (prefetched.isNotEmpty()) {
            val copyLen = prefetched.size.coerceAtMost(buf.size)
            prefetched.copyInto(buf, destinationOffset = 0, startIndex = 0, endIndex = copyLen)
            totalRead = copyLen
        } else {
            val n = readChunk(clientFd, buf, buf.size, DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS)
            if (n <= 0) return false
            totalRead = n
        }

        val scratch = ByteArray(4096)
        if (totalRead < 5 && (buf[0].toInt() and 0xFF) == 0x16) {
            while (totalRead < 5) {
                val need = minOf(5 - totalRead, scratch.size)
                val n = readChunk(clientFd, scratch, need, DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS)
                if (n <= 0) return false
                scratch.copyInto(buf, destinationOffset = totalRead, startIndex = 0, endIndex = n)
                totalRead += n
            }
        }

        if (TlsClientHelloDesync.isTlsHandshakeHeader(buf, totalRead)) {
            val recLen = TlsClientHelloDesync.readTlsRecordLength(buf)
            val fullRecordSize = 5 + recLen
            if (recLen > 0 && fullRecordSize <= buf.size) {
                while (totalRead < fullRecordSize) {
                    val need = minOf(fullRecordSize - totalRead, scratch.size)
                    val n = readChunk(clientFd, scratch, need, DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS)
                    if (n <= 0) return false
                    scratch.copyInto(buf, destinationOffset = totalRead, startIndex = 0, endIndex = n)
                    totalRead += n
                }
            }
        }

        val actions = DpiRelayProtocol.planDesyncActions(buf, totalRead, mode)
        for (action in actions) {
            when (action) {
                is DesyncAction.WriteSlice -> {
                    if (!writeSlice(upstreamFd, action.data, action.offset, action.length)) return false
                }
                is DesyncAction.SleepMs -> meta_net_sleep_ms(action.durationMs)
                is DesyncAction.SendOob -> meta_net_send_oob(upstreamFd, action.byteValue.toUByte())
            }
        }
        return true
    }

    private fun connectCustomProxy(
        proxy: CustomUpstreamProxyConfig,
        targetHost: String,
        targetPort: Int
    ): Pair<Int, ByteArray>? {
        val addresses = if (IspBypassPolicy.isIpLiteral(proxy.normalizedHost)) {
            listOf(proxy.normalizedHost)
        } else {
            PlatformSystemDns.resolve(proxy.normalizedHost)
        }
        for (addr in addresses) {
            val fd = meta_net_connect_ip(addr, proxy.port, DpiRelayProtocol.UPSTREAM_CONNECT_TIMEOUT_MS)
            if (fd < 0) continue
            val leftover = when (proxy.type) {
                CustomProxyType.HTTP -> performHttpConnect(fd, proxy, targetHost, targetPort)
                CustomProxyType.SOCKS5 -> {
                    if (performSocks5Connect(fd, proxy, targetHost, targetPort)) ByteArray(0) else null
                }
                CustomProxyType.NONE -> null
            }
            if (leftover != null) {
                return fd to leftover
            }
            meta_net_close(fd)
        }
        return null
    }

    private fun performHttpConnect(
        fd: Int,
        proxy: CustomUpstreamProxyConfig,
        targetHost: String,
        targetPort: Int
    ): ByteArray? {
        val reqBytes = DpiRelayProtocol.buildUpstreamHttpConnectRequest(proxy, targetHost, targetPort)
        if (!writeAll(fd, reqBytes)) return null
        val acc = ByteArray(DpiRelayProtocol.MAX_CONNECT_HEADER_BYTES)
        var accLen = 0
        val scratch = ByteArray(1024)
        while (accLen < acc.size) {
            val n = readChunk(fd, scratch, minOf(scratch.size, acc.size - accLen), DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS)
            if (n <= 0) return null
            scratch.copyInto(acc, destinationOffset = accLen, startIndex = 0, endIndex = n)
            accLen += n
            val headerEnd = DpiRelayProtocol.findHeaderTerminatorEnd(acc, accLen)
            if (headerEnd > 0) {
                val status = DpiRelayProtocol.parseUpstreamHttpConnectStatus(acc.decodeToString(0, headerEnd))
                if (status !in 200..299) return null
                return if (headerEnd < accLen) acc.copyOfRange(headerEnd, accLen) else ByteArray(0)
            }
        }
        return null
    }

    private fun performSocks5Connect(
        fd: Int,
        proxy: CustomUpstreamProxyConfig,
        targetHost: String,
        targetPort: Int
    ): Boolean {
        val greeting = DpiRelayProtocol.buildSocks5Greeting(proxy.hasCredentials)
        if (!writeAll(fd, greeting)) return false
        val methodReply = readExact(fd, 2) ?: return false
        if ((methodReply[0].toInt() and 0xFF) != 0x05) return false
        when (methodReply[1].toInt() and 0xFF) {
            0x00 -> Unit
            0x02 -> {
                if (!proxy.hasCredentials) return false
                val authPkt = DpiRelayProtocol.buildSocks5UserPassAuth(proxy.username, proxy.password) ?: return false
                if (!writeAll(fd, authPkt)) return false
                val authReply = readExact(fd, 2) ?: return false
                if ((authReply[0].toInt() and 0xFF) != 0x01 || (authReply[1].toInt() and 0xFF) != 0x00) {
                    return false
                }
            }
            else -> return false
        }
        val req = DpiRelayProtocol.buildSocks5DomainConnectRequest(targetHost, targetPort) ?: return false
        if (!writeAll(fd, req)) return false
        val repHead = readExact(fd, 4) ?: return false
        if ((repHead[0].toInt() and 0xFF) != 0x05 || (repHead[1].toInt() and 0xFF) != 0x00) return false
        when (repHead[3].toInt() and 0xFF) {
            0x01 -> readExact(fd, 6) ?: return false
            0x03 -> {
                val lenByte = readExact(fd, 1)?.get(0)?.toInt()?.and(0xFF) ?: return false
                readExact(fd, lenByte + 2) ?: return false
            }
            0x04 -> readExact(fd, 18) ?: return false
            else -> return false
        }
        return true
    }

    private fun readExact(fd: Int, count: Int): ByteArray? {
        if (count <= 0) return ByteArray(0)
        val out = ByteArray(count)
        val scratch = ByteArray(minOf(count, 1024))
        var pos = 0
        while (pos < count) {
            val need = minOf(scratch.size, count - pos)
            val n = readChunk(fd, scratch, need, DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS)
            if (n <= 0) return null
            scratch.copyInto(out, destinationOffset = pos, startIndex = 0, endIndex = n)
            pos += n
        }
        return out
    }

    private fun readChunk(fd: Int, dst: ByteArray, maxLen: Int, timeoutMs: Int): Int {
        if (maxLen <= 0) return 0
        return dst.usePinned { pinned ->
            meta_net_read(fd, pinned.addressOf(0).reinterpret<UByteVar>(), maxLen, timeoutMs)
        }
    }

    private fun writeAll(fd: Int, data: ByteArray): Boolean {
        return writeSlice(fd, data, 0, data.size)
    }

    private fun writeSlice(fd: Int, data: ByteArray, offset: Int, length: Int): Boolean {
        if (length <= 0) return true
        return data.usePinned { pinned ->
            meta_net_write_all(
                fd,
                pinned.addressOf(offset).reinterpret<UByteVar>(),
                length,
                DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS
            ) == 0
        }
    }
}
