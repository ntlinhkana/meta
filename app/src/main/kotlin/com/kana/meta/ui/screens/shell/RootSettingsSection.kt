package com.kana.meta.ui.screens.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.root.NfqueueDesyncMode
import com.kana.meta.data.root.PrivilegeTier
import com.kana.meta.data.root.RootCapability
import com.kana.meta.data.root.RootOpResult
import com.kana.meta.data.root.RootPowerSettings
import com.kana.meta.data.root.RootStatusSnapshot
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.rootPowerSettingsItems(
    container: MetaContainer,
    rootSettings: RootPowerSettings,
    rootStatus: RootStatusSnapshot,
    isVpnActive: Boolean,
    hasCredentialsLock: Boolean,
    activeHighlightCardKey: String,
    scope: CoroutineScope,
    onRequestBiometricGate: (title: String, subtitle: String, onVerified: () -> Unit) -> Unit,
    onOpenLegacyMigrationPreview: () -> Unit,
    onToast: (String) -> Unit
) {
    item(key = "root_status") {
        RootPowerStatusCard(
            rootSettings = rootSettings,
            rootStatus = rootStatus,
            highlighted = activeHighlightCardKey == "root_status",
            onToggleMaster = { wantEnable ->
                if (wantEnable) {
                    val doEnable = {
                        scope.launch {
                            runSuspendCatching {
                                val snap = container.rootManager.enableMasterAndProbe(requestShizukuPermission = true)
                                if (snap.enabled) {
                                    container.dpiBypassManager.applyCurrentSettingsAsync()
                                    onToast("Power Engine active (${snap.backend.label})")
                                } else {
                                    onToast(snap.lastError.ifBlank { "Root or Shizuku access was not granted" })
                                }
                            }.onFailure { err ->
                                onToast("Could not enable Power Engine: ${err.message ?: "unknown error"}")
                            }
                        }
                        Unit
                    }
                    if (hasCredentialsLock) {
                        onRequestBiometricGate(
                            "Enable Root / Shizuku Power",
                            "Verify your identity before granting privileged engine access",
                            doEnable
                        )
                    } else {
                        doEnable()
                    }
                } else {
                    scope.launch {
                        runSuspendCatching {
                            container.rootManager.disableMasterAndCleanup()
                            container.dpiBypassManager.applyCurrentSettingsAsync()
                            onToast("Root / Shizuku Power disabled and cleaned up")
                        }.onFailure { err ->
                            onToast("Power Engine disabled with warning: ${err.message ?: "cleanup incomplete"}")
                        }
                    }
                }
            },
            onCheckAccess = { onComplete ->
                val doCheck = {
                    scope.launch {
                        try {
                            runSuspendCatching {
                                val snap = container.rootManager.checkOrRequestAccess()
                                if (snap.enabled) {
                                    container.dpiBypassManager.applyCurrentSettingsAsync()
                                    onToast("Detected ${snap.backend.label} · ${snap.supportedCount}/${RootCapability.TOTAL_CAPABILITY_COUNT} capabilities")
                                } else {
                                    onToast(snap.lastError.ifBlank { "Neither Root (su) nor Shizuku is available" })
                                }
                            }.onFailure { err ->
                                onToast("Access check failed: ${err.message ?: "unknown error"}")
                            }
                        } finally {
                            onComplete()
                        }
                    }
                    Unit
                }
                if (hasCredentialsLock) {
                    onComplete()
                    onRequestBiometricGate(
                        "Check Root / Shizuku Access",
                        "Verify your identity before probing privileged access",
                        doCheck
                    )
                } else {
                    doCheck()
                }
            }
        )
    }

    item(key = "root_storage") {
        RootStorageCapabilityCard(
            container = container,
            rootSettings = rootSettings,
            rootStatus = rootStatus,
            highlighted = activeHighlightCardKey == "root_storage",
            scope = scope,
            onToast = onToast
        )
    }

    item(key = "root_performance") {
        RootPerformanceCapabilityCard(
            container = container,
            rootSettings = rootSettings,
            rootStatus = rootStatus,
            highlighted = activeHighlightCardKey == "root_performance",
            scope = scope,
            onToast = onToast
        )
    }

    item(key = "root_network") {
        RootNetworkCapabilityCard(
            container = container,
            rootSettings = rootSettings,
            rootStatus = rootStatus,
            isVpnActive = isVpnActive,
            highlighted = activeHighlightCardKey == "root_network",
            scope = scope,
            onToast = onToast
        )
    }

    item(key = "root_updates_migration") {
        RootUpdatesAndMigrationCard(
            container = container,
            rootSettings = rootSettings,
            rootStatus = rootStatus,
            hasCredentialsLock = hasCredentialsLock,
            highlighted = activeHighlightCardKey == "root_updates_migration",
            onRequestBiometricGate = onRequestBiometricGate,
            onOpenLegacyMigrationPreview = onOpenLegacyMigrationPreview,
            onToast = onToast
        )
    }

    item(key = "root_display") {
        RootDisplayCapabilityCard(
            container = container,
            rootSettings = rootSettings,
            rootStatus = rootStatus,
            highlighted = activeHighlightCardKey == "root_display",
            scope = scope,
            onToast = onToast
        )
    }
}

@Composable
private fun RootPowerStatusCard(
    rootSettings: RootPowerSettings,
    rootStatus: RootStatusSnapshot,
    highlighted: Boolean,
    onToggleMaster: (Boolean) -> Unit,
    onCheckAccess: (onComplete: () -> Unit) -> Unit
) {
    val fluent = LocalFluentColors.current
    var checking by remember { mutableStateOf(false) }

    SettingsSectionCard(
        title = "System & Root Power Engine",
        highlighted = highlighted
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = fluent.sunken,
            border = BorderStroke(
                1.dp,
                if (rootStatus.enabled) fluent.accent.copy(alpha = 0.45f) else fluent.border
            )
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (rootStatus.enabled) {
                            "${rootStatus.backend.label} (${if (rootStatus.tier == PrivilegeTier.ROOT) "uid=0" else "uid=2000"})"
                        } else {
                            "Standard Mode (Non-Root)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (rootStatus.enabled) fluent.accent else fluent.textPrimary
                    )
                    Text(
                        text = "${rootStatus.supportedCount}/${RootCapability.TOTAL_CAPABILITY_COUNT} caps",
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textSecondary
                    )
                }
                Text(
                    text = if (rootStatus.daemonRunning) {
                        "meta_rootd: Running · PID ${rootStatus.daemonPid}" +
                            if (rootStatus.kernelInfo.memTotalMb > 0) " · ${rootStatus.kernelInfo.memTotalMb / 1024} GB RAM" else ""
                    } else if (rootStatus.tier == PrivilegeTier.SHIZUKU) {
                        "Shizuku UserService active (Tier 1: ART, Silent OTA, Doze, 120Hz)"
                    } else {
                        "meta_rootd: Stopped · Zero background overhead when off"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
                if (rootStatus.lastError.isNotBlank() && !rootStatus.enabled) {
                    Text(
                        text = rootStatus.lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.danger
                    )
                }
            }
        }

        SettingsToggleRow(
            title = "Enable Root / Shizuku Power",
            subtitle = "Strictly opt-in. Uses persistent meta_rootd (Root) or allowlisted Shizuku UserService. Never exported in backups.",
            checked = rootSettings.masterEnabled,
            onCheckedChange = onToggleMaster
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = {
                    if (checking) return@OutlinedButton
                    checking = true
                    onCheckAccess { checking = false }
                },
                enabled = !checking,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(if (checking) "Checking..." else "Check / Request Access")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootStorageCapabilityCard(
    container: MetaContainer,
    rootSettings: RootPowerSettings,
    rootStatus: RootStatusSnapshot,
    highlighted: Boolean,
    scope: CoroutineScope,
    onToast: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    var fstrimBusy by remember { mutableStateOf(false) }

    val fuseSupported = rootStatus.supports(RootCapability.FUSE_BYPASS) && rootStatus.daemonRunning
    val fdSupported = rootStatus.supports(RootCapability.SCM_RIGHTS_FD) && rootStatus.daemonRunning
    val tmpfsSupported = rootStatus.supports(RootCapability.TMPFS) && rootStatus.daemonRunning
    val mlockSupported = rootStatus.supports(RootCapability.MLOCK) && rootStatus.daemonRunning
    val f2fsSupported = rootStatus.supports(RootCapability.F2FS_COMPRESS) && rootStatus.daemonRunning
    val fstrimSupported = rootStatus.supports(RootCapability.FSTRIM) && rootStatus.tier == PrivilegeTier.ROOT

    SettingsSectionCard(
        title = "Storage & FUSE Bypass",
        highlighted = highlighted
    ) {
        SettingsToggleRow(
            title = "Direct /data/media/0 FUSE Bypass",
            subtitle = capabilitySubtitle(
                rootStatus,
                fuseSupported,
                "Fast native library scanning & gallery folder deletion directly via meta_rootd"
            ),
            checked = rootSettings.fuseBypassEnabled,
            enabled = fuseSupported || rootSettings.fuseBypassEnabled,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(fuseBypassEnabled = enabled) }
                onToast(if (enabled) "FUSE bypass enabled" else "FUSE bypass disabled")
            }
        )
        SettingsToggleRow(
            title = "SCM_RIGHTS Direct Page FD Loading",
            subtitle = capabilitySubtitle(
                rootStatus,
                fdSupported && rootSettings.fuseBypassEnabled,
                "Pass read-only file descriptors directly to Webtoon & zoom tile decoders"
            ),
            checked = rootSettings.scmRightsFdEnabled,
            enabled = (fdSupported && rootSettings.fuseBypassEnabled) || rootSettings.scmRightsFdEnabled,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(scmRightsFdEnabled = enabled) }
            }
        )
        SettingsDivider()
        SettingsToggleRow(
            title = "tmpfs Archive Scratch Disk",
            subtitle = capabilitySubtitle(
                rootStatus,
                tmpfsSupported,
                "Mount bounded RAM scratch at meta_archive_pages (auto-unmounts on low RAM or exit)"
            ),
            checked = rootSettings.tmpfsScratchEnabled,
            enabled = tmpfsSupported || rootSettings.tmpfsScratchEnabled,
            onCheckedChange = { enabled ->
                scope.launch {
                    val res = runSuspendCatching {
                        container.rootManager.setTmpfsScratchEnabled(enabled, rootSettings.tmpfsSizeMb)
                    }.getOrElse { err ->
                        RootOpResult.Err(-5, err.message ?: "tmpfs operation failed")
                    }
                    if (res is RootOpResult.Err) onToast("Could not mount tmpfs: ${res.message}")
                    else onToast(if (enabled) "Mounted ${rootSettings.tmpfsSizeMb} MB tmpfs scratch" else "Unmounted tmpfs scratch")
                }
            }
        )
        if (tmpfsSupported && rootSettings.tmpfsScratchEnabled) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (mb in listOf(64, 128, 256)) {
                    FluentChip(
                        label = "$mb MB",
                        selected = rootSettings.tmpfsSizeMb == mb,
                        onClick = {
                            scope.launch {
                                val res = runSuspendCatching {
                                    container.rootManager.setTmpfsScratchEnabled(true, mb)
                                }.getOrElse { err ->
                                    RootOpResult.Err(-5, err.message ?: "tmpfs resize failed")
                                }
                                if (res is RootOpResult.Err) onToast("Could not resize tmpfs: ${res.message}")
                                else onToast("tmpfs resized to $mb MB")
                            }
                        }
                    )
                }
            }
        }
        SettingsToggleRow(
            title = "Pin Metadata Index in RAM (mlock)",
            subtitle = capabilitySubtitle(
                rootStatus,
                mlockSupported,
                "Keep Entries.db hot in RAM (<= 64 MB cap, requires >= 6 GB device RAM)"
            ),
            checked = rootSettings.mlockIndexEnabled,
            enabled = mlockSupported || rootSettings.mlockIndexEnabled,
            onCheckedChange = { enabled ->
                scope.launch {
                    val res = runSuspendCatching {
                        container.rootManager.setMlockIndexEnabled(enabled)
                    }.getOrElse { err ->
                        RootOpResult.Err(-5, err.message ?: "mlock operation failed")
                    }
                    if (res is RootOpResult.Err) onToast("Could not pin index in RAM: ${res.message}")
                    else onToast(if (enabled) "Pinned Entries.db in RAM" else "Released mlock RAM pin")
                }
            }
        )
        SettingsToggleRow(
            title = "F2FS Transparent Compression",
            subtitle = capabilitySubtitle(
                rootStatus,
                f2fsSupported,
                "Apply FS_COMPR_FL strictly to uncompressed metadata (.db / .json / .xml)"
            ),
            checked = rootSettings.f2fsCompressEnabled,
            enabled = f2fsSupported || rootSettings.f2fsCompressEnabled,
            onCheckedChange = { enabled ->
                scope.launch {
                    val res = runSuspendCatching {
                        container.rootManager.setF2fsCompressEnabled(enabled)
                    }.getOrElse { err ->
                        RootOpResult.Err(-5, err.message ?: "F2FS compression failed")
                    }
                    if (res is RootOpResult.Err) onToast("Could not apply F2FS compression: ${res.message}")
                    else onToast(if (enabled) "Applied F2FS compression to metadata" else "Disabled F2FS compression")
                }
            }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Manual Storage Trim (fstrim)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (fstrimSupported) fluent.textPrimary else fluent.textTertiary
                )
                Text(
                    text = if (fstrimSupported) "Reclaim flash blocks on /data" else unsupportedLabel(rootStatus),
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
            }
            OutlinedButton(
                onClick = {
                    if (fstrimBusy || !fstrimSupported) return@OutlinedButton
                    fstrimBusy = true
                    scope.launch {
                        try {
                            val res = runSuspendCatching {
                                container.rootManager.runFstrim()
                            }.getOrElse { err ->
                                RootOpResult.Err(-5, err.message ?: "fstrim failed")
                            }
                            when (res) {
                                is RootOpResult.Ok -> onToast(res.value)
                                is RootOpResult.Err -> onToast(res.message)
                            }
                        } finally {
                            fstrimBusy = false
                        }
                    }
                },
                enabled = fstrimSupported && !fstrimBusy,
                shape = RoundedCornerShape(10.dp)
            ) {
                if (fstrimBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text("Run fstrim")
                }
            }
        }
    }
}

@Composable
private fun RootPerformanceCapabilityCard(
    container: MetaContainer,
    rootSettings: RootPowerSettings,
    rootStatus: RootStatusSnapshot,
    highlighted: Boolean,
    scope: CoroutineScope,
    onToast: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    var artBusy by remember { mutableStateOf(false) }
    var artStatusLine by remember { mutableStateOf("") }

    val ioprioSupported = rootStatus.supports(RootCapability.IOPRIO_RT) && rootStatus.daemonRunning
    val artSupported = rootStatus.supports(RootCapability.ART_COMPILE)
    val dozeSupported = rootStatus.supports(RootCapability.DOZE_WHITELIST)
    val oomSupported = rootStatus.supports(RootCapability.OOM_ADJ) && rootStatus.daemonRunning

    SettingsSectionCard(
        title = "Performance, ART & Background Survival",
        highlighted = highlighted
    ) {
        SettingsToggleRow(
            title = "I/O Priority Separation (ioprio_set)",
            subtitle = capabilitySubtitle(
                rootStatus,
                ioprioSupported,
                "Prioritize foreground reader tile decoding over background downloads & cache sweeps"
            ),
            checked = rootSettings.ioprioSeparationEnabled,
            enabled = ioprioSupported || rootSettings.ioprioSeparationEnabled,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(ioprioSeparationEnabled = enabled) }
            }
        )
        SettingsDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Optimize App (ART ${if (rootSettings.artUseFullSpeed) "speed" else "speed-profile"})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (artSupported) fluent.textPrimary else fluent.textTertiary
                )
                Text(
                    text = when {
                        artStatusLine.isNotEmpty() -> artStatusLine
                        artSupported -> "Compile bytecode ahead-of-time via Shizuku or Root"
                        else -> unsupportedLabel(rootStatus)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    if (artBusy || !artSupported) return@Button
                    artBusy = true
                    artStatusLine = "Compiling..."
                    scope.launch {
                        try {
                            val res = runSuspendCatching {
                                container.rootManager.runArtCompile(rootSettings.artUseFullSpeed)
                            }.getOrElse { err ->
                                RootOpResult.Err(-5, err.message ?: "ART optimization failed")
                            }
                            when (res) {
                                is RootOpResult.Ok -> {
                                    val sec = String.format(Locale.US, "%.1f", res.value / 1000.0)
                                    artStatusLine = "Compiled in ${sec}s"
                                    onToast("ART optimization finished in ${sec}s")
                                }
                                is RootOpResult.Err -> {
                                    artStatusLine = res.message
                                    onToast(res.message)
                                }
                            }
                        } finally {
                            artBusy = false
                        }
                    }
                },
                enabled = artSupported && !artBusy,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                if (artBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = fluent.onAccent
                    )
                } else {
                    Text("Optimize")
                }
            }
        }
        SettingsToggleRow(
            title = "Use Full AOT 'speed' Mode",
            subtitle = "Compiles all methods for peak throughput (uses noticeably larger .odex storage than speed-profile)",
            checked = rootSettings.artUseFullSpeed,
            enabled = artSupported || rootSettings.artUseFullSpeed,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(artUseFullSpeed = enabled) }
            }
        )
        SettingsToggleRow(
            title = "Auto-Optimize After OTA Install",
            subtitle = "Run ART compilation once automatically after each Meta version update",
            checked = rootSettings.autoArtCompileAfterOta,
            enabled = artSupported || rootSettings.autoArtCompileAfterOta,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(autoArtCompileAfterOta = enabled) }
            }
        )
        SettingsDivider()
        SettingsToggleRow(
            title = "Exempt from Doze & Background Limits",
            subtitle = capabilitySubtitle(
                rootStatus,
                dozeSupported,
                "Whitelist Meta in deviceidle and allow RUN_ANY_IN_BACKGROUND (reverses when off)"
            ),
            checked = rootSettings.dozeExemptEnabled,
            enabled = dozeSupported || rootSettings.dozeExemptEnabled,
            onCheckedChange = { enabled ->
                scope.launch {
                    val res = runSuspendCatching {
                        container.rootManager.setDozeExempt(enabled)
                    }.getOrElse { err ->
                        RootOpResult.Err(-5, err.message ?: "Doze exemption failed")
                    }
                    if (res is RootOpResult.Err) onToast("Could not update Doze exemption: ${res.message}")
                    else onToast(if (enabled) "Added Doze exemption" else "Removed Doze exemption")
                }
            }
        )
        SettingsToggleRow(
            title = "Protect Active Reader / Download from LMKD",
            subtitle = capabilitySubtitle(
                rootStatus,
                oomSupported,
                "Sets oom_score_adj to -50 strictly while Reader or Downloads are active"
            ),
            checked = rootSettings.activeOomProtectEnabled,
            enabled = oomSupported || rootSettings.activeOomProtectEnabled,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(activeOomProtectEnabled = enabled) }
                if (!enabled) {
                    scope.launch {
                        runSuspendCatching { container.rootManager.resetOomScoreAdj() }
                            .onFailure { err -> onToast("OOM reset warning: ${err.message ?: "failed"}") }
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootNetworkCapabilityCard(
    container: MetaContainer,
    rootSettings: RootPowerSettings,
    rootStatus: RootStatusSnapshot,
    isVpnActive: Boolean,
    highlighted: Boolean,
    scope: CoroutineScope,
    onToast: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val nfqSupported = rootStatus.supports(RootCapability.NFQUEUE_DPI) && rootStatus.daemonRunning
    val tcpSupported = rootStatus.tier == PrivilegeTier.ROOT &&
        (rootStatus.supports(RootCapability.TCP_BBR) || rootStatus.supports(RootCapability.TCP_FASTOPEN))

    SettingsSectionCard(
        title = "Network & Kernel DPI",
        highlighted = highlighted
    ) {
        SettingsToggleRow(
            title = "Kernel NFQUEUE Engine (Zero-Loopback)",
            subtitle = when {
                isVpnActive -> "Paused automatically while an external VPN is active"
                !nfqSupported -> unsupportedLabel(rootStatus)
                rootStatus.nfqueueActive -> "Active · Chain META_DPI_OUT (--queue-bypass, DoH enabled)"
                else -> "Intercepts only ClientHello packets in kernel; falls back cleanly to loopback proxy on failure"
            },
            checked = rootSettings.nfqueueDpiEnabled,
            enabled = (nfqSupported && !isVpnActive) || rootSettings.nfqueueDpiEnabled,
            onCheckedChange = { enabled ->
                scope.launch {
                    val res = runSuspendCatching {
                        container.dpiBypassManager.applyKernelNfqueueToggle(enabled)
                    }.getOrElse { err ->
                        container.rootManager.updatePowerSettings { it.copy(nfqueueDpiEnabled = false) }
                        container.dpiBypassManager.applyCurrentSettingsAsync()
                        RootOpResult.Err(-5, err.message ?: "Kernel NFQUEUE failed")
                    }
                    if (res is RootOpResult.Err) {
                        onToast("Could not enable Kernel NFQUEUE (using loopback): ${res.message}")
                    } else {
                        val bypassOn = container.settingsStore.current.ispBypassEnabled
                        onToast(
                            when {
                                !enabled -> "Returned to standard bypass routing"
                                !bypassOn -> "Kernel NFQUEUE armed — turn on Built-in ISP Bypass to activate"
                                else -> "Kernel NFQUEUE DPI engine enabled"
                            }
                        )
                    }
                }
            }
        )
        if (nfqSupported && rootSettings.nfqueueDpiEnabled) {
            Text(
                text = "Desync Strategy",
                style = MaterialTheme.typography.labelMedium,
                color = fluent.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (mode in NfqueueDesyncMode.entries) {
                    FluentChip(
                        label = mode.label,
                        selected = rootSettings.nfqueueDesyncMode == mode,
                        onClick = {
                            container.rootManager.updatePowerSettings { it.copy(nfqueueDesyncMode = mode) }
                            container.dpiBypassManager.applyCurrentSettingsAsync()
                        }
                    )
                }
            }
            if (rootSettings.nfqueueDesyncMode == NfqueueDesyncMode.FAKE_TTL) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Fake Packet TTL (${rootSettings.nfqueueFakeTtl})",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (ttl in listOf(3, 4, 5, 6, 8)) {
                            FluentChip(
                                label = ttl.toString(),
                                selected = rootSettings.nfqueueFakeTtl == ttl,
                                onClick = {
                                    container.rootManager.updatePowerSettings { it.copy(nfqueueFakeTtl = ttl) }
                                    container.dpiBypassManager.applyCurrentSettingsAsync()
                                }
                            )
                        }
                    }
                }
            }
            SettingsToggleRow(
                title = "Include UDP 443 (QUIC)",
                subtitle = "Route initial QUIC packets through META_DPI_OUT",
                checked = rootSettings.nfqueueIncludeQuic,
                onCheckedChange = { enabled ->
                    container.rootManager.updatePowerSettings { it.copy(nfqueueIncludeQuic = enabled) }
                    container.dpiBypassManager.applyCurrentSettingsAsync()
                }
            )
        }
        SettingsDivider()
        SettingsToggleRow(
            title = "TCP Stack Hints (BBR / Fast Open)",
            subtitle = if (tcpSupported) {
                "System-wide setting — affects whole device. Previous sysctl values are saved and restored when turned off."
            } else {
                unsupportedLabel(rootStatus)
            },
            checked = rootSettings.tcpTuningEnabled,
            enabled = tcpSupported || rootSettings.tcpTuningEnabled,
            onCheckedChange = { enabled ->
                scope.launch {
                    val res = runSuspendCatching {
                        container.rootManager.setTcpTuningEnabled(enabled)
                    }.getOrElse { err ->
                        RootOpResult.Err(-5, err.message ?: "TCP tuning failed")
                    }
                    if (res is RootOpResult.Err) onToast("Could not apply TCP hints: ${res.message}")
                    else onToast(if (enabled) "Applied TCP hints (previous values saved)" else "Restored original TCP sysctl values")
                }
            }
        )
    }
}

@Composable
private fun RootUpdatesAndMigrationCard(
    container: MetaContainer,
    rootSettings: RootPowerSettings,
    rootStatus: RootStatusSnapshot,
    hasCredentialsLock: Boolean,
    highlighted: Boolean,
    onRequestBiometricGate: (title: String, subtitle: String, onVerified: () -> Unit) -> Unit,
    onOpenLegacyMigrationPreview: () -> Unit,
    onToast: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val otaSupported = rootStatus.supports(RootCapability.SILENT_OTA)
    val legacySupported = rootStatus.supports(RootCapability.DATA_MIGRATION) && rootStatus.daemonRunning

    SettingsSectionCard(
        title = "Updates & Legacy Migration",
        highlighted = highlighted
    ) {
        SettingsToggleRow(
            title = "Silent OTA Install (pm install)",
            subtitle = capabilitySubtitle(
                rootStatus,
                otaSupported,
                "Install verified SHA-256 APKs silently via Shizuku or Root with automatic installer fallback"
            ),
            checked = rootSettings.silentOtaInstallEnabled,
            enabled = otaSupported || rootSettings.silentOtaInstallEnabled,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(silentOtaInstallEnabled = enabled) }
                onToast(if (enabled) "Silent OTA enabled" else "Silent OTA disabled")
            }
        )
        SettingsToggleRow(
            title = "Allow Downgrade / Flavor Switch (-d)",
            subtitle = "Permit pm install -r -d when rolling back a beta or switching Base <-> Celebi",
            checked = rootSettings.silentOtaAllowDowngrade,
            enabled = (otaSupported && rootSettings.silentOtaInstallEnabled) || rootSettings.silentOtaAllowDowngrade,
            onCheckedChange = { enabled ->
                container.rootManager.updatePowerSettings { it.copy(silentOtaAllowDowngrade = enabled) }
            }
        )
        SettingsDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Import Directly from NClientV3 (/data/data)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (legacySupported) fluent.textPrimary else fluent.textTertiary
                )
                Text(
                    text = if (legacySupported) {
                        "Read-only snapshot of legacy Entries.db & prefs into Merge / Replace preview"
                    } else if (rootStatus.enabled && rootStatus.daemonRunning) {
                        "Legacy NClientV3 package data not found on device"
                    } else {
                        unsupportedLabel(rootStatus)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = {
                    if (!legacySupported) return@OutlinedButton
                    if (hasCredentialsLock) {
                        onRequestBiometricGate(
                            "Import Legacy NClientV3 Data",
                            "Verify your identity before reading legacy app data",
                            onOpenLegacyMigrationPreview
                        )
                    } else {
                        onOpenLegacyMigrationPreview()
                    }
                },
                enabled = legacySupported,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Inspect")
            }
        }
    }
}

@Composable
private fun RootDisplayCapabilityCard(
    container: MetaContainer,
    rootSettings: RootPowerSettings,
    rootStatus: RootStatusSnapshot,
    highlighted: Boolean,
    scope: CoroutineScope,
    onToast: (String) -> Unit
) {
    val refreshSupported = rootStatus.supports(RootCapability.REFRESH_RATE)
    SettingsSectionCard(
        title = "Display Refresh Rate",
        highlighted = highlighted
    ) {
        SettingsToggleRow(
            title = "Lock Display to Max Refresh Rate (120Hz)",
            subtitle = capabilitySubtitle(
                rootStatus,
                refreshSupported,
                "Locks min_refresh_rate to display max while Meta is in the foreground and restores on pause"
            ),
            checked = rootSettings.lockMaxRefreshRateEnabled,
            enabled = refreshSupported || rootSettings.lockMaxRefreshRateEnabled,
            onCheckedChange = { enabled ->
                scope.launch {
                    val res = runSuspendCatching {
                        container.rootManager.setLockMaxRefreshRateEnabled(enabled, 120f)
                    }.getOrElse { err ->
                        RootOpResult.Err(-5, err.message ?: "Refresh rate lock failed")
                    }
                    if (res is RootOpResult.Err) {
                        onToast("Could not lock refresh rate: ${res.message}")
                    } else {
                        onToast(if (enabled) "120Hz foreground lock enabled" else "Restored default display refresh rate")
                    }
                }
            }
        )
    }
}

private fun capabilitySubtitle(
    status: RootStatusSnapshot,
    supported: Boolean,
    description: String
): String {
    return if (supported) description else "${unsupportedLabel(status)} · $description"
}

private fun unsupportedLabel(status: RootStatusSnapshot): String {
    return if (!status.enabled) {
        "Enable Root / Shizuku above"
    } else {
        "Unsupported by kernel/ROM"
    }
}
