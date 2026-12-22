package com.kana.meta.core.policy

import com.kana.meta.core.model.Language

/*
 * Shared internal marshaling primitives for Celebi flavor adapters so array
 * packing, ordinal decoding, and index gathering are never duplicated across
 * individual adapter files.
 */
internal object CelebiMarshal {
    val EMPTY_BYTES: ByteArray = ByteArray(0)
    val EMPTY_INTS: IntArray = IntArray(0)
    val EMPTY_LONGS: LongArray = LongArray(0)
    val EMPTY_DOUBLES: DoubleArray = DoubleArray(0)
    val EMPTY_BOOLEANS: BooleanArray = BooleanArray(0)
    val EMPTY_STRINGS: Array<String> = emptyArray()

    @Suppress("UNCHECKED_CAST")
    fun allocStrings(size: Int): Array<String> =
        if (size <= 0) EMPTY_STRINGS else arrayOfNulls<String>(size) as Array<String>

    fun toIntArray(values: Collection<Int>): IntArray {
        val n = values.size
        if (n == 0) return EMPTY_INTS
        val out = IntArray(n)
        var i = 0
        for (v in values) {
            out[i] = v
            i += 1
        }
        return out
    }

    fun toStringArray(values: List<String>, count: Int = values.size): Array<String> {
        if (count <= 0) return EMPTY_STRINGS
        val out = allocStrings(count)
        for (i in 0 until count) {
            out[i] = values[i]
        }
        return out
    }

    fun toHashSet(values: Array<String>): HashSet<String> {
        val out = HashSet<String>(values.size * 2)
        for (i in values.indices) {
            out.add(values[i])
        }
        return out
    }

    fun toLinkedHashSet(values: Array<String>): LinkedHashSet<String> {
        val out = LinkedHashSet<String>(values.size * 2)
        for (i in values.indices) {
            out.add(values[i])
        }
        return out
    }

    fun languageFromOrd(ord: Int): Language = when (ord) {
        0 -> Language.ENGLISH
        1 -> Language.CHINESE
        2 -> Language.JAPANESE
        3 -> Language.ALL
        else -> Language.UNKNOWN
    }

    fun <T> gatherByIndices(
        source: List<T>,
        indices: IntArray,
        indexOffset: Int = 0
    ): List<T> {
        if (indices.isEmpty()) return emptyList()
        val out = ArrayList<T>(indices.size)
        for (i in indices.indices) {
            val pos = indices[i] - indexOffset
            if (pos in source.indices) {
                out.add(source[pos])
            }
        }
        return out
    }

    fun unpackHiInt(packed: Long): Int = (packed ushr 32).toInt()

    fun unpackLoInt(packed: Long): Int = (packed and 0xffffffffL).toInt()

    fun unpackExclusiveRange(packed: Long): IntRange? {
        if (packed < 0L) return null
        val start = unpackHiInt(packed)
        val endExclusive = unpackLoInt(packed)
        return if (start >= 0 && endExclusive > start) start until endExclusive else null
    }
}
