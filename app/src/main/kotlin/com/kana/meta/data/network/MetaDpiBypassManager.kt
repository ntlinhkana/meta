package com.kana.meta.data.network

import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.TlsClientHelloDesync
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.URI
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class IspBypassProbeStep(
    val mode: IspBypassMode,
    val succeeded: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val detail: String
)

data class IspBypassProbeResult(
    val succeeded: Boolean,
    val selectedMode: IspBypassMode?,
    val latencyMs: Long,
    val summary: String,
    val steps: List<IspBypassProbeStep>
)

data class IspBypassRuntimeStatus(
    val enabled: Boolean = false,
    val effectiveMode: IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT,
    val proxyPort: Int = 0,
    val webViewProxyApplied: Boolean = false,
    val isTesting: Boolean = false,
    val lastProbeSummary: String? = null
)

class MetaDpiBypassManager(
    private val settingsStore: SettingsStore,
    private val onRoutingChanged: () -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lifecycleLock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var probeModeOverride: IspBypassMode? = null

    @Volatile
    private var lastAppliedWebViewPort: Int = -1

    private val activeTunnelCount = AtomicInteger(0)

    private val _runtimeStatus = MutableStateFlow(IspBypassRuntimeStatus())
    val runtimeStatus: StateFlow<IspBypassRuntimeStatus> = _runtimeStatus.asStateFlow()

    val dohDns: MetaDohDns = MetaDohDns(
        isEnabledProvider = { settingsStore.current.ispBypassEnabled || probeModeOverride != null },
        dohProviderSupplier = { settingsStore.current.dohProvider }
    )

    val okHttpProxySelector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val host = uri?.host ?: return listOf(Proxy.NO_PROXY)
            val snap = settingsStore.current
            if (!snap.ispBypassEnabled) return listOf(Proxy.NO_PROXY)
            val effective = IspBypassPolicy.resolveEffectiveMode(
                configuredMode = snap.ispBypassMode,
                autoResolvedMode = snap.ispBypassAutoResolvedMode
            )
            if (effective == IspBypassMode.DOH_ONLY) return listOf(Proxy.NO_PROXY)
            if (!IspBypassPolicy.shouldRouteOkHttpThroughProxy(host, UrlUtils.baseHost())) {
                return listOf(Proxy.NO_PROXY)
            }
            val port = ensureProxyStartedLockedIfNeeded()
            if (port <= 0) return listOf(Proxy.NO_PROXY)
            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            MetaLog.w("Loopback DPI proxy connect failed for ${uri?.host}: ${ioe?.message}")
        }
    }

    fun applyCurrentSettings() {
        val snap = settingsStore.current
        val enabled = snap.ispBypassEnabled
        val effective = IspBypassPolicy.resolveEffectiveMode(
            configuredMode = snap.ispBypassMode,
            autoResolvedMode = snap.ispBypassAutoResolvedMode
        )
        if (enabled) {
            val port = ensureProxyStartedLockedIfNeeded()
            val webViewApplied = syncWebViewProxyOverride(port)
            _runtimeStatus.value = _runtimeStatus.value.copy(
                enabled = true,
                effectiveMode = effective,
                proxyPort = port,
                webViewProxyApplied = webViewApplied
            )
        } else {
            stopProxyInternal()
            syncWebViewProxyOverride(0)
            _runtimeStatus.value = _runtimeStatus.value.copy(
                enabled = false,
                effectiveMode = effective,
                proxyPort = 0,
                webViewProxyApplied = false
            )
        }
        onRoutingChanged()
    }

    fun onDohProviderChanged() {
        dohDns.clearCache()
        onRoutingChanged()
    }

    fun shutdown() {
        stopProxyInternal()
        syncWebViewProxyOverride(0)
    }

    private fun ensureProxyStartedLockedIfNeeded(): Int {
        val existingPort = activePort
        val existingSocket = serverSocket
        if (existingPort > 0 && existingSocket != null && !existingSocket.isClosed) {
            return existingPort
        }
        return synchronized(lifecycleLock) {
            val recheckSocket = serverSocket
            if (activePort > 0 && recheckSocket != null && !recheckSocket.isClosed) {
                return@synchronized activePort
            }
            try {
                val loopback = InetAddress.getByName("127.0.0.1")
                val ss = ServerSocket(0, 64, loopback)
                val boundPort = ss.localPort
                serverSocket = ss
                activePort = boundPort
                acceptJob?.cancel()
                acceptJob = scope.launch {
                    runAcceptLoop(ss)
                }
                MetaLog.i("Started local DPI loopback proxy on 127.0.0.1:$boundPort")
                boundPort
            } catch (e: Exception) {
                MetaLog.e("Failed to start local DPI loopback proxy", e)
                activePort = 0
                0
            }
        }
    }

    private fun stopProxyInternal() {
        synchronized(lifecycleLock) {
            acceptJob?.cancel()
            acceptJob = null
            runCatching { serverSocket?.close() }
            serverSocket = null
            activePort = 0
        }
    }

    private fun syncWebViewProxyOverride(port: Int): Boolean {
        if (port == lastAppliedWebViewPort) {
            return port > 0
        }
        val supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        }.getOrDefault(false)
        if (!supported) return false
        lastAppliedWebViewPort = port
        mainHandler.post {
            try {
                val directExecutor = Executor { runnable -> runnable.run() }
                val controller = ProxyController.getInstance()
                if (port > 0) {
                    val config = ProxyConfig.Builder()
                        .addProxyRule("127.0.0.1:$port")
                        .addBypassRule("<local>")
                        .addBypassRule("localhost")
                        .addBypassRule("127.0.0.1")
                        .addBypassRule("[::1]")
                        .addBypassRule("1.1.1.1")
                        .addBypassRule("1.0.0.1")
                        .addBypassRule("8.8.8.8")
                        .addBypassRule("9.9.9.9")
                        .addBypassRule("github.com")
                        .addBypassRule("*.github.com")
                        .addBypassRule("*.githubusercontent.com")
                        .build()
                    controller.setProxyOverride(config, directExecutor) {
                        MetaLog.d("WebView ProxyController applied for 127.0.0.1:$port")
                    }
                    _runtimeStatus.value = _runtimeStatus.value.copy(webViewProxyApplied = true)
                } else {
                    controller.clearProxyOverride(directExecutor) {
                        MetaLog.d("WebView ProxyController cleared")
                    }
                    _runtimeStatus.value = _runtimeStatus.value.copy(webViewProxyApplied = false)
                }
            } catch (t: Throwable) {
                MetaLog.w("WebView ProxyController update skipped: ${t.message}")
                _runtimeStatus.value = _runtimeStatus.value.copy(webViewProxyApplied = false)
            }
        }
        return port > 0
    }

    private suspend fun runAcceptLoop(ss: ServerSocket) {
        while (scope.isActive && !ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (_: SocketException) {
                break
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: IOException) {
                if (ss.isClosed) break
                MetaLog.w("Loopback proxy accept error: ${e.message}")
                continue
            }
            scope.launch {
                activeTunnelCount.incrementAndGet()
                try {
                    handleClientTunnel(client)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                } finally {
                    activeTunnelCount.decrementAndGet()
                    runCatching { client.close() }
                }
            }
        }
    }

    private suspend fun handleClientTunnel(clientSocket: Socket) {
        clientSocket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
        runCatching { clientSocket.tcpNoDelay = true }
        val clientIn = clientSocket.getInputStream()
        val clientOut = clientSocket.getOutputStream()

        val headerBytes = readHttpConnectHeaders(clientIn) ?: return
        val headerText = String(headerBytes, Charsets.ISO_8859_1)
        val parsed = parseConnectTarget(headerText)
        if (parsed == null) {
            writeStatusAndClose(clientOut, "HTTP/1.1 400 Bad Request\r\n\r\n")
            return
        }
        val (targetHost, targetPort) = parsed
        if (targetPort !in 1..65535 || IspBypassPolicy.isLoopbackOrForbiddenTarget(targetHost)) {
            writeStatusAndClose(clientOut, "HTTP/1.1 403 Forbidden\r\n\r\n")
            return
        }

        val resolvedIps = try {
            dohDns.lookupOrderedForConnect(targetHost, forceDoh = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
        if (resolvedIps.isEmpty()) {
            writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
            return
        }

        val upstreamSocket = connectFirstReachable(resolvedIps, targetPort)
        if (upstreamSocket == null) {
            writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
            return
        }

        try {
            runCatching { upstreamSocket.tcpNoDelay = true }
            clientOut.write(CONNECT_OK_RESPONSE)
            clientOut.flush()

            val activeMode = resolveActiveTunnelMode()
            val shouldDesync = activeMode != IspBypassMode.DOH_ONLY &&
                IspBypassPolicy.shouldApplyDpiDesync(targetHost, UrlUtils.baseHost())

            if (shouldDesync) {
                val handedOff = forwardFirstPacketWithDesync(
                    clientIn = clientIn,
                    upstreamSocket = upstreamSocket,
                    mode = activeMode
                )
                if (!handedOff) return
            }

            clientSocket.soTimeout = RELAY_IDLE_TIMEOUT_MS
            upstreamSocket.soTimeout = RELAY_IDLE_TIMEOUT_MS

            coroutineScope {
                val c2u = async(Dispatchers.IO) {
                    pipeStream(clientIn, upstreamSocket.getOutputStream())
                    runCatching { upstreamSocket.shutdownOutput() }
                }
                val u2c = async(Dispatchers.IO) {
                    pipeStream(upstreamSocket.getInputStream(), clientOut)
                    runCatching { clientSocket.shutdownOutput() }
                }
                awaitAll(c2u, u2c)
            }
        } finally {
            runCatching { upstreamSocket.close() }
        }
    }

    private fun resolveActiveTunnelMode(): IspBypassMode {
        probeModeOverride?.let { return it }
        val snap = settingsStore.current
        return IspBypassPolicy.resolveEffectiveMode(
            configuredMode = snap.ispBypassMode,
            autoResolvedMode = snap.ispBypassAutoResolvedMode
        )
    }

    private fun connectFirstReachable(addresses: List<InetAddress>, port: Int): Socket? {
        for (addr in addresses) {
            if (IspBypassPolicy.isLoopbackOrForbiddenTarget(addr.hostAddress)) continue
            val sock = Socket()
            try {
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(addr, port), UPSTREAM_CONNECT_TIMEOUT_MS)
                return sock
            } catch (_: IOException) {
                runCatching { sock.close() }
            }
        }
        return null
    }

    private fun forwardFirstPacketWithDesync(
        clientIn: InputStream,
        upstreamSocket: Socket,
        mode: IspBypassMode
    ): Boolean {
        val buf = ByteArray(IspBypassPolicy.MAX_CLIENT_HELLO_BUFFER_BYTES)
        val firstRead = try {
            clientIn.read(buf, 0, buf.size)
        } catch (_: IOException) {
            return false
        }
        if (firstRead <= 0) return false

        var totalRead = firstRead
        if (TlsClientHelloDesync.isTlsHandshakeHeader(buf, totalRead)) {
            val recLen = TlsClientHelloDesync.readTlsRecordLength(buf)
            val fullRecordSize = 5 + recLen
            if (recLen > 0 && fullRecordSize <= buf.size) {
                while (totalRead < fullRecordSize) {
                    val n = try {
                        clientIn.read(buf, totalRead, fullRecordSize - totalRead)
                    } catch (_: IOException) {
                        break
                    }
                    if (n <= 0) break
                    totalRead += n
                }
            }
        } else if (totalRead < 5 && (buf[0].toInt() and 0xFF) == 0x16) {
            while (totalRead < 5) {
                val n = try {
                    clientIn.read(buf, totalRead, 5 - totalRead)
                } catch (_: IOException) {
                    break
                }
                if (n <= 0) break
                totalRead += n
            }
            if (TlsClientHelloDesync.isTlsHandshakeHeader(buf, totalRead)) {
                val recLen = TlsClientHelloDesync.readTlsRecordLength(buf)
                val fullRecordSize = 5 + recLen
                if (recLen > 0 && fullRecordSize <= buf.size) {
                    while (totalRead < fullRecordSize) {
                        val n = try {
                            clientIn.read(buf, totalRead, fullRecordSize - totalRead)
                        } catch (_: IOException) {
                            break
                        }
                        if (n <= 0) break
                        totalRead += n
                    }
                }
            }
        }

        val upstreamOut = upstreamSocket.getOutputStream()
        val splitPos = TlsClientHelloDesync.computeSniSplitOffset(buf, totalRead)
        if (splitPos <= 5 || splitPos >= totalRead) {
            upstreamOut.write(buf, 0, totalRead)
            upstreamOut.flush()
            return true
        }

        when (mode) {
            IspBypassMode.TLS_RECORD_SPLIT -> {
                val splitRecords = TlsClientHelloDesync.splitTlsRecordAt(buf, totalRead, splitPos)
                if (splitRecords != null) {
                    upstreamOut.write(splitRecords.first)
                    upstreamOut.flush()
                    sleepSegmentGap()
                    upstreamOut.write(splitRecords.second)
                    upstreamOut.flush()
                } else {
                    upstreamOut.write(buf, 0, splitPos)
                    upstreamOut.flush()
                    sleepSegmentGap()
                    upstreamOut.write(buf, splitPos, totalRead - splitPos)
                    upstreamOut.flush()
                }
            }
            IspBypassMode.TCP_SNI_SPLIT -> {
                upstreamOut.write(buf, 0, splitPos)
                upstreamOut.flush()
                sleepSegmentGap()
                upstreamOut.write(buf, splitPos, totalRead - splitPos)
                upstreamOut.flush()
            }
            IspBypassMode.OOB_DESYNC -> {
                upstreamOut.write(buf, 0, splitPos)
                upstreamOut.flush()
                runCatching {
                    upstreamSocket.sendUrgentData(IspBypassPolicy.OOB_DUMMY_BYTE)
                }
                upstreamOut.flush()
                sleepSegmentGap()
                upstreamOut.write(buf, splitPos, totalRead - splitPos)
                upstreamOut.flush()
            }
            IspBypassMode.DOH_ONLY,
            IspBypassMode.AUTO -> {
                upstreamOut.write(buf, 0, totalRead)
                upstreamOut.flush()
            }
        }
        return true
    }

    private fun sleepSegmentGap() {
        try {
            Thread.sleep(SEGMENT_FLUSH_GAP_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun pipeStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(RELAY_BUFFER_BYTES)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                output.write(buffer, 0, n)
                output.flush()
            }
        } catch (_: IOException) {
        }
    }

    suspend fun testAndAutoSelect(userAgent: String): IspBypassProbeResult = withContext(Dispatchers.IO) {
        _runtimeStatus.value = _runtimeStatus.value.copy(isTesting = true)
        val steps = ArrayList<IspBypassProbeStep>(IspBypassPolicy.AUTO_DETECT_ORDER.size)
        val probeUrl = "${UrlUtils.apiBaseUrl()}config"
        val proxyWasActive = settingsStore.current.ispBypassEnabled
        val port = ensureProxyStartedLockedIfNeeded()
        var winner: IspBypassProbeStep? = null

        try {
            dohDns.clearCache()
            for (candidateMode in IspBypassPolicy.AUTO_DETECT_ORDER) {
                probeModeOverride = candidateMode
                val step = runSingleProbe(
                    mode = candidateMode,
                    probeUrl = probeUrl,
                    proxyPort = port,
                    userAgent = userAgent
                )
                steps.add(step)
                if (step.succeeded) {
                    winner = step
                    break
                }
            }
        } finally {
            probeModeOverride = null
        }

        if (winner != null) {
            settingsStore.setIspBypassEnabled(true)
            settingsStore.setIspBypassMode(winner.mode)
            settingsStore.setIspBypassAutoResolvedMode(winner.mode)
            applyCurrentSettings()
            val summary = "${winner.mode.displayLabel} works (${winner.latencyMs} ms)"
            _runtimeStatus.value = _runtimeStatus.value.copy(
                isTesting = false,
                lastProbeSummary = summary
            )
            IspBypassProbeResult(
                succeeded = true,
                selectedMode = winner.mode,
                latencyMs = winner.latencyMs,
                summary = summary,
                steps = steps
            )
        } else {
            if (proxyWasActive) {
                applyCurrentSettings()
            } else {
                stopProxyInternal()
                syncWebViewProxyOverride(0)
            }
            val summary = "No bypass strategy reached ${UrlUtils.baseHost()}. Check network or try another DoH provider."
            _runtimeStatus.value = _runtimeStatus.value.copy(
                isTesting = false,
                lastProbeSummary = summary
            )
            IspBypassProbeResult(
                succeeded = false,
                selectedMode = null,
                latencyMs = 0L,
                summary = summary,
                steps = steps
            )
        }
    }

    private fun runSingleProbe(
        mode: IspBypassMode,
        probeUrl: String,
        proxyPort: Int,
        userAgent: String
    ): IspBypassProbeStep {
        val startNs = System.nanoTime()
        val builder = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .dns(dohDns)
        if (mode != IspBypassMode.DOH_ONLY && proxyPort > 0) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))
        } else {
            builder.proxy(Proxy.NO_PROXY)
        }
        val client = builder.build()
        val req = Request.Builder()
            .url(probeUrl)
            .header("User-Agent", userAgent)
            .get()
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val code = resp.code
                val ok = code in 200..299 || code == 403 || code == 503
                val detail = if (code in 200..299) {
                    "HTTP $code (${elapsedMs} ms)"
                } else if (code == 403 || code == 503) {
                    "Reached edge (HTTP $code, ${elapsedMs} ms)"
                } else {
                    "HTTP $code"
                }
                IspBypassProbeStep(
                    mode = mode,
                    succeeded = ok,
                    statusCode = code,
                    latencyMs = elapsedMs,
                    detail = detail
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            IspBypassProbeStep(
                mode = mode,
                succeeded = false,
                statusCode = 0,
                latencyMs = elapsedMs,
                detail = e.javaClass.simpleName
            )
        } finally {
            client.connectionPool.evictAll()
        }
    }

    private fun readHttpConnectHeaders(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream(256)
        var state = 0
        while (out.size() < MAX_CONNECT_HEADER_BYTES) {
            val b = try {
                input.read()
            } catch (_: IOException) {
                return null
            }
            if (b < 0) return null
            out.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return out.toByteArray()
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return null
    }

    private fun writeStatusAndClose(out: OutputStream, response: String) {
        runCatching {
            out.write(response.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
    }

    companion object {
        private const val MAX_CONNECT_HEADER_BYTES: Int = 8192
        private const val HANDSHAKE_READ_TIMEOUT_MS: Int = 10_000
        private const val UPSTREAM_CONNECT_TIMEOUT_MS: Int = 5_000
        private const val RELAY_IDLE_TIMEOUT_MS: Int = 60_000
        private const val RELAY_BUFFER_BYTES: Int = 16_384
        private const val SEGMENT_FLUSH_GAP_MS: Long = 2L
        private val CONNECT_OK_RESPONSE: ByteArray =
            "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1)

        fun parseConnectTarget(rawHeader: String): Pair<String, Int>? {
            val firstLine = rawHeader.lineSequence().firstOrNull()?.trim().orEmpty()
            if (!firstLine.startsWith("CONNECT ", ignoreCase = true)) return null
            val parts = firstLine.split(' ').filter { it.isNotEmpty() }
            if (parts.size < 2) return null
            val authority = parts[1].trim()
            if (authority.startsWith("[")) {
                val closeIdx = authority.indexOf(']')
                if (closeIdx <= 1) return null
                val host = authority.substring(1, closeIdx)
                val portPart = authority.substring(closeIdx + 1)
                val port = if (portPart.startsWith(":")) portPart.substring(1).toIntOrNull() else 443
                return if (port != null) host to port else null
            }
            val colonIdx = authority.lastIndexOf(':')
            if (colonIdx <= 0) {
                return authority to 443
            }
            val host = authority.substring(0, colonIdx)
            val port = authority.substring(colonIdx + 1).toIntOrNull() ?: return null
            return host to port
        }
    }
}
