package com.kana.meta.data.sync

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.FavoriteSyncPlanner
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.optInt
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import okio.IOException

data class FavoriteSyncResult(
    val downloaded: Int,
    val uploaded: Int,
    val removedLocal: Int,
    val removedRemote: Int,
    val failed: Int,
    val firstSync: Boolean
)

data class FavoriteSyncUiState(
    val running: Boolean = false,
    val writing: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val lastResult: FavoriteSyncResult? = null,
    val errorMessage: String? = null
)

class FavoriteSyncEngine(
    private val database: MetaDatabase,
    private val api: NhentaiApi,
    private val settingsStore: SettingsStore,
    private val onFavoritesMutated: (() -> Unit)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runLock = PlatformLock()
    private var runningFlag: Boolean = false

    private val _state = MutableStateFlow(FavoriteSyncUiState())
    val state: StateFlow<FavoriteSyncUiState> = _state.asStateFlow()

    fun startSync(onCompleted: (() -> Unit)? = null): Boolean {
        val acquired = runLock.withLock {
            if (runningFlag) return@withLock false
            runningFlag = true
            true
        }
        if (!acquired) return false
        _state.value = FavoriteSyncUiState(running = true)
        scope.launch {
            try {
                val result = runSyncInternal()
                _state.value = FavoriteSyncUiState(running = false, lastResult = result)
                onFavoritesMutated?.invoke()
                onCompleted?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MetaLog.e("Favorite sync failed", e)
                _state.value = FavoriteSyncUiState(
                    running = false,
                    errorMessage = NhentaiApi.friendlyErrorMessage(e, "Favorite sync failed")
                )
            } finally {
                runLock.withLock { runningFlag = false }
            }
        }
        return true
    }

    fun dismissBanner() {
        _state.value = _state.value.copy(lastResult = null, errorMessage = null)
    }

    private suspend fun runSyncInternal(): FavoriteSyncResult {
        val remoteItems = fetchAllRemoteFavorites()
        val remoteIds = remoteItems.keys
        val localOldestFirst = database.getFavoriteIdsOldestFirst()
        val localSet = localOldestFirst.toMutableSet()

        val hasBaseline = settingsStore.current.favoriteSyncBaselineReady
        val baseline = if (hasBaseline) database.getSyncBaselineIds() else emptySet()
        val plan = FavoriteSyncPlanner.plan(remoteIds, localOldestFirst, baseline, hasBaseline)

        val deletingRemoteSet = plan.toDeleteRemote.toHashSet()
        var position = 0
        val newestTime = PlatformTime.currentTimeMillis()
        val batchUpserts = ArrayList<Triple<JsonObject, Long?, Boolean>>(remoteItems.size)
        for ((id, itemJson) in remoteItems) {
            if (id in deletingRemoteSet) continue
            if (id in localSet) {
                batchUpserts.add(Triple(itemJson, null, true))
            } else {
                batchUpserts.add(Triple(itemJson, newestTime - position, false))
                position++
            }
        }
        if (batchUpserts.isNotEmpty()) {
            database.upsertFavoriteSummaryBatch(batchUpserts)
        }

        val tally = FavoriteSyncPlanner.Tally()
        val totalWrites = plan.toUpload.size + plan.toDeleteRemote.size
        var completed = 0

        for (id in plan.toUpload) {
            val outcome = writeWithBackoff(id, favorite = true)
            if (outcome == FavoriteSyncPlanner.WriteOutcome.DISABLED) {
                throw IOException("Favorites are disabled on server")
            }
            if (outcome == FavoriteSyncPlanner.WriteOutcome.EXPIRED) {
                throw IOException("Session expired during sync")
            }
            tally.recordUpload(outcome)
            if (outcome == FavoriteSyncPlanner.WriteOutcome.GONE) {
                database.removeFavorite(id)
                localSet.remove(id)
            }
            _state.value = FavoriteSyncUiState(running = true, writing = true, completed = ++completed, total = totalWrites)
            delay(WRITE_SPACING_MS)
        }

        for (id in plan.toDeleteRemote) {
            val outcome = writeWithBackoff(id, favorite = false)
            if (outcome == FavoriteSyncPlanner.WriteOutcome.DISABLED) {
                throw IOException("Favorites are disabled on server")
            }
            if (outcome == FavoriteSyncPlanner.WriteOutcome.EXPIRED) {
                throw IOException("Session expired during sync")
            }
            tally.recordRemoteDelete(outcome)
            _state.value = FavoriteSyncUiState(running = true, writing = true, completed = ++completed, total = totalWrites)
            delay(WRITE_SPACING_MS)
        }

        for (id in plan.toDeleteLocal) {
            database.removeFavorite(id)
            localSet.remove(id)
        }

        val reconciled = HashSet(localSet).apply { addAll(plan.toDownload) }
        if (tally.failed == 0) {
            database.replaceSyncBaseline(reconciled)
            settingsStore.setFavoriteSyncBaselineReady(true)
        }

        return FavoriteSyncResult(
            downloaded = plan.toDownload.size,
            uploaded = tally.uploaded,
            removedLocal = plan.toDeleteLocal.size,
            removedRemote = tally.removedRemote,
            failed = tally.failed,
            firstSync = !hasBaseline
        )
    }

    private suspend fun fetchAllRemoteFavorites(): LinkedHashMap<Int, JsonObject> {
        val items = LinkedHashMap<Int, JsonObject>()
        var page = 1
        var totalPages = 1
        while (page <= totalPages) {
            val (_, numPages, pageItems) = fetchPageWithRetry(page)
            totalPages = numPages
            for (obj in pageItems) {
                val id = obj.optInt("id", -1)
                if (id > 0) items[id] = obj
            }
            _state.value = FavoriteSyncUiState(running = true, writing = false, completed = page, total = totalPages)
            if (totalPages > READ_BURST_PAGES && page < totalPages) {
                delay(WRITE_SPACING_MS)
            }
            page++
        }
        return items
    }

    private suspend fun fetchPageWithRetry(page: Int): Triple<Int, Int, List<JsonObject>> {
        for (attempt in 0 until MAX_ATTEMPTS) {
            try {
                return api.fetchRemoteFavoritesPage(page)
            } catch (e: MetaApiException) {
                val rl = e.apiError as? MetaApiError.RateLimited
                if (rl == null || attempt == MAX_ATTEMPTS - 1) throw e
                val waitSec = (rl.retryAfterSeconds ?: 60).toLong()
                delay((waitSec * 1000L).coerceIn(1000L, 60_000L))
            } catch (e: NhentaiApi.HttpStatusException) {
                if (e.code != 429 || attempt == MAX_ATTEMPTS - 1) throw e
                val waitSec = e.retryAfterHeader?.trim()?.toLongOrNull() ?: 60L
                delay((waitSec * 1000L).coerceIn(1000L, 60_000L))
            }
        }
        throw IOException("Favorites page retry exhausted")
    }

    private suspend fun writeWithBackoff(galleryId: Int, favorite: Boolean): FavoriteSyncPlanner.WriteOutcome {
        for (attempt in 0 until MAX_ATTEMPTS) {
            val (code, ok) = runCatching { api.setOnlineFavorite(galleryId, favorite) }
                .getOrDefault(-1 to false)
            when (code) {
                404 -> return FavoriteSyncPlanner.WriteOutcome.GONE
                503 -> return FavoriteSyncPlanner.WriteOutcome.DISABLED
                401, 403 -> return FavoriteSyncPlanner.WriteOutcome.EXPIRED
                429 -> if (attempt < MAX_ATTEMPTS - 1) delay(60_000L) else return FavoriteSyncPlanner.WriteOutcome.FAILED
                in 200..299 -> return if (ok) FavoriteSyncPlanner.WriteOutcome.OK else FavoriteSyncPlanner.WriteOutcome.FAILED
                else -> return FavoriteSyncPlanner.WriteOutcome.FAILED
            }
        }
        return FavoriteSyncPlanner.WriteOutcome.FAILED
    }

    companion object {
        const val WRITE_SPACING_MS: Long = 4_100L
        private const val READ_BURST_PAGES: Int = 14
        private const val MAX_ATTEMPTS: Int = 4
    }
}
