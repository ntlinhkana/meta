package com.kana.meta.data.nativebridge

import com.kana.meta.platform.PlatformReadWriteLock
import com.kana.meta.platform.pascal.meta_pascal_engine_info
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_clear
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_count
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_load
import com.kana.meta.platform.pascal.meta_pascal_fuzzy_search
import com.kana.meta.platform.pascal.meta_pascal_sha256
import com.kana.meta.platform.pascal.meta_pascal_solve_pow_chunk
import com.kana.meta.platform.withReadLock
import com.kana.meta.platform.withWriteLock
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned

@OptIn(ExperimentalForeignApi::class)
actual object PascalEngine {
    private const val MAX_SEARCH_RESULTS = 512

    private val tagIndexLock = PlatformReadWriteLock()

    actual val isAvailable: Boolean = true
    actual val loadError: String? = null

    actual fun engineInfo(): String {
        return meta_pascal_engine_info()?.toKString() ?: "FPC 3.2.2 (aarch64-ios, static C-ABI v1)"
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
}
