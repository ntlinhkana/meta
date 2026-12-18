package com.kana.meta.core

import com.kana.meta.core.policy.DisguisePrivacyPolicy
import com.kana.meta.core.policy.LauncherIconPreset
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.policy.PinLockGracePeriod
import com.kana.meta.core.policy.PinLockGracePolicy
import com.kana.meta.core.util.CrashCaptureStore
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.InteractiveChallengePolicy
import com.kana.meta.data.prefs.AppFontChoice
import com.kana.meta.data.prefs.FontStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone12PersonalizationSecurityAndResilienceTest {

    @Test
    fun launcherIconPresetRoundTripsAndHonorsLegacyFakeCalculatorFlag() {
        assertEquals(LauncherIconPreset.DEFAULT, LauncherIconPreset.fromStorageKey(null, legacyFakeCalculator = false))
        assertNull(LauncherIconPreset.DEFAULT.iosIconName)
        assertEquals(LauncherIconPreset.CALCULATOR, LauncherIconPreset.fromStorageKey(null, legacyFakeCalculator = true))
        assertEquals("CalculatorIcon", LauncherIconPreset.CALCULATOR.iosIconName)
        assertEquals(LauncherIconPreset.OLED, LauncherIconPreset.fromStorageKey("oled", legacyFakeCalculator = false))
        assertEquals("OledIcon", LauncherIconPreset.OLED.iosIconName)
        assertEquals("CrimsonIcon", LauncherIconPreset.CRIMSON.iosIconName)
        assertEquals("CobaltIcon", LauncherIconPreset.COBALT.iosIconName)
        assertEquals("PaperIcon", LauncherIconPreset.PAPER.iosIconName)
        assertEquals(6, LauncherIconPreset.entries.size)
    }

    @Test
    fun pinLockGracePolicyEnforcesAllFiveModesCorrectly() {
        assertFalse(
            PinLockGracePolicy.shouldLockOnResume(
                pinLockEnabled = false,
                gracePeriod = PinLockGracePeriod.IMMEDIATELY,
                backgroundedAtEpochMs = 1_000L,
                nowEpochMs = 900_000L,
                screenLockedDuringBackground = true
            )
        )
        assertTrue(
            PinLockGracePolicy.shouldLockOnResume(
                pinLockEnabled = true,
                gracePeriod = PinLockGracePeriod.IMMEDIATELY,
                backgroundedAtEpochMs = 1_000L,
                nowEpochMs = 1_050L,
                screenLockedDuringBackground = false
            )
        )
        assertFalse(
            PinLockGracePolicy.shouldLockOnResume(
                pinLockEnabled = true,
                gracePeriod = PinLockGracePeriod.SECONDS_30,
                backgroundedAtEpochMs = 10_000L,
                nowEpochMs = 39_999L,
                screenLockedDuringBackground = false
            )
        )
        assertTrue(
            PinLockGracePolicy.shouldLockOnResume(
                pinLockEnabled = true,
                gracePeriod = PinLockGracePeriod.SECONDS_30,
                backgroundedAtEpochMs = 10_000L,
                nowEpochMs = 40_000L,
                screenLockedDuringBackground = false
            )
        )
        assertFalse(
            PinLockGracePolicy.shouldLockOnResume(
                pinLockEnabled = true,
                gracePeriod = PinLockGracePeriod.ON_SCREEN_OFF,
                backgroundedAtEpochMs = 1_000L,
                nowEpochMs = 9_999_999L,
                screenLockedDuringBackground = false
            )
        )
        assertTrue(
            PinLockGracePolicy.shouldLockOnResume(
                pinLockEnabled = true,
                gracePeriod = PinLockGracePeriod.ON_SCREEN_OFF,
                backgroundedAtEpochMs = 1_000L,
                nowEpochMs = 2_000L,
                screenLockedDuringBackground = true
            )
        )
    }

    @Test
    fun disguisePrivacyPolicyMasksAppNameAndNotifications() {
        assertEquals("Meta", DisguisePrivacyPolicy.maskAppName(false))
        assertEquals("Calculator", DisguisePrivacyPolicy.maskAppName(true))

        val (rawTitle, rawBody) = DisguisePrivacyPolicy.maskNotification(false, "Sensitive Doujin Title", "Saved 42 pages")
        assertEquals("Sensitive Doujin Title", rawTitle)
        assertEquals("Saved 42 pages", rawBody)

        val (dlTitle, dlBody) = DisguisePrivacyPolicy.maskNotification(true, "Sensitive Doujin Title", "Downloading 3/12")
        assertEquals("Calculator", dlTitle)
        assertFalse(dlTitle.contains("Meta"))
        assertFalse(dlTitle.contains("Doujin"))
        assertFalse(dlBody.contains("Doujin"))

        val (updTitle, updBody) = DisguisePrivacyPolicy.maskNotification(true, "Meta Update Available", "Download 1.3(1)")
        assertEquals("System Utility", updTitle)
        assertEquals("Updating data...", updBody)
    }

    @Test
    fun cloudflareChallengeBridgeSuppressesWhenBackgroundedOrOfflineReader() = runBlocking {
        assertTrue(InteractiveChallengePolicy.FOREGROUND_INTERACTIVE.allowInteractiveChallenge)
        assertFalse(InteractiveChallengePolicy.BACKGROUND_SILENT.allowInteractiveChallenge)

        val bridge = CloudflareChallengeBridge(clockMs = { 10_000L })
        assertTrue(bridge.canPresentInteractiveChallenge())

        bridge.setAppForegrounded(false)
        assertFalse(bridge.canPresentInteractiveChallenge())
        assertFalse(bridge.awaitChallengeResolution("https://nhentai.net/", timeoutMs = 500L))
        assertNull(bridge.activeChallenge.value)

        bridge.setAppForegrounded(true)
        assertTrue(bridge.canPresentInteractiveChallenge())

        val waiting = async {
            bridge.awaitChallengeResolution("https://nhentai.net/", timeoutMs = 5_000L)
        }
        delay(25L)
        assertNotNull(bridge.activeChallenge.value)

        bridge.setOfflineReaderSessionActive(true)
        assertFalse(bridge.canPresentInteractiveChallenge())
        assertFalse(waiting.await())
        assertNull(bridge.activeChallenge.value)
    }

    @Test
    fun fontStoreValidatesMagicHeadersAndRejectsCorruptImports() = runBlocking {
        assertTrue(FontStore.hasValidFontMagicHeader(byteArrayOf(0x00, 0x01, 0x00, 0x00, 0, 0, 0, 0, 0, 0, 0, 0)))
        assertTrue(FontStore.hasValidFontMagicHeader("OTTO12345678".encodeToByteArray()))
        assertTrue(FontStore.hasValidFontMagicHeader("true12345678".encodeToByteArray()))
        assertTrue(FontStore.hasValidFontMagicHeader("ttcf12345678".encodeToByteArray()))
        assertFalse(FontStore.hasValidFontMagicHeader("PNG\r\n\u001a\n12345".encodeToByteArray()))
        assertFalse(FontStore.hasValidFontMagicHeader(ByteArray(8)))

        val tmpDir = PlatformFs.createTempDir("m12_font_test")
        try {
            val prefs = InMemoryKeyValueStore()
            val store = FontStore(prefs = prefs, appSupportDir = tmpDir, loadInitialAsync = false)
            assertEquals(AppFontChoice.DEFAULT, store.state.value.choice)

            assertFalse(store.selectChoice(AppFontChoice.CUSTOM))
            assertTrue(store.selectChoice(AppFontChoice.SERIF))
            assertEquals(AppFontChoice.SERIF, store.state.value.choice)

            val corruptFile = tmpDir / "bad.ttf"
            PlatformFs.atomicWriteBytes(corruptFile, ByteArray(128) { 0x41 })
            val importRes = store.importCustomFontFromPath(corruptFile, "bad.ttf")
            assertTrue(importRes.isFailure)

            store.resetToDefault()
            assertEquals(AppFontChoice.DEFAULT, store.state.value.choice)
            assertFalse(store.state.value.hasCustomFile)
        } finally {
            PlatformFs.deleteRecursively(tmpDir)
        }
    }

    @Test
    fun crashCaptureStoreWritesTruncatesAt32KbReadsAndClears() {
        val tmpDir = PlatformFs.createTempDir("m12_crash_test")
        try {
            assertFalse(CrashCaptureStore.hasLastCrashLog(appSupportDir = tmpDir))
            assertNull(CrashCaptureStore.readLastCrashLog(appSupportDir = tmpDir))

            val oversized = "HeaderLine\n" + "X".repeat(CrashCaptureStore.MAX_CRASH_BYTES + 2048)
            CrashCaptureStore.writeCrashReportSynchronously(report = oversized, appSupportDir = tmpDir)

            assertTrue(CrashCaptureStore.hasLastCrashLog(appSupportDir = tmpDir))
            val crashFile = CrashCaptureStore.crashFilePath(tmpDir)
            val fileSize = PlatformFs.fileSystem.metadataOrNull(crashFile)?.size ?: 0L
            assertTrue(fileSize > 0L && fileSize <= CrashCaptureStore.MAX_CRASH_BYTES.toLong())

            val loaded = CrashCaptureStore.readLastCrashLog(appSupportDir = tmpDir)
            assertNotNull(loaded)
            assertTrue(loaded.contains("...[truncated at 32 KB]"))

            CrashCaptureStore.clearLastCrashLog(appSupportDir = tmpDir)
            assertFalse(CrashCaptureStore.hasLastCrashLog(appSupportDir = tmpDir))
            assertNull(CrashCaptureStore.readLastCrashLog(appSupportDir = tmpDir))
        } finally {
            PlatformFs.deleteRecursively(tmpDir)
        }
    }

    @Test
    fun settingsStoreSyncsMilestone12PreferencesAndOtaVersion13() {
        val store = SettingsStore(InMemoryKeyValueStore(), proxyAuthPrefs = InMemoryKeyValueStore())

        store.setLauncherIconPreset(LauncherIconPreset.CRIMSON)
        assertEquals(LauncherIconPreset.CRIMSON, store.current.launcherIconPreset)
        assertFalse(store.current.fakeCalculatorIcon)
        assertFalse(store.current.isCalculatorDisguiseActive)

        store.setLauncherIconPreset(LauncherIconPreset.CALCULATOR)
        assertTrue(store.current.fakeCalculatorIcon)
        assertTrue(store.current.isCalculatorDisguiseActive)

        store.setFakeCalculatorIcon(false)
        assertEquals(LauncherIconPreset.DEFAULT, store.current.launcherIconPreset)
        assertFalse(store.current.isCalculatorDisguiseActive)

        store.setPinLockGracePeriod(PinLockGracePeriod.MINUTES_5)
        store.setReduceMotion(true)
        store.setDismissedOtaCandidate(130002, "deadbeef")
        store.refresh()

        assertEquals(PinLockGracePeriod.MINUTES_5, store.current.pinLockGracePeriod)
        assertTrue(store.current.reduceMotion)
        assertEquals(130002, store.current.dismissedOtaVersionCode)
        assertEquals("deadbeef", store.current.dismissedOtaCommitSha)
        assertEquals(130000, OtaUpdatePolicy.baseCodeForVersion("1.3"))
        assertEquals(130001, OtaUpdatePolicy.versionCodeForBuild(1, "1.3"))
    }

    @Test
    fun runSuspendCatchingRethrowsCancellationExceptionAndCatchesNormalErrors() {
        assertFailsWith<CancellationException> {
            runSuspendCatching {
                throw CancellationException("cancelled job")
            }
        }
        val errResult = runSuspendCatching<Int> {
            error("recoverable")
        }
        assertTrue(errResult.isFailure)
        assertEquals("recoverable", errResult.exceptionOrNull()?.message)
    }
}
