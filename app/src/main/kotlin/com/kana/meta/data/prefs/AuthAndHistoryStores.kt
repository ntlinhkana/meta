package com.kana.meta.data.prefs

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import com.kana.meta.core.policy.SearchHistoryGroupingPolicy
import com.kana.meta.core.util.FormattingUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class MetaAuthStore(appContext: Context) {
    private val authPrefs: SharedPreferences = appContext.getSharedPreferences("Auth", Context.MODE_PRIVATE)
    private val tokenPrefs: SharedPreferences = appContext.getSharedPreferences("UserToken", Context.MODE_PRIVATE)

    fun saveUserToken(token: String, expiresAtMillis: Long) {
        tokenPrefs.edit {
            putString("token", token.trim())
            putLong("expires_at", expiresAtMillis)
        }
    }

    @SuppressLint("ApplySharedPref")
    fun saveUserSession(
        accessToken: String,
        refreshToken: String?,
        expiresAtMillis: Long = System.currentTimeMillis() + DEFAULT_SESSION_TTL_MS
    ) {
        val trimmedRefresh = refreshToken?.trim().orEmpty()
        tokenPrefs.edit(commit = true) {
            putString("token", accessToken.trim())
            putLong("expires_at", expiresAtMillis)
            if (trimmedRefresh.isNotEmpty()) {
                putString("refresh_token", trimmedRefresh)
            } else {
                remove("refresh_token")
            }
        }
    }

    @SuppressLint("ApplySharedPref")
    fun clearUserToken() {
        tokenPrefs.edit(commit = true) { clear() }
    }

    fun getUserToken(): String? {
        val token = tokenPrefs.getString("token", null)?.trim().orEmpty()
        if (token.isEmpty()) return null
        val expiresAt = tokenPrefs.getLong("expires_at", 0L)
        if (expiresAt > 0L && expiresAt <= System.currentTimeMillis() && getRefreshToken() == null) {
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

    companion object {
        const val DEFAULT_SESSION_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L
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
        if (hasValidApiKey()) {
            getApiKey()?.let { return "Key $it" }
        }
        return null
    }
}

@Immutable
data class SearchHistoryItem(
    val query: String,
    val timestampMs: Long,
    val rawEntries: List<String> = emptyList()
) {
    val normalizedKey: String
        get() = query.trim().lowercase(Locale.ROOT)

    val displayValue: String
        get() = query

    val rawValue: String
        get() = rawEntries.firstOrNull() ?: query
}

class SearchHistoryStore(appContext: Context) {
    private val historyPrefs: SharedPreferences = appContext.getSharedPreferences("History", Context.MODE_PRIVATE)
    private val scrapedTagsPrefs: SharedPreferences = appContext.getSharedPreferences("ScrapedTags", Context.MODE_PRIVATE)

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
        val key = cleaned.lowercase(Locale.ROOT)
        val now = System.currentTimeMillis()
        val newRawEntry = "$now|$cleaned"

        val existingSet = historyPrefs.getStringSet(KEY_HISTORY, emptySet()).orEmpty()
        val retainedRaw = HashSet<String>(existingSet.size + 1)
        for (raw in existingSet) {
            val parsed = parseRawHistoryEntry(raw)
            if (parsed == null || !parsed.cleanedQuery.equals(key, ignoreCase = true)) {
                retainedRaw.add(raw)
            }
        }
        retainedRaw.add(newRawEntry)

        val deduped = aggregateAndSort(retainedRaw).take(MAX_HISTORY_ITEMS)
        val trimmedRawSet = HashSet<String>(deduped.size)
        for (item in deduped) {
            for (raw in item.rawEntries) {
                trimmedRawSet.add(raw)
            }
        }
        historyPrefs.edit { putStringSet(KEY_HISTORY, trimmedRawSet) }
        _recentSearches.value = deduped
    }

    fun removeSearch(item: SearchHistoryItem) {
        removeSearches(listOf(item))
    }

    fun removeSearches(items: Collection<SearchHistoryItem>): Int {
        if (items.isEmpty()) return 0
        val targetKeys = HashSet<String>(items.size)
        val targetRawEntries = HashSet<String>(items.size * 2)
        for (item in items) {
            targetKeys.add(item.normalizedKey)
            targetRawEntries.addAll(item.rawEntries)
        }
        val existingSet = historyPrefs.getStringSet(KEY_HISTORY, emptySet()).orEmpty()
        val remainingRaw = HashSet<String>(existingSet.size)
        for (raw in existingSet) {
            if (raw in targetRawEntries) continue
            val parsed = parseRawHistoryEntry(raw)
            if (parsed != null && parsed.cleanedQuery.lowercase(Locale.ROOT) in targetKeys) continue
            remainingRaw.add(raw)
        }
        val beforeCount = _recentSearches.value.size
        val nextList = aggregateAndSort(remainingRaw)
        historyPrefs.edit { putStringSet(KEY_HISTORY, remainingRaw) }
        _recentSearches.value = nextList
        return (beforeCount - nextList.size).coerceAtLeast(0)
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

    fun scrapedTagsPrefs(): SharedPreferences = scrapedTagsPrefs

    fun refreshScrapedTagsPrefs() {
        val rawMin = try {
            scrapedTagsPrefs.getInt("min_count", 25)
        } catch (_: ClassCastException) {
            25
        }
        val rawSort = try {
            scrapedTagsPrefs.getBoolean("sort_by_name", false)
        } catch (_: ClassCastException) {
            false
        }
        _tagMinCount.value = rawMin.coerceIn(2, 100)
        _tagSortByName.value = rawSort
    }

    private class ParsedRawEntry(
        val rawEntry: String,
        val timestampMs: Long,
        val cleanedQuery: String,
        val hadMultilineNoise: Boolean
    )

    private fun parseRawHistoryEntry(rawEntry: String): ParsedRawEntry? {
        if (rawEntry.isBlank()) return null
        val pipe = rawEntry.indexOf('|')
        val parsedTs: Long
        val rawPayload: String
        if (pipe > 0) {
            val candidateTs = rawEntry.substring(0, pipe).toLongOrNull()
            if (candidateTs != null && SearchHistoryGroupingPolicy.isValidTimestamp(candidateTs)) {
                parsedTs = candidateTs
                rawPayload = rawEntry.substring(pipe + 1)
            } else if (candidateTs != null) {
                parsedTs = 0L
                rawPayload = rawEntry.substring(pipe + 1)
            } else {
                parsedTs = 0L
                rawPayload = rawEntry
            }
        } else {
            parsedTs = 0L
            rawPayload = if (pipe == 0) rawEntry.substring(1) else rawEntry
        }
        val cleaned = FormattingUtils.cleanLegacySearchHistoryEntry(rawPayload)
        if (cleaned.isEmpty()) return null
        val multiline = rawPayload.indexOf('\n') >= 0 || rawPayload.indexOf('\r') >= 0
        return ParsedRawEntry(
            rawEntry = rawEntry,
            timestampMs = parsedTs,
            cleanedQuery = cleaned,
            hadMultilineNoise = multiline
        )
    }

    private fun aggregateAndSort(rawSet: Set<String>): List<SearchHistoryItem> {
        if (rawSet.isEmpty()) return emptyList()
        class Bucket(
            var bestQuery: String,
            var bestTimestampMs: Long,
            var bestHadMultiline: Boolean,
            val rawEntries: ArrayList<String>
        )

        val byKey = LinkedHashMap<String, Bucket>(rawSet.size)
        for (raw in rawSet) {
            val parsed = parseRawHistoryEntry(raw) ?: continue
            val key = parsed.cleanedQuery.lowercase(Locale.ROOT)
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = Bucket(
                    bestQuery = parsed.cleanedQuery,
                    bestTimestampMs = parsed.timestampMs,
                    bestHadMultiline = parsed.hadMultilineNoise,
                    rawEntries = arrayListOf(parsed.rawEntry)
                )
            } else {
                existing.rawEntries.add(parsed.rawEntry)
                val shouldReplaceBest = when {
                    parsed.timestampMs > existing.bestTimestampMs -> true
                    parsed.timestampMs < existing.bestTimestampMs -> false
                    existing.bestHadMultiline && !parsed.hadMultilineNoise -> true
                    else -> false
                }
                if (shouldReplaceBest) {
                    existing.bestQuery = parsed.cleanedQuery
                    existing.bestTimestampMs = parsed.timestampMs
                    existing.bestHadMultiline = parsed.hadMultilineNoise
                }
            }
        }

        return byKey.values
            .map { bucket ->
                SearchHistoryItem(
                    query = bucket.bestQuery,
                    timestampMs = bucket.bestTimestampMs,
                    rawEntries = bucket.rawEntries.toList()
                )
            }
            .sortedWith(
                compareByDescending<SearchHistoryItem> { SearchHistoryGroupingPolicy.isValidTimestamp(it.timestampMs) }
                    .thenByDescending { it.timestampMs }
                    .thenBy { it.normalizedKey }
            )
    }

    private fun loadSearches(): List<SearchHistoryItem> {
        val rawSet = historyPrefs.getStringSet(KEY_HISTORY, emptySet()).orEmpty()
        return aggregateAndSort(rawSet)
    }

    companion object {
        private const val KEY_HISTORY = "history"
        private const val MAX_HISTORY_ITEMS = 120
    }
}
