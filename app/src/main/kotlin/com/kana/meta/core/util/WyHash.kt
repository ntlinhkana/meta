package com.kana.meta.core.util

object WyHash {
    private const val P0: Long = 0x2d358dccaa6c78a5L
    private const val P1: Long = -0x7447b46c69d15337L
    private const val P2: Long = 0x4b33a62ed433d4a3L
    private const val P3: Long = 0x4d5a2da51de1aa47L
    private const val M32: Long = 0xFFFF_FFFFL
    private const val HEX_CHARS: String = "0123456789abcdef"

    private fun umulHigh(a: Long, b: Long): Long {
        val ha = a ushr 32
        val la = a and M32
        val hb = b ushr 32
        val lb = b and M32
        val rh = ha * hb
        val rm0 = ha * lb
        val rm1 = hb * la
        val rl = la * lb
        val t = rl + (rm0 shl 32)
        var carry = if (java.lang.Long.compareUnsigned(t, rl) < 0) 1L else 0L
        val lo = t + (rm1 shl 32)
        if (java.lang.Long.compareUnsigned(lo, t) < 0) {
            carry++
        }
        return rh + (rm0 ushr 32) + (rm1 ushr 32) + carry
    }

    private fun wymix(a: Long, b: Long): Long = (a * b) xor umulHigh(a, b)

    fun hash64(data: ByteArray, len: Int = data.size, seedIn: Long = 0L): Long {
        var seed = seedIn xor wymix(seedIn xor P0, P1)
        var a: Long
        var b: Long
        if (len <= 16) {
            if (len >= 4) {
                val s = (len ushr 3) shl 2
                a = (r4(data, 0) shl 32) or r4(data, s)
                b = (r4(data, len - 4) shl 32) or r4(data, len - 4 - s)
            } else if (len > 0) {
                a = ((data[0].toLong() and 0xFFL) shl 16) or
                    ((data[len ushr 1].toLong() and 0xFFL) shl 8) or
                    (data[len - 1].toLong() and 0xFFL)
                b = 0L
            } else {
                a = 0L
                b = 0L
            }
        } else {
            var p = 0
            var i = len
            if (i >= 48) {
                var see1 = seed
                var see2 = seed
                do {
                    seed = wymix(r8(data, p) xor P1, r8(data, p + 8) xor seed)
                    see1 = wymix(r8(data, p + 16) xor P2, r8(data, p + 24) xor see1)
                    see2 = wymix(r8(data, p + 32) xor P3, r8(data, p + 40) xor see2)
                    p += 48
                    i -= 48
                } while (i >= 48)
                seed = seed xor see1 xor see2
            }
            while (i > 16) {
                seed = wymix(r8(data, p) xor P1, r8(data, p + 8) xor seed)
                p += 16
                i -= 16
            }
            a = r8(data, p + i - 16)
            b = r8(data, p + i - 8)
        }
        a = a xor P1
        b = b xor seed
        val lo = a * b
        val hi = umulHigh(a, b)
        return wymix(lo xor P0 xor len.toLong(), hi xor P1)
    }

    fun hashString64(s: String, seedIn: Long = 0L): Long {
        val charLen = s.length
        var seed = seedIn xor wymix(seedIn xor P0, P1)
        var i = 0
        while (i + 8 <= charLen) {
            val w0 = pack4Chars(s, i)
            val w1 = pack4Chars(s, i + 4)
            seed = wymix(w0 xor P1, w1 xor seed)
            i += 8
        }
        var tail0 = 0L
        var tail1 = 0L
        val rem = charLen - i
        for (k in 0 until rem) {
            val c = s[i + k].code.toLong() and 0xFFFFL
            if (k < 4) {
                tail0 = tail0 or (c shl (k * 16))
            } else {
                tail1 = tail1 or (c shl ((k - 4) * 16))
            }
        }
        val a = tail0 xor P1
        val b = tail1 xor seed
        val lo = a * b
        val hi = umulHigh(a, b)
        return wymix(lo xor P0 xor (charLen.toLong() shl 1), hi xor P1)
    }

    fun diskFileName128(key: String, prefix: String = "", suffix: String = ""): String {
        val h1 = hashString64(key, 0L)
        val h2 = hashString64(key, P2)
        val sep = if (prefix.isNotEmpty()) 1 else 0
        val out = CharArray(prefix.length + sep + 32 + suffix.length)
        var pos = 0
        for (i in prefix.indices) {
            out[pos++] = prefix[i]
        }
        if (sep != 0) {
            out[pos++] = '_'
        }
        pos = writeHex16(out, pos, h1)
        pos = writeHex16(out, pos, h2)
        for (i in suffix.indices) {
            out[pos++] = suffix[i]
        }
        return String(out)
    }

    private fun pack4Chars(s: String, offset: Int): Long {
        return (s[offset].code.toLong() and 0xFFFFL) or
            ((s[offset + 1].code.toLong() and 0xFFFFL) shl 16) or
            ((s[offset + 2].code.toLong() and 0xFFFFL) shl 32) or
            ((s[offset + 3].code.toLong() and 0xFFFFL) shl 48)
    }

    private fun writeHex16(dst: CharArray, start: Int, value: Long): Int {
        for (i in 15 downTo 0) {
            dst[start + (15 - i)] = HEX_CHARS[((value ushr (i * 4)) and 0xFL).toInt()]
        }
        return start + 16
    }

    private fun r4(p: ByteArray, o: Int): Long {
        return (p[o].toLong() and 0xFFL) or
            ((p[o + 1].toLong() and 0xFFL) shl 8) or
            ((p[o + 2].toLong() and 0xFFL) shl 16) or
            ((p[o + 3].toLong() and 0xFFL) shl 24)
    }

    private fun r8(p: ByteArray, o: Int): Long = r4(p, o) or (r4(p, o + 4) shl 32)
}
