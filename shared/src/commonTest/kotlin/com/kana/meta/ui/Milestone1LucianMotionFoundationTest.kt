package com.kana.meta.ui

import com.kana.meta.core.model.Language
import com.kana.meta.core.policy.SettingsSearchIndex
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.ui.components.lucianLanguageFeedScopeLabel
import com.kana.meta.ui.components.lucianLanguageNativeLabel
import com.kana.meta.ui.components.lucianLanguageShortCode
import com.kana.meta.ui.navigation.MetaRoutes
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Milestone1LucianMotionFoundationTest {

    @Test
    fun motionTokensRespectReduceMotion() {
        assertEquals(600, LucianMotionTokens.durationMs(600, reduceMotion = false))
        assertEquals(1, LucianMotionTokens.durationMs(600, reduceMotion = true))
        assertEquals(45, LucianMotionTokens.delayMs(45, reduceMotion = false))
        assertEquals(0, LucianMotionTokens.delayMs(45, reduceMotion = true))
        assertEquals(0f, LucianMotionTokens.clampUnit(-0.5f))
        assertEquals(1f, LucianMotionTokens.clampUnit(1.5f))
        assertEquals(0.42f, LucianMotionTokens.clampUnit(0.42f))
        val instant = LucianMotionTokens.tweenOrInstant<Float>(durationMillis = 480, delayMillis = 90, reduceMotion = true)
        assertEquals(1, instant.durationMillis)
        assertEquals(0, instant.delay)
        val normal = LucianMotionTokens.tweenOrInstant<Float>(durationMillis = 480, delayMillis = 90, reduceMotion = false)
        assertEquals(480, normal.durationMillis)
        assertEquals(90, normal.delay)
    }

    @Test
    fun slideToUnlockPersistsAndIsIndexed() {
        val prefs = InMemoryKeyValueStore()
        val store = SettingsStore(prefs = prefs, proxyAuthPrefs = InMemoryKeyValueStore())
        assertTrue(store.current.slideToUnlockEnabled)
        store.setSlideToUnlockEnabled(false)
        assertFalse(store.current.slideToUnlockEnabled)
        val reloaded = SettingsStore(prefs = prefs, proxyAuthPrefs = InMemoryKeyValueStore())
        assertFalse(reloaded.current.slideToUnlockEnabled)
        reloaded.setSlideToUnlockEnabled(true)
        assertTrue(reloaded.current.slideToUnlockEnabled)

        val hits = SettingsSearchIndex.search("slide to unlock")
        assertTrue(hits.any { it.key == SettingsStore.KEY_SLIDE_TO_UNLOCK && it.section == "Privacy & Security" })
    }

    @Test
    fun loginRouteSupportsRegisterArgument() {
        assertEquals("login?register={register}", MetaRoutes.LOGIN_PATTERN)
        assertEquals("login?register=false", MetaRoutes.login())
        assertEquals("login?register=false", MetaRoutes.login(register = false))
        assertEquals("login?register=true", MetaRoutes.login(register = true))
    }

    @Test
    fun languageSwitcherLabelsCoverAllSelectableLanguages() {
        assertEquals("ALL", lucianLanguageShortCode(Language.ALL))
        assertEquals("EN", lucianLanguageShortCode(Language.ENGLISH))
        assertEquals("JP", lucianLanguageShortCode(Language.JAPANESE))
        assertEquals("CN", lucianLanguageShortCode(Language.CHINESE))
        for (lang in Language.selectable) {
            assertTrue(lucianLanguageNativeLabel(lang).isNotBlank())
            assertTrue(lucianLanguageFeedScopeLabel(lang).isNotBlank())
        }
    }
}
