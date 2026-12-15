package com.kana.meta.data.nativebridge

import com.kana.meta.platform.PlatformReadWriteLock
import com.kana.meta.platform.pascal.meta_pascal_engine_info
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_clear
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_count
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_load
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_search
import com.kana.meta.platform.pascal.meta_pascal_gallery_clear
import com.kana.meta.platform.pascal.meta_pascal_gallery_load
import com.kana.meta.platform.pascal.meta_pascal_gallery_search
import com.kana.meta.platform.pascal.meta_pascal_list_download_root_dirs
import com.kana.meta.platform.pascal.meta_pascal_scan_free
import com.kana.meta.platform.pascal.meta_pascal_scan_gallery_dirs_batch
import com.kana.meta.platform.pascal.meta_pascal_sha256
import com.kana.meta.platform.pascal.meta_pascal_solve_pow_chunk
import com.kana.meta.platform.withReadLock
import com.kana.meta.platform.withWriteLock
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value

@OptIn(ExperimentalForeignApi::class)
actual object PascalEngine {
    private const val MAX_SEARCH_RESULTS = 512
    private const val GALLERY_SLOT_COUNT = 4
    private const val GALLERY_FIELD_COUNT = 8

    private val tagIndexLock = PlatformReadWriteLock()
    private val galleryCorpusLocks = Array(GALLERY_SLOT_COUNT) { PlatformReadWriteLock() }

    actual val isAvailable: Boolean = true
    actual val loadError: String? = null

    actual fun engineInfo(): String {
        return meta_pascal_engine_info()?.toKString() ?: "FPC 3.2.4 (aarch64-ios, static C-ABI v1)"
    }

    actual fun sha256(input: ByteArray): ByteArray? {
        val out = ByteArray(32)
        out.usePinned { outPin ->
            val outPtr = outPin.addressOf(0).reinterpret<UByteVar>()
            if (input.isEmpty()) {
                meta_pascal_sha256(null, 0, outPtr)
            } else {
                input.usePinned { inPin ->
                    meta_pascal_sha256(inPin.addressOf(0).reinterpret<UByteVar>(), input.size, outPtr)
                }
            }
        }
        return out
    }

    actual fun solvePowChunk(
        prefixUtf8: ByteArray,
        difficulty: Int,
        startNonce: Long,
        maxIterations: Int
    ): Long {
        if (difficulty <= 0) return 0L
        if (prefixUtf8.isEmpty() || maxIterations <= 0 || startNonce < 0L) return -1L
        return prefixUtf8.usePinned { pin ->
            meta_pascal_solve_pow_chunk(
                challenge = pin.addressOf(0).reinterpret<UByteVar>(),
                challenge_len = prefixUtf8.size,
                difficulty = difficulty,
                start_nonce = startNonce,
                max_iterations = maxIterations
            )
        }
    }

    actual fun loadTagIndex(
        ids: IntArray,
        types: ByteArray,
        counts: IntArray,
        nameOffsets: IntArray,
        nameBytes: ByteArray
    ): Int {
        val tagCount = ids.size
        if (tagCount <= 0 || types.size != tagCount || counts.size != tagCount || nameOffsets.size != tagCount + 1) {
            clearTagIndex()
            return 0
        }
        return tagIndexLock.withWriteLock {
            ids.usePinned { idsPin ->
                types.usePinned { typesPin ->
                    counts.usePinned { countsPin ->
                        nameOffsets.usePinned { offsetsPin ->
                            if (nameBytes.isEmpty()) {
                                meta_pascal_fuzzy_load(
                                    ids = idsPin.addressOf(0),
                                    types = typesPin.addressOf(0).reinterpret<UByteVar>(),
                                    counts = countsPin.addressOf(0),
                                    name_offsets = offsetsPin.addressOf(0),
                                    tag_count = tagCount,
                                    name_bytes = null,
                                    name_bytes_len = 0
                                )
                            } else {
                                nameBytes.usePinned { bytesPin ->
                                    meta_pascal_fuzzy_load(
                                        ids = idsPin.addressOf(0),
                                        types = typesPin.addressOf(0).reinterpret<UByteVar>(),
                                        counts = countsPin.addressOf(0),
                                        name_offsets = offsetsPin.addressOf(0),
                                        tag_count = tagCount,
                                        name_bytes = bytesPin.addressOf(0).reinterpret<UByteVar>(),
                                        name_bytes_len = nameBytes.size
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    actual fun getTagIndexCount(): Int {
        return tagIndexLock.withReadLock {
            meta_pascal_fuzzy_count()
        }
    }

    actual fun searchTags(
        queryUtf8: ByteArray,
        typeFilter: Int,
        minCount: Int,
        limit: Int
    ): IntArray {
        if (queryUtf8.isEmpty() || limit <= 0) return IntArray(0)
        val clampedLimit = limit.coerceAtMost(MAX_SEARCH_RESULTS)
        val outIds = IntArray(clampedLimit)
        val found = tagIndexLock.withReadLock {
            queryUtf8.usePinned { qPin ->
                outIds.usePinned { outPin ->
                    meta_pascal_fuzzy_search(
                        query_utf8 = qPin.addressOf(0).reinterpret<UByteVar>(),
                        query_len = queryUtf8.size,
                        type_filter = typeFilter,
                        min_count = minCount,
                        limit = clampedLimit,
                        out_ids = outPin.addressOf(0)
                    )
                }
            }
        }
        if (found <= 0) return IntArray(0)
        return if (found == outIds.size) outIds else outIds.copyOf(found)
    }

    actual fun clearTagIndex() {
        tagIndexLock.withWriteLock {
            meta_pascal_fuzzy_clear()
        }
    }

    actual fun loadGalleryCorpus(
        corpusId: Int,
        ids: IntArray,
        scores: IntArray,
        offsets: IntArray,
        utf8Data: ByteArray
    ): Int {
        if (corpusId !in 0 until GALLERY_SLOT_COUNT) return 0
        val lock = galleryCorpusLocks[corpusId]
        val itemCount = ids.size
        if (itemCount <= 0 || scores.size != itemCount || offsets.size != itemCount * GALLERY_FIELD_COUNT + 1) {
            lock.withWriteLock {
                meta_pascal_gallery_clear(corpusId)
            }
            return 0
        }
        val emptyByteSentinel = ByteArray(1)
        val safeUtf8 = if (utf8Data.isEmpty()) emptyByteSentinel else utf8Data
        return lock.withWriteLock {
            ids.usePinned { idsPin ->
                scores.usePinned { scoresPin ->
                    offsets.usePinned { offsetsPin ->
                        safeUtf8.usePinned { utf8Pin ->
                            meta_pascal_gallery_load(
                                corpus_id = corpusId,
                                ids = idsPin.addressOf(0),
                                scores = scoresPin.addressOf(0),
                                offsets = offsetsPin.addressOf(0),
                                item_count = itemCount,
                                utf8_bytes = utf8Pin.addressOf(0).reinterpret<UByteVar>(),
                                utf8_bytes_len = utf8Data.size
                            )
                        }
                    }
                }
            }
        }
    }

    actual fun searchGalleryCorpus(
        corpusId: Int,
        queryUtf8: ByteArray,
        limit: Int
    ): IntArray {
        if (corpusId !in 0 until GALLERY_SLOT_COUNT || queryUtf8.isEmpty() || limit <= 0) {
            return IntArray(0)
        }
        val clampedLimit = limit.coerceAtMost(MAX_SEARCH_RESULTS)
        val outIds = IntArray(clampedLimit)
        val found = galleryCorpusLocks[corpusId].withReadLock {
            queryUtf8.usePinned { qPin ->
                outIds.usePinned { outPin ->
                    meta_pascal_gallery_search(
                        corpus_id = corpusId,
                        query_utf8 = qPin.addressOf(0).reinterpret<UByteVar>(),
                        query_len = queryUtf8.size,
                        limit = clampedLimit,
                        out_ids = outPin.addressOf(0)
                    )
                }
            }
        }
        if (found <= 0) return IntArray(0)
        return if (found == outIds.size) outIds else outIds.copyOf(found)
    }

    actual fun clearGalleryCorpus(corpusId: Int) {
        if (corpusId !in 0 until GALLERY_SLOT_COUNT) return
        galleryCorpusLocks[corpusId].withWriteLock {
            meta_pascal_gallery_clear(corpusId)
        }
    }

    actual fun listDownloadRootDirs(rootPathUtf8: ByteArray): ByteArray? {
        if (rootPathUtf8.isEmpty()) return null
        return memScoped {
            val outData = alloc<CPointerVar<UByteVar>>()
            val outLen = alloc<IntVar>()
            val ok = rootPathUtf8.usePinned { pin ->
                meta_pascal_list_download_root_dirs(
                    root_path_utf8 = pin.addressOf(0).reinterpret<UByteVar>(),
                    root_path_len = rootPathUtf8.size,
                    out_data = outData.ptr,
                    out_len = outLen.ptr
                )
            }
            val dataPtr = outData.value
            try {
                if (ok != 1 || dataPtr == null) return@memScoped null
                val len = outLen.value
                if (len <= 0) ByteArray(0) else dataPtr.readBytes(len)
            } finally {
                if (dataPtr != null) {
                    meta_pascal_scan_free(dataPtr)
                }
            }
        }
    }

    actual fun scanGalleryDirsBatch(pathsConcatUtf8: ByteArray, pathOffsets: IntArray): ByteArray? {
        val batchCount = pathOffsets.size - 1
        if (batchCount <= 0 || pathsConcatUtf8.isEmpty()) return null
        return memScoped {
            val outData = alloc<CPointerVar<UByteVar>>()
            val outLen = alloc<IntVar>()
            val ok = pathsConcatUtf8.usePinned { bytesPin ->
                pathOffsets.usePinned { offPin ->
                    meta_pascal_scan_gallery_dirs_batch(
                        paths_concat_utf8 = bytesPin.addressOf(0).reinterpret<UByteVar>(),
                        paths_bytes_len = pathsConcatUtf8.size,
                        path_offsets = offPin.addressOf(0),
                        batch_count = batchCount,
                        out_data = outData.ptr,
                        out_len = outLen.ptr
                    )
                }
            }
            val dataPtr = outData.value
            try {
                if (ok != 1 || dataPtr == null) return@memScoped null
                val len = outLen.value
                if (len <= 0) ByteArray(0) else dataPtr.readBytes(len)
            } finally {
                if (dataPtr != null) {
                    meta_pascal_scan_free(dataPtr)
                }
            }
        }
    }
}
