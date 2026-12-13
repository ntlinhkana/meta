package com.kana.meta.data.prefs

import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.platform.KeyValueStore
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.PlatformTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MetaAuthStore(
    private val authPrefs: KeyValueStore = KeyValueStoreFactory.open("Auth", secure = true),
    private val tokenPrefs: KeyValueStore = KeyValueStoreFactory.open("UserToken", secure = true)
) {
    fun saveUserToken(token: String, expiresAtMillis: Long) {
        tokenPrefs.edit {
            putString("token", token.trim())
            putLong("expires_at", expiresAtMillis)
        }
    }

    fun saveUserSession(
        accessToken: String,
        refreshToken: String?,
        expiresAtMillis: Long = PlatformTime.currentTimeMillis() + DEFAULT_SESSION_TTL_MS
    ) {
        tokenPrefs.edit {
            putString("token", accessToken.trim())
            putLong("expires_at", expiresAtMillis)
            val trimmedRefresh = refreshToken?.trim().orEmpty()
            if (trimmedRefresh.isNotEmpty()) {
                putString("refresh_token", trimmedRefresh)
            } else {
                remove("refresh_token")
            }
        }
    }

    fun clearUserToken() {
        tokenPrefs.edit { clear() }
    }

    fun getUserToken(): String? {
        val token = tokenPrefs.getString("token", null)?.trim().orEmpty()
        if (token.isEmpty()) return null
        val expiresAt = tokenPrefs.getLong("expires_at", 0L)
        if (expiresAt > 0L && expiresAt <= PlatformTime.currentTimeMillis() && getRefreshToken() == null) {
            clearUserToken()
            return null
        }
        return token
    }

    fun getRefreshToken(): String? {
        return tokenPrefs.getString("refresh_token", null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun updateSessionExpiry(expiresAtMillis: Long) {
        if (expiresAtMillis <= 0L) return
        if (tokenPrefs.contains("token")) {
            tokenPrefs.edit { putLong("expires_at", expiresAtMillis) }
        }
    }

    fun saveApiKey(apiKey: String, valid: Boolean) {
        authPrefs.edit {
            putString("type", "API_KEY")
            putString("secret", apiKey.trim())
            putBoolean("valid", valid)
        }
    }

    fun clearApiKey() {
        authPrefs.edit { clear() }
    }

    fun getApiKey(): String? {
        val type = authPrefs.getString("type", null)
        val secret = authPrefs.getString("secret", null)?.trim().orEmpty()
        return if (type == "API_KEY" && secret.isNotEmpty()) secret else null
    }

    fun hasValidApiKey(): Boolean {
        if (getApiKey() == null) return false
        return if (!authPrefs.contains("valid")) true else authPrefs.getBoolean("valid", false)
    }

    fun setApiKeyValid(valid: Boolean) {
        if (getApiKey() != null) {
            authPrefs.edit { putBoolean("valid", valid) }
        }
    }

    fun getAuthorizationHeader(): String? {
        getUserToken()?.let { return "User $it" }
        getApiKey()?.let { return "Key $it" }
        return null
    }

    companion object {
        const val DEFAULT_SESSION_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L
    }
}

data class SearchHistoryItem(
    val timestampMillis: Long,
    val rawValue: String
) {
    val displayValue: String
        get() = FormattingUtils.cleanLegacySearchHistoryEntry(rawValue)
}

class SearchHistoryStore(
    private val historyPrefs: KeyValueStore = KeyValueStoreFactory.open("History", secure = false),
    private val scrapedTagsPrefs: KeyValueStore = KeyValueStoreFactory.open("ScrapedTags", secure = false)
) {
    private val _recentSearches = MutableStateFlow(loadSearches())
    val recentSearches: StateFlow<List<SearchHistoryItem>> = _recentSearches.asStateFlow()

    private val _tagMinCount = MutableStateFlow(scrapedTagsPrefs.getInt("min_count", 25))
    val tagMinCount: StateFlow<Int> = _tagMinCount.asStateFlow()

    private val _tagSortByName = MutableStateFlow(scrapedTagsPrefs.getBoolean("sort_by_name", false))
    val tagSortByName: StateFlow<Boolean> = _tagSortByName.asStateFlow()

    fun addSearch(query: String, keepHistory: Boolean) {
        if (!keepHistory) {
            clearSearches()
            return
        }
        val cleaned = FormattingUtils.cleanLegacySearchHistoryEntry(query)
        if (cleaned.isEmpty()) return
        val updated = _recentSearches.value
            .filterNot { it.displayValue.equals(cleaned, ignoreCase = true) }
            .toMutableList()
        updated.add(0, SearchHistoryItem(PlatformTime.currentTimeMillis(), cleaned))
        persistSearches(updated.take(60))
    }

    fun removeSearch(item: SearchHistoryItem) {
        val updated = _recentSearches.value.filterNot { it.rawValue == item.rawValue }
        persistSearches(updated)
    }

    fun clearSearches() {
        historyPrefs.edit { clear() }
        _recentSearches.value = emptyList()
    }

    fun setTagMinCount(minCount: Int) {
        val clamped = minCount.coerceIn(2, 100)
        scrapedTagsPrefs.edit { putInt("min_count", clamped) }
        _tagMinCount.value = clamped
    }

    fun toggleTagSortByName(): Boolean {
        val next = !_tagSortByName.value
        scrapedTagsPrefs.edit { putBoolean("sort_by_name", next) }
        _tagSortByName.value = next
        return next
    }

    fun scrapedTagsPrefs(): KeyValueStore = scrapedTagsPrefs

    fun refreshScrapedPrefs() {
        _tagMinCount.value = scrapedTagsPrefs.getInt("min_count", 25)
        _tagSortByName.value = scrapedTagsPrefs.getBoolean("sort_by_name", false)
    }

    private fun loadSearches(): List<SearchHistoryItem> {
        val rawSet = historyPrefs.getStringSet("history", emptySet())
        return rawSet.mapNotNull { entry ->
            val pipe = entry.indexOf('|')
            if (pipe <= 0) return@mapNotNull null
            val ts = entry.substring(0, pipe).toLongOrNull() ?: return@mapNotNull null
            val value = entry.substring(pipe + 1)
            if (value.isBlank()) null else SearchHistoryItem(ts, value)
        }.sortedByDescending { it.timestampMillis }
    }

    private fun persistSearches(items: List<SearchHistoryItem>) {
        val set = items.mapTo(HashSet(items.size)) { "${it.timestampMillis}|${it.rawValue}" }
        historyPrefs.edit { putStringSet("history", set) }
        _recentSearches.value = items
    }
}
