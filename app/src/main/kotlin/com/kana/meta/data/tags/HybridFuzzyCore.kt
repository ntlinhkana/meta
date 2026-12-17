package com.kana.meta.data.tags

import kotlin.math.abs
import kotlin.math.roundToInt

internal object HybridFuzzyCore {
    const val MAX_QUERY_LEN: Int = 128
    const val MAX_TOKENS: Int = 8
    const val MAX_CAND_TOKENS: Int = 64
    const val FZY_MAX_LEN: Int = 512
    const val SEAWEED_MAX_CAND: Int = 512

    const val FZY_SCORE_MIN: Double = -1.0e30
    const val FZY_SCORE_MAX: Double = 1.0e30
    const val FZY_GAP_LEADING: Double = -0.005
    const val FZY_GAP_TRAILING: Double = -0.005
    const val FZY_GAP_INNER: Double = -0.01
    const val FZY_MATCH_CONSECUTIVE: Double = 1.0
    const val FZY_MATCH_SLASH: Double = 0.9
    const val FZY_MATCH_WORD: Double = 0.8
    const val FZY_MATCH_CAPITAL: Double = 0.7
    const val FZY_MATCH_DOT: Double = 0.6

    const val PROFILE_SHORT_TAG: Int = 0
    const val PROFILE_LONG_GALLERY: Int = 1
    const val PROFILE_GALLERY_ENTITY: Int = 2

    const val TIER_EXACT: Int = 950_000
    const val TIER_PREFIX_MAX: Int = 920_000
    const val TIER_WORD_BOUNDARY_MAX: Int = 850_000
    const val TIER_ACRONYM_MAX: Int = 775_000
    const val TIER_TOKEN_SET_MAX: Int = 715_000
    const val TIER_OSA_TYPO_MAX: Int = 655_000
    const val TIER_FZY_MAX: Int = 555_000
    const val TIER_PARTIAL_MAX: Int = 545_000
    const val MAX_TIE_BOOST: Int = 25_000

    val ASCII_LOWER_LUT: ByteArray = ByteArray(256) { i ->
        if (i in 65..90) (i + 32).toByte() else i.toByte()
    }

    val WORD_SEP_LUT: ByteArray = ByteArray(256) { i ->
        when (i) {
            9, 10, 13, 32, 40, 41, 44, 45, 46, 47, 58, 91, 93, 95, 124 -> 1
            else -> 0
        }
    }

    val CHAR_MASK_LUT: LongArray = LongArray(256) { i ->
        when {
            i in 97..122 -> 1L shl (i - 97)
            i in 65..90 -> 1L shl (i - 65)
            i in 48..57 -> 1L shl (26 + (i - 48))
            i > 32 && WORD_SEP_LUT[i].toInt() == 0 -> 1L shl (36 + ((i * 17) % 28))
            else -> 0L
        }
    }

    private val FZY_BONUS_INDEX: ByteArray = ByteArray(256) { i ->
        when {
            i in 65..90 -> 2
            i in 97..122 || i in 48..57 || i >= 128 -> 1
            else -> 0
        }
    }

    private val FZY_BONUS_STATES: Array<DoubleArray> = Array(3) { DoubleArray(256) }.apply {
        val wordSeps = intArrayOf(32, 45, 95, 91, 40, 58)
        this[1][47] = FZY_MATCH_SLASH
        this[1][124] = FZY_MATCH_SLASH
        this[1][46] = FZY_MATCH_DOT
        this[2][47] = FZY_MATCH_SLASH
        this[2][124] = FZY_MATCH_SLASH
        this[2][46] = FZY_MATCH_DOT
        for (sep in wordSeps) {
            this[1][sep] = FZY_MATCH_WORD
            this[2][sep] = FZY_MATCH_WORD
        }
        for (c in 97..122) {
            this[2][c] = FZY_MATCH_CAPITAL
        }
    }

    class OsaPattern(
        val len: Int,
        val initVP: Long,
        val endMask: Long,
        val block: LongArray
    )

    class TokenSpan(
        val off: Int,
        val len: Int,
        val mask: Long,
        val firstChar: Byte,
        val osaPat: OsaPattern?
    )

    class PreparedQuery(
        val buf: ByteArray,
        val len: Int,
        val mask: Long,
        val distinctChars: Int,
        val firstChar: Byte,
        val secondChar: Byte,
        val tokens: Array<TokenSpan>,
        val fullOsaPat: OsaPattern?,
        val isAsciiAlphaNumOnly: Boolean,
        val numericId: Int
    )

    private class FzyScratch {
        val bonus = DoubleArray(FZY_MAX_LEN)
        val d = DoubleArray(FZY_MAX_LEN)
        val m = DoubleArray(FZY_MAX_LEN)
        val firstPos = IntArray(FZY_MAX_LEN)
        val lastPos = IntArray(FZY_MAX_LEN)
    }

    private val fzyScratchLocal: ThreadLocal<FzyScratch> = object : ThreadLocal<FzyScratch>() {
        override fun initialValue(): FzyScratch = FzyScratch()
    }

    fun normalizeSepByte(b: Byte): Byte {
        val v = b.toInt() and 0xFF
        return if (v == 45 || v == 95) 32.toByte() else b
    }

    fun bytesEqualSepNorm(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Boolean {
        for (i in 0 until len) {
            val ba = a[aOff + i]
            val bb = b[bOff + i]
            if (ba != bb && normalizeSepByte(ba) != normalizeSepByte(bb)) return false
        }
        return true
    }

    fun foldUtf8Lower(
        src: ByteArray,
        srcOff: Int,
        srcLen: Int,
        dst: ByteArray,
        dstOff: Int,
        dstCap: Int
    ): Int {
        if (srcLen <= 0 || dstCap <= 0) return 0
        val end = srcOff + srcLen
        var i = srcOff
        var outLen = 0
        while (i < end && outLen < dstCap) {
            val b0 = src[i].toInt() and 0xFF
            if (b0 < 0x80) {
                dst[dstOff + outLen] = ASCII_LOWER_LUT[b0]
                outLen++
                i++
            } else if (b0 == 0xC3 && i + 1 < end) {
                val b1 = src[i + 1].toInt() and 0xFF
                val folded = when (b1) {
                    in 0x80..0x85, in 0xA0..0xA5 -> 'a'.code
                    0x87, 0xA7 -> 'c'.code
                    in 0x88..0x8B, in 0xA8..0xAB -> 'e'.code
                    in 0x8C..0x8F, in 0xAC..0xAF -> 'i'.code
                    0x91, 0xB1 -> 'n'.code
                    in 0x92..0x96, 0x98, in 0xB2..0xB6, 0xB8 -> 'o'.code
                    in 0x99..0x9C, in 0xB9..0xBC -> 'u'.code
                    0x9D, 0xBD, 0xBF -> 'y'.code
                    else -> 0
                }
                if (folded != 0) {
                    dst[dstOff + outLen] = folded.toByte()
                    outLen++
                    i += 2
                } else {
                    dst[dstOff + outLen] = b0.toByte()
                    outLen++
                    i++
                }
            } else if (b0 == 0xEF && i + 2 < end) {
                val b1 = src[i + 1].toInt() and 0xFF
                val b2 = src[i + 2].toInt() and 0xFF
                if (b1 == 0xBC && b2 in 0x81..0xBF) {
                    dst[dstOff + outLen] = ASCII_LOWER_LUT[b2 - 0x60]
                    outLen++
                    i += 3
                } else if (b1 == 0xBD && b2 in 0x80..0x9E) {
                    dst[dstOff + outLen] = ASCII_LOWER_LUT[b2 - 0x20]
                    outLen++
                    i += 3
                } else {
                    dst[dstOff + outLen] = b0.toByte()
                    outLen++
                    i++
                }
            } else if (b0 == 0xE3 && i + 2 < end &&
                (src[i + 1].toInt() and 0xFF) == 0x80 &&
                (src[i + 2].toInt() and 0xFF) == 0x80
            ) {
                dst[dstOff + outLen] = 32.toByte()
                outLen++
                i += 3
            } else if (b0 == 0xE2 && i + 2 < end && (src[i + 1].toInt() and 0xFF) == 0x80) {
                val b2 = src[i + 2].toInt() and 0xFF
                if (b2 == 0x98 || b2 == 0x99) {
                    dst[dstOff + outLen] = 39.toByte()
                    outLen++
                    i += 3
                } else if (b2 == 0x93 || b2 == 0x94) {
                    dst[dstOff + outLen] = 45.toByte()
                    outLen++
                    i += 3
                } else {
                    dst[dstOff + outLen] = b0.toByte()
                    outLen++
                    i++
                }
            } else {
                dst[dstOff + outLen] = b0.toByte()
                outLen++
                i++
            }
        }
        return outLen
    }

    fun computeMask(buf: ByteArray, off: Int, len: Int): Long {
        var mask = 0L
        val end = off + len
        for (i in off until end) {
            mask = mask or CHAR_MASK_LUT[buf[i].toInt() and 0xFF]
        }
        return mask
    }

    fun logPopBoost(count: Int): Int {
        if (count <= 0) return 0
        var v = count
        var bits = 0
        while (v > 1) {
            v = v ushr 1
            bits++
        }
        val boost = bits * 1100
        return if (boost > MAX_TIE_BOOST) MAX_TIE_BOOST else boost
    }

    fun buildOsaPattern(buf: ByteArray, off: Int, rawLen: Int): OsaPattern {
        val len = rawLen.coerceIn(0, 64)
        val block = LongArray(256)
        val initVP = if (len == 64) -1L else if (len == 0) 0L else (1L shl len) - 1L
        val endMask = if (len == 0) 0L else 1L shl (len - 1)
        for (i in 0 until len) {
            val idx = buf[off + i].toInt() and 0xFF
            block[idx] = block[idx] or (1L shl i)
        }
        val sepBits = block[32] or block[45] or block[95]
        block[32] = sepBits
        block[45] = sepBits
        block[95] = sepBits
        return OsaPattern(len = len, initVP = initVP, endMask = endMask, block = block)
    }

    fun osaDistancePrepared(pat: OsaPattern, cand: ByteArray, candOff: Int, candLen: Int): Int {
        if (pat.len <= 0) return candLen
        if (candLen <= 0) return pat.len

        var vp = pat.initVP
        var vn = 0L
        var d0 = 0L
        var pmOld = 0L
        var currDist = pat.len
        val endMask = pat.endMask
        val block = pat.block
        val end = candOff + candLen

        for (j in candOff until end) {
            val pm = block[cand[j].toInt() and 0xFF]
            val tr = ((d0.inv() and pm) shl 1) and pmOld
            d0 = (((pm and vp) + vp) xor vp) or pm or vn or tr

            var hp = vn or (d0 or vp).inv()
            var hn = d0 and vp

            if ((hp and endMask) != 0L) {
                currDist++
            } else if ((hn and endMask) != 0L) {
                currDist--
            }

            hp = (hp shl 1) or 1L
            hn = hn shl 1
            vp = hn or (d0 or hp).inv()
            vn = hp and d0
            pmOld = pm
        }
        return currDist
    }

    fun osaPrefixMinDistancePrepared(
        pat: OsaPattern,
        cand: ByteArray,
        candOff: Int,
        candLen: Int,
        maxEdit: Int
    ): Int {
        if (pat.len <= 0) return 0
        if (candLen <= 0) return pat.len
        val effMax = if (maxEdit < 0) 0 else maxEdit
        val limitLen = minOf(candLen, pat.len + effMax)
        val minJ = (pat.len - 1 - effMax).coerceAtLeast(0)

        var vp = pat.initVP
        var vn = 0L
        var d0 = 0L
        var pmOld = 0L
        var currDist = pat.len
        var bestDist = pat.len
        val endMask = pat.endMask
        val block = pat.block

        for (j in 0 until limitLen) {
            val pm = block[cand[candOff + j].toInt() and 0xFF]
            val tr = ((d0.inv() and pm) shl 1) and pmOld
            d0 = (((pm and vp) + vp) xor vp) or pm or vn or tr

            var hp = vn or (d0 or vp).inv()
            var hn = d0 and vp

            if ((hp and endMask) != 0L) {
                currDist++
            } else if ((hn and endMask) != 0L) {
                currDist--
            }

            if (j >= minJ && currDist < bestDist) {
                bestDist = currDist
            }

            hp = (hp shl 1) or 1L
            hn = hn shl 1
            vp = hn or (d0 or hp).inv()
            vn = hp and d0
            pmOld = pm
        }
        return bestDist
    }

    fun osaDistance(
        s1: ByteArray,
        off1: Int,
        len1: Int,
        s2: ByteArray,
        off2: Int,
        len2: Int,
        maxDist: Int = -1
    ): Int {
        if (len1 <= 0) return len2
        if (len2 <= 0) return len1
        if (maxDist >= 0 && abs(len1 - len2) > maxDist) return maxDist + 1

        val dist = when {
            len1 <= 64 -> osaDistancePrepared(buildOsaPattern(s1, off1, len1), s2, off2, len2)
            len2 <= 64 -> osaDistancePrepared(buildOsaPattern(s2, off2, len2), s1, off1, len1)
            else -> osaDistanceBanded(s1, off1, len1, s2, off2, len2, maxDist)
        }
        return if (maxDist >= 0 && dist > maxDist) maxDist + 1 else dist
    }

    private fun osaDistanceBanded(
        s1: ByteArray,
        off1: Int,
        rawLen1: Int,
        s2: ByteArray,
        off2: Int,
        rawLen2: Int,
        rawMaxDist: Int
    ): Int {
        val len1 = rawLen1.coerceAtMost(FZY_MAX_LEN)
        val len2 = rawLen2.coerceAtMost(FZY_MAX_LEN)
        val maxDist = if (rawMaxDist < 0) len1 + len2 else rawMaxDist
        if (abs(len1 - len2) > maxDist) return maxDist + 1

        var prev2 = IntArray(len2 + 1) { maxDist + 2 }
        var prev1 = IntArray(len2 + 1) { it }
        var curr = IntArray(len2 + 1)

        for (i in 1..len1) {
            val lo = (i - maxDist).coerceAtLeast(1)
            val hi = (i + maxDist).coerceAtMost(len2)
            curr[0] = i
            if (lo > 1) curr[lo - 1] = maxDist + 2
            if (hi < len2) curr[hi + 1] = maxDist + 2

            var rowMin = maxDist + 2
            val c1 = normalizeSepByte(s1[off1 + i - 1])
            for (j in lo..hi) {
                val c2 = normalizeSepByte(s2[off2 + j - 1])
                val cost = if (c1 == c2) 0 else 1
                var best = prev1[j - 1] + cost
                val del = prev1[j] + 1
                val ins = curr[j - 1] + 1
                if (del < best) best = del
                if (ins < best) best = ins
                if (i > 1 && j > 1 &&
                    c1 == normalizeSepByte(s2[off2 + j - 2]) &&
                    normalizeSepByte(s1[off1 + i - 2]) == c2
                ) {
                    val tr = prev2[j - 2] + 1
                    if (tr < best) best = tr
                }
                curr[j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }
        return prev1[len2]
    }

    fun fzyHasMatch(
        lowerNeedle: ByteArray,
        nOff: Int,
        nLen: Int,
        lowerHaystack: ByteArray,
        hOff: Int,
        hLen: Int
    ): Boolean {
        if (nLen <= 0 || nLen > hLen) return false
        var ni = 0
        var hi = 0
        while (ni < nLen) {
            val target = normalizeSepByte(lowerNeedle[nOff + ni])
            while (hi < hLen && normalizeSepByte(lowerHaystack[hOff + hi]) != target) {
                hi++
            }
            if (hi >= hLen) return false
            hi++
            ni++
        }
        return true
    }

    fun fzyScore(
        lowerNeedle: ByteArray,
        nOff: Int,
        nLen: Int,
        lowerHaystack: ByteArray,
        hOff: Int,
        hLen: Int,
        rawHaystack: ByteArray? = null,
        rawOff: Int = hOff
    ): Double {
        if (nLen <= 0 || hLen <= 0 || nLen > hLen || hLen > FZY_MAX_LEN) return FZY_SCORE_MIN
        if (nLen == hLen) {
            if (!bytesEqualSepNorm(lowerNeedle, nOff, lowerHaystack, hOff, nLen)) return FZY_SCORE_MIN
            return FZY_SCORE_MAX
        }

        val scratch = fzyScratchLocal.get()!!
        val firstPos = scratch.firstPos
        val lastPos = scratch.lastPos
        val bonus = scratch.bonus
        val d = scratch.d
        val m = scratch.m

        var scanJ = 0
        for (i in 0 until nLen) {
            val target = normalizeSepByte(lowerNeedle[nOff + i])
            while (scanJ < hLen && normalizeSepByte(lowerHaystack[hOff + scanJ]) != target) scanJ++
            if (scanJ >= hLen) return FZY_SCORE_MIN
            firstPos[i] = scanJ
            scanJ++
        }

        scanJ = hLen - 1
        for (i in (nLen - 1) downTo 0) {
            val target = normalizeSepByte(lowerNeedle[nOff + i])
            val fPos = firstPos[i]
            while (scanJ >= fPos && normalizeSepByte(lowerHaystack[hOff + scanJ]) != target) scanJ--
            if (scanJ < fPos) return FZY_SCORE_MIN
            lastPos[i] = scanJ
            scanJ--
        }

        val bStart = firstPos[0]
        val bEnd = lastPos[nLen - 1]
        val src = rawHaystack ?: lowerHaystack
        val srcOff = if (rawHaystack != null) rawOff else hOff
        var lastCh = if (bStart == 0) '/'.code else (src[srcOff + bStart - 1].toInt() and 0xFF)
        for (j in bStart..bEnd) {
            val ch = src[srcOff + j].toInt() and 0xFF
            bonus[j] = FZY_BONUS_STATES[FZY_BONUS_INDEX[ch].toInt()][lastCh]
            lastCh = ch
        }

        for (i in 0 until nLen) {
            val fPos = firstPos[i]
            val lPos = lastPos[i]
            var prevScore = FZY_SCORE_MIN
            val gapScore: Double
            val rowEnd: Int
            if (i == nLen - 1) {
                gapScore = FZY_GAP_TRAILING
                rowEnd = hLen - 1
            } else {
                gapScore = FZY_GAP_INNER
                rowEnd = lastPos[i + 1] - 1
            }
            var prevD = if (i > 0 && fPos > 0) d[fPos - 1] else FZY_SCORE_MIN
            var prevM = if (i > 0 && fPos > 0) m[fPos - 1] else FZY_SCORE_MIN
            val nByte = normalizeSepByte(lowerNeedle[nOff + i])

            for (j in fPos..lPos) {
                if (nByte == normalizeSepByte(lowerHaystack[hOff + j])) {
                    var score = FZY_SCORE_MIN
                    if (i == 0) {
                        score = j * FZY_GAP_LEADING + bonus[j]
                    } else if (j > 0) {
                        score = prevM + bonus[j]
                        val alt = prevD + FZY_MATCH_CONSECUTIVE
                        if (alt > score) score = alt
                    }
                    if (i > 0 && j < lPos) {
                        prevD = d[j]
                        prevM = m[j]
                    }
                    d[j] = score
                    val gapCand = prevScore + gapScore
                    prevScore = if (score > gapCand) score else gapCand
                    m[j] = prevScore
                } else {
                    if (i > 0 && j < lPos) {
                        prevD = d[j]
                        prevM = m[j]
                    }
                    d[j] = FZY_SCORE_MIN
                    prevScore += gapScore
                    m[j] = prevScore
                }
            }

            if (i == nLen - 1) {
                for (j in (lPos + 1)..rowEnd) {
                    prevScore += gapScore
                }
                return prevScore
            } else {
                for (j in (lPos + 1)..rowEnd) {
                    d[j] = FZY_SCORE_MIN
                    prevScore += gapScore
                    m[j] = prevScore
                }
            }
        }
        return m[hLen - 1]
    }

    fun partialRatioPercent(
        shorter: ByteArray,
        sOff: Int,
        rawSLen: Int,
        longer: ByteArray,
        lOff: Int,
        rawLLen: Int
    ): Double {
        if (rawSLen <= 0 || rawLLen <= 0) return 0.0
        val sLen = rawSLen.coerceAtMost(MAX_QUERY_LEN)
        val lLen = rawLLen.coerceAtMost(SEAWEED_MAX_CAND)
        if (sLen > lLen) return 0.0

        val hStrand = IntArray(sLen) { it }
        val vStrand = IntArray(lLen) { sLen + it }

        for (i in 0 until sLen) {
            val ch1 = shorter[sOff + i]
            var hs = hStrand[sLen - 1 - i]
            for (j in 0 until lLen) {
                val vs = vStrand[j]
                if (ch1 == longer[lOff + j] || hs > vs) {
                    vStrand[j] = hs
                    hs = vs
                }
            }
            hStrand[sLen - 1 - i] = hs
        }

        val endCol = IntArray(lLen) { -1 }
        val startCol = IntArray(lLen) { -1 }
        for (j in 0 until lLen) {
            val strand = vStrand[j]
            if (strand >= sLen) {
                startCol[j] = strand - sLen
                endCol[strand - sLen] = j
            }
        }

        var bestLcs = 0
        var bestLen = sLen
        var inside = 0

        for (k in 0 until sLen) {
            val e = endCol[k]
            val b = startCol[k]
            if (e in 0..k) inside++
            if (b in 0..k) inside++
            if (e == k) inside--
            val curLen = k + 1
            val curLcs = curLen - inside
            if (curLcs * (sLen + bestLen) > bestLcs * (sLen + curLen)) {
                bestLcs = curLcs
                bestLen = curLen
            }
        }

        for (i in 0 until (lLen - sLen)) {
            val j = i + sLen
            var e = endCol[i]
            var b = startCol[i]
            if (e in i until j) inside--
            if (b in i until j) inside--
            if (e == i) inside++

            e = endCol[j]
            b = startCol[j]
            if (e in (i + 1)..j) inside++
            if (b in (i + 1)..j) inside++
            if (e == j) inside--

            val curLcs = sLen - inside
            if (curLcs * (sLen + bestLen) > bestLcs * (sLen + sLen)) {
                bestLcs = curLcs
                bestLen = sLen
            }
        }

        for (k in (lLen - sLen) until (lLen - 1)) {
            val e = endCol[k]
            val b = startCol[k]
            if (e in k until lLen) inside--
            if (b in k until lLen) inside--
            if (e == k) inside++
            val curLen = lLen - k - 1
            val curLcs = curLen - inside
            if (curLcs * (sLen + bestLen) > bestLcs * (sLen + curLen)) {
                bestLcs = curLcs
                bestLen = curLen
            }
        }

        if (bestLcs <= 0) return 0.0
        return (200.0 * bestLcs) / (sLen + bestLen).toDouble()
    }

    fun prepareQuery(queryUtf8: ByteArray): PreparedQuery? {
        if (queryUtf8.isEmpty()) return null
        val foldedTmp = ByteArray(queryUtf8.size)
        val foldedLen = foldUtf8Lower(queryUtf8, 0, queryUtf8.size, foldedTmp, 0, foldedTmp.size)
        if (foldedLen <= 0) return null

        val buf = ByteArray(foldedLen.coerceAtMost(MAX_QUERY_LEN))
        var outLen = 0
        var prev = 0
        var alphaNumOnly = true
        for (i in 0 until foldedLen) {
            if (outLen >= MAX_QUERY_LEN) break
            val b = foldedTmp[i].toInt() and 0xFF
            if (b <= 32) {
                if (outLen > 0 && prev != 32) {
                    buf[outLen++] = 32
                    prev = 32
                }
            } else {
                buf[outLen++] = b.toByte()
                prev = b
                if (b !in 97..122 && b !in 48..57) {
                    alphaNumOnly = false
                }
            }
        }
        if (outLen > 0 && buf[outLen - 1] == 32.toByte()) {
            outLen--
        }
        if (outLen <= 0) return null

        val mask = computeMask(buf, 0, outLen)
        val distinct = java.lang.Long.bitCount(mask)
        val fullOsa = if (outLen <= 64) buildOsaPattern(buf, 0, outLen) else null

        val numStart = if (outLen >= 2 && buf[0] == '#'.code.toByte()) 1 else 0
        val digitLen = outLen - numStart
        var numericId = -1
        if (digitLen in 1..8) {
            var num = 0L
            var ok = true
            for (i in numStart until outLen) {
                val c = buf[i].toInt() and 0xFF
                if (c !in 48..57) {
                    ok = false
                    break
                }
                num = num * 10L + (c - 48)
            }
            if (ok && num in 1L..99_999_999L) {
                numericId = num.toInt()
            }
        }

        val tokList = ArrayList<TokenSpan>(MAX_TOKENS)
        var i = 0
        while (i < outLen && tokList.size < MAX_TOKENS) {
            while (i < outLen && WORD_SEP_LUT[buf[i].toInt() and 0xFF].toInt() != 0) i++
            if (i >= outLen) break
            val tStart = i
            while (i < outLen && WORD_SEP_LUT[buf[i].toInt() and 0xFF].toInt() == 0) i++
            val tLen = i - tStart
            if (tLen > 0) {
                val tokOsa = if (tStart == 0 && tLen == outLen) {
                    null
                } else if (tLen <= 64) {
                    buildOsaPattern(buf, tStart, tLen)
                } else {
                    null
                }
                tokList.add(
                    TokenSpan(
                        off = tStart,
                        len = tLen,
                        mask = computeMask(buf, tStart, tLen),
                        firstChar = buf[tStart],
                        osaPat = tokOsa
                    )
                )
            }
        }

        return PreparedQuery(
            buf = buf,
            len = outLen,
            mask = mask,
            distinctChars = distinct,
            firstChar = buf[0],
            secondChar = if (outLen >= 2) buf[1] else 0,
            tokens = tokList.toTypedArray(),
            fullOsaPat = fullOsa,
            isAsciiAlphaNumOnly = alphaNumOnly,
            numericId = numericId
        )
    }

    fun prefilterPass(pq: PreparedQuery, candMask: Long, candLen: Int, profile: Int): Boolean {
        if (candLen <= 0) return false
        if (profile != PROFILE_LONG_GALLERY && pq.len >= 4 && candLen + 2 < pq.len) return false

        var m = pq.mask and candMask.inv()
        if (pq.len <= 3) {
            return m == 0L
        }
        m = m and (m - 1L)
        if (pq.len <= 5 || pq.distinctChars <= 6) {
            return m == 0L
        }
        return (m and (m - 1L)) == 0L
    }

    fun scoreCandidate(
        pq: PreparedQuery,
        candLower: ByteArray,
        candOff: Int,
        candLen: Int,
        candRaw: ByteArray?,
        rawOff: Int,
        profile: Int,
        minScoreExclusive: Int
    ): Int {
        var bestScore = 0
        val qLen = pq.len
        if (qLen <= 0 || candLen <= 0) return 0

        if (qLen == candLen && bytesEqualSepNorm(pq.buf, 0, candLower, candOff, qLen)) {
            return TIER_EXACT
        }
        if (qLen < candLen && bytesEqualSepNorm(pq.buf, 0, candLower, candOff, qLen)) {
            val prefixRatio = qLen.toDouble() / candLen.toDouble()
            return (860_000 + (60_000.0 * prefixRatio).roundToInt()).coerceAtMost(TIER_PREFIX_MAX)
        }

        if (minScoreExclusive < TIER_WORD_BOUNDARY_MAX) {
            val packedSub = findSubstringPos(pq.buf, 0, qLen, candLower, candOff, candLen)
            if (packedSub >= 0) {
                val atBoundary = (packedSub and 1) != 0
                val pos = packedSub ushr 1
                if (atBoundary) {
                    var scoreVal = 790_000 + (55_000.0 * (qLen.toDouble() / candLen.toDouble())).roundToInt()
                    if (pos < 40) scoreVal += (40 - pos) * 120
                    return scoreVal.coerceAtMost(TIER_WORD_BOUNDARY_MAX)
                } else if (profile == PROFILE_SHORT_TAG || qLen >= 6) {
                    val scoreVal = 490_000 + (50_000.0 * (qLen.toDouble() / candLen.toDouble())).roundToInt()
                    if (scoreVal > bestScore) bestScore = scoreVal
                }
            }
        }

        if (profile != PROFILE_LONG_GALLERY &&
            bestScore < TIER_ACRONYM_MAX && minScoreExclusive < TIER_ACRONYM_MAX &&
            pq.isAsciiAlphaNumOnly && qLen in 2..6
        ) {
            val acro = checkExactAcronym(pq.buf, qLen, candLower, candOff, candLen, profile)
            if (acro > 0) {
                var scoreVal = 735_000 + if (acro == 2) {
                    35_000
                } else {
                    (20_000.0 * (qLen.toDouble() / candLen.toDouble())).roundToInt()
                }
                if (scoreVal > TIER_ACRONYM_MAX) scoreVal = TIER_ACRONYM_MAX
                if (scoreVal > bestScore) bestScore = scoreVal
            }
        }

        if (bestScore < TIER_TOKEN_SET_MAX && minScoreExclusive < TIER_TOKEN_SET_MAX) {
            if (pq.tokens.size >= 2 ||
                (profile == PROFILE_LONG_GALLERY && qLen >= 3) ||
                (profile == PROFILE_GALLERY_ENTITY && qLen >= 4)
            ) {
                val tokScore = scoreMultiTokenSet(pq, candLower, candOff, candLen, profile)
                if (tokScore > bestScore) bestScore = tokScore
            }
        }

        if (bestScore < TIER_OSA_TYPO_MAX && minScoreExclusive < TIER_OSA_TYPO_MAX && qLen >= 4) {
            val maxEdit = if (qLen <= 5) 1 else 2
            val osaLeadOk = profile == PROFILE_SHORT_TAG || qLen > 5 ||
                candLower[candOff] == pq.firstChar ||
                (qLen >= 2 && candLen >= 2 && candLower[candOff] == pq.secondChar && candLower[candOff + 1] == pq.firstChar)
            if (abs(candLen - qLen) <= maxEdit && osaLeadOk) {
                val dist = if (pq.fullOsaPat != null) {
                    osaDistancePrepared(pq.fullOsaPat, candLower, candOff, candLen)
                } else {
                    osaDistance(pq.buf, 0, qLen, candLower, candOff, candLen, maxEdit)
                }
                if (dist in 1..maxEdit) {
                    val maxLen = maxOf(qLen, candLen)
                    val sim = 1.0 - (dist.toDouble() / maxLen.toDouble())
                    if (sim >= 0.62) {
                        var scoreVal = if (profile == PROFILE_SHORT_TAG) {
                            560_000 + (95_000.0 * sim).roundToInt()
                        } else {
                            540_000 + (86_000.0 * sim).roundToInt()
                        }
                        if (candLower[candOff] == pq.firstChar) scoreVal += 4_000
                        val cap = if (profile == PROFILE_SHORT_TAG) TIER_OSA_TYPO_MAX else 630_000
                        if (scoreVal > cap) scoreVal = cap
                        if (scoreVal > bestScore) bestScore = scoreVal
                    }
                }
            } else if (profile == PROFILE_SHORT_TAG && qLen >= 5 && candLen > qLen && candLen <= qLen + 14) {
                val dist = if (pq.fullOsaPat != null) {
                    osaPrefixMinDistancePrepared(pq.fullOsaPat, candLower, candOff, candLen, 2)
                } else {
                    osaDistance(pq.buf, 0, qLen, candLower, candOff, qLen, 2)
                }
                if (dist in 1..2) {
                    val sim = 1.0 - (dist.toDouble() / qLen.toDouble())
                    if (sim >= 0.70) {
                        var scoreVal = 565_000 + (70_000.0 * sim).roundToInt()
                        if (candLower[candOff] == pq.firstChar) scoreVal += 4_000
                        if (scoreVal > TIER_OSA_TYPO_MAX) scoreVal = TIER_OSA_TYPO_MAX
                        if (scoreVal > bestScore) bestScore = scoreVal
                    }
                }
            }
        }

        if (profile == PROFILE_SHORT_TAG &&
            bestScore < TIER_FZY_MAX && minScoreExclusive < TIER_FZY_MAX &&
            candLen >= qLen && candLen <= FZY_MAX_LEN
        ) {
            if (fzyHasMatch(pq.buf, 0, qLen, candLower, candOff, candLen)) {
                val fzyRaw = fzyScore(pq.buf, 0, qLen, candLower, candOff, candLen, candRaw, rawOff)
                if (fzyRaw > FZY_SCORE_MIN * 0.5) {
                    val fzyNorm = ((fzyRaw + qLen * 0.25) / (qLen * 1.25)).coerceIn(0.0, 1.0)
                    val scoreVal = (420_000 + (135_000.0 * fzyNorm).roundToInt()).coerceAtMost(TIER_FZY_MAX)
                    if (scoreVal > bestScore) bestScore = scoreVal
                }
            }
        }

        if (profile == PROFILE_LONG_GALLERY &&
            bestScore < TIER_PARTIAL_MAX &&
            minScoreExclusive < TIER_PARTIAL_MAX &&
            qLen >= 6 &&
            candLen > qLen &&
            candLen <= SEAWEED_MAX_CAND &&
            (pq.tokens.size == 1 || bestScore > 0 ||
                hasPartialRatioAnchorSupport(pq, candLower, candOff, candLen))
        ) {
            var pct = partialRatioPercent(pq.buf, 0, qLen, candLower, candOff, candLen)
            if (pct >= 86.0) {
                if (candLen.toDouble() / qLen.toDouble() > 8.0) {
                    pct *= 0.95
                }
                val scoreVal = (385_000 + (1_600.0 * pct).roundToInt()).coerceAtMost(TIER_PARTIAL_MAX)
                if (scoreVal > bestScore) bestScore = scoreVal
            }
        }

        return bestScore
    }

    private fun hasPartialRatioAnchorSupport(
        pq: PreparedQuery,
        candLower: ByteArray,
        candOff: Int,
        candLen: Int
    ): Boolean {
        if (pq.len < 4 || candLen < 3) return false
        val useTri = pq.len >= 8
        val halfPos = pq.len / 2
        val a0 = ByteArray(4)
        val a1 = ByteArray(4)
        val a2 = ByteArray(4)
        val isRightHalf = BooleanArray(4)
        var sampleCount = 0
        val step = ((pq.len - 2) / 4).coerceAtLeast(2)
        val maxPos = pq.len - if (useTri) 3 else 2
        var pos = 0
        while (pos <= maxPos && sampleCount < 4) {
            val ok = WORD_SEP_LUT[pq.buf[pos].toInt() and 0xFF].toInt() == 0 &&
                WORD_SEP_LUT[pq.buf[pos + 1].toInt() and 0xFF].toInt() == 0 &&
                (!useTri || WORD_SEP_LUT[pq.buf[pos + 2].toInt() and 0xFF].toInt() == 0)
            if (ok) {
                a0[sampleCount] = pq.buf[pos]
                a1[sampleCount] = pq.buf[pos + 1]
                a2[sampleCount] = if (useTri) pq.buf[pos + 2] else 0
                isRightHalf[sampleCount] = pos >= halfPos
                sampleCount++
                pos += step
            } else {
                pos++
            }
        }
        if (sampleCount == 0) return true
        var sawLeft = false
        var sawRight = false
        for (s in 0 until sampleCount) {
            if (isRightHalf[s]) sawRight = true else sawLeft = true
        }
        val needBoth = sawLeft && sawRight
        var hasLeft = false
        var hasRight = false
        if (useTri) {
            val end = candOff + candLen - 2
            for (i in candOff until end) {
                val c0 = candLower[i]
                val c1 = candLower[i + 1]
                val c2 = candLower[i + 2]
                for (s in 0 until sampleCount) {
                    if (c0 == a0[s] && c1 == a1[s] && c2 == a2[s]) {
                        if (isRightHalf[s]) hasRight = true else hasLeft = true
                        if (!needBoth || (hasLeft && hasRight)) return true
                    }
                }
            }
        } else {
            val end = candOff + candLen - 1
            for (i in candOff until end) {
                val c0 = candLower[i]
                val c1 = candLower[i + 1]
                for (s in 0 until sampleCount) {
                    if (c0 == a0[s] && c1 == a1[s]) {
                        if (isRightHalf[s]) hasRight = true else hasLeft = true
                        if (!needBoth || (hasLeft && hasRight)) return true
                    }
                }
            }
        }
        return false
    }

    private fun bytesEqual(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Boolean {
        for (i in 0 until len) {
            if (a[aOff + i] != b[bOff + i]) return false
        }
        return true
    }

    private fun findSubstringPos(
        needle: ByteArray,
        nOff: Int,
        nLen: Int,
        haystack: ByteArray,
        hOff: Int,
        hLen: Int
    ): Int {
        if (nLen <= 0 || nLen > hLen) return -1
        val first = needle[nOff]
        val firstNorm = normalizeSepByte(first)
        val n0 = first.toInt() and 0xFF
        val cjkNeedleBoundary = n0 >= 0xE3 && (nLen >= 6 || n0 >= 0xE4)
        val lastStart = hLen - nLen
        var firstAny = -1
        for (i in 0..lastStart) {
            val hb = haystack[hOff + i]
            if ((hb == first || normalizeSepByte(hb) == firstNorm) &&
                bytesEqualSepNorm(needle, nOff, haystack, hOff + i, nLen)
            ) {
                val boundary = i == 0 ||
                    WORD_SEP_LUT[haystack[hOff + i - 1].toInt() and 0xFF].toInt() != 0 ||
                    cjkNeedleBoundary ||
                    (n0 < 0x80 && i >= 3 && (haystack[hOff + i - 3].toInt() and 0xFF) >= 0xE3)
                if (boundary) {
                    return (i shl 1) or 1
                }
                if (firstAny < 0) firstAny = i
            }
        }
        return if (firstAny >= 0) firstAny shl 1 else -1
    }

    private fun checkExactAcronym(
        queryBuf: ByteArray,
        qLen: Int,
        candLower: ByteArray,
        candOff: Int,
        candLen: Int,
        profile: Int
    ): Int {
        if (profile == PROFILE_LONG_GALLERY) return 0
        if (qLen < 2 || qLen > 6) return 0
        if (profile != PROFILE_SHORT_TAG && qLen != 2) return 0
        val initials = ByteArray(MAX_CAND_TOKENS)
        var initCount = 0
        var inWord = false
        for (i in 0 until candLen) {
            val b = candLower[candOff + i]
            if (WORD_SEP_LUT[b.toInt() and 0xFF].toInt() != 0) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                if (initCount < MAX_CAND_TOKENS) {
                    initials[initCount++] = b
                }
            }
        }
        if (initCount < qLen) return 0
        if (profile == PROFILE_SHORT_TAG) {
            var qi = 0
            for (ci in 0 until initCount) {
                if (initials[ci] == queryBuf[qi]) {
                    qi++
                    if (qi == qLen) {
                        return if (initCount == qLen) 2 else 1
                    }
                }
            }
            return 0
        }
        if (qLen == 2 && initCount == 2 && initials[0] == queryBuf[0] && initials[1] == queryBuf[1]) {
            return 2
        }
        return 0
    }

    private fun scoreMultiTokenSet(
        pq: PreparedQuery,
        candLower: ByteArray,
        candOff: Int,
        candLen: Int,
        profile: Int
    ): Int {
        val qTokens = pq.tokens
        if (qTokens.isEmpty()) return 0

        val cOffs = IntArray(MAX_CAND_TOKENS)
        val cLens = IntArray(MAX_CAND_TOKENS)
        val cMasks = LongArray(MAX_CAND_TOKENS)
        val cMaskReady = BooleanArray(MAX_CAND_TOKENS)
        val cUsed = BooleanArray(MAX_CAND_TOKENS)
        var cCount = 0
        var idx = 0
        while (idx < candLen && cCount < MAX_CAND_TOKENS) {
            while (idx < candLen && WORD_SEP_LUT[candLower[candOff + idx].toInt() and 0xFF].toInt() != 0) idx++
            if (idx >= candLen) break
            val start = idx
            while (idx < candLen && WORD_SEP_LUT[candLower[candOff + idx].toInt() and 0xFF].toInt() == 0) idx++
            val len = idx - start
            if (len > 0) {
                cOffs[cCount] = candOff + start
                cLens[cCount] = len
                cCount++
            }
        }
        if (cCount == 0) return 0

        var sumSim = 0.0
        var prevMatchIdx = -1
        var inOrder = true
        var allExact = true
        var allMatched = true
        var usedFuzzyTypo = false
        var matchedTokens = 0
        var missedTokens = 0
        val totalQTokens = qTokens.size

        for (qi in 0 until totalQTokens) {
            val qt = qTokens[qi]
            val qLen = qt.len
            val maxAllowedDist = when {
                qLen <= 3 -> 0
                qLen <= 5 -> 1
                else -> 2
            }
            var bestSim = 0.0
            var bestIdx = -1
            var bestWasTypo = false

            for (ci in 0 until cCount) {
                if (cUsed[ci]) continue
                val cLen = cLens[ci]
                val cOff = cOffs[ci]
                var curSim = 0.0
                var curWasTypo = false
                if (qLen == cLen && bytesEqual(pq.buf, qt.off, candLower, cOff, qLen)) {
                    curSim = 1.0
                } else if (qLen < cLen && bytesEqual(pq.buf, qt.off, candLower, cOff, qLen)) {
                    curSim = 0.92 + 0.06 * (qLen.toDouble() / cLen.toDouble())
                } else if (maxAllowedDist > 0 &&
                    (profile == PROFILE_SHORT_TAG || qLen > 5 ||
                        candLower[cOff] == qt.firstChar ||
                        (qLen >= 2 && cLen >= 2 && candLower[cOff] == pq.buf[qt.off + 1] && candLower[cOff + 1] == qt.firstChar))
                ) {
                    if (abs(qLen - cLen) <= maxAllowedDist) {
                        if (!cMaskReady[ci]) {
                            cMasks[ci] = computeMask(candLower, cOff, cLen)
                            cMaskReady[ci] = true
                        }
                        val missing = java.lang.Long.bitCount(qt.mask and cMasks[ci].inv())
                        if (missing <= maxAllowedDist) {
                            val tokenOsa = qt.osaPat ?: if (
                                totalQTokens == 1 && pq.fullOsaPat != null &&
                                qTokens[0].off == 0 && qTokens[0].len == pq.len
                            ) {
                                pq.fullOsaPat
                            } else {
                                null
                            }
                            val dist = if (tokenOsa != null) {
                                osaDistancePrepared(tokenOsa, candLower, cOff, cLen)
                            } else {
                                osaDistance(pq.buf, qt.off, qLen, candLower, cOff, cLen, maxAllowedDist)
                            }
                            if (dist <= maxAllowedDist) {
                                val maxLen = maxOf(qLen, cLen)
                                curSim = (1.0 - dist.toDouble() / maxLen.toDouble()).coerceAtMost(0.94)
                                curWasTypo = true
                            }
                        }
                    } else if (qLen >= 4 && cLen > qLen && cLen <= qLen + 8) {
                        if (!cMaskReady[ci]) {
                            cMasks[ci] = computeMask(candLower, cOff, cLen)
                            cMaskReady[ci] = true
                        }
                        val missing = java.lang.Long.bitCount(qt.mask and cMasks[ci].inv())
                        if (missing <= 1) {
                            val tokenOsa = qt.osaPat ?: if (
                                totalQTokens == 1 && pq.fullOsaPat != null &&
                                qTokens[0].off == 0 && qTokens[0].len == pq.len
                            ) {
                                pq.fullOsaPat
                            } else {
                                null
                            }
                            val dist = if (tokenOsa != null) {
                                osaPrefixMinDistancePrepared(tokenOsa, candLower, cOff, cLen, 1)
                            } else {
                                osaDistance(pq.buf, qt.off, qLen, candLower, cOff, qLen, 1)
                            }
                            if (dist in 1..1) {
                                curSim = 0.84 - 0.04 * dist
                                curWasTypo = true
                            }
                        }
                    }
                }
                if (curSim > bestSim) {
                    bestSim = curSim
                    bestIdx = ci
                    bestWasTypo = curWasTypo
                    if (bestSim >= 0.999) break
                }
            }

            if (bestIdx >= 0 && bestSim >= 0.65) {
                cUsed[bestIdx] = true
                matchedTokens++
                if (bestSim < 0.999) allExact = false
                if (bestWasTypo) usedFuzzyTypo = true
                if (bestIdx < prevMatchIdx) inOrder = false
                prevMatchIdx = bestIdx
                sumSim += bestSim
            } else {
                allMatched = false
                allExact = false
                if (profile != PROFILE_LONG_GALLERY || totalQTokens <= 4) return 0
                missedTokens++
                if (missedTokens > 1) return 0
            }
        }

        if (matchedTokens == 0) return 0
        if (!allMatched) {
            if (profile != PROFILE_LONG_GALLERY || totalQTokens < 5 || matchedTokens < totalQTokens - 1) {
                return 0
            }
            if ((sumSim / matchedTokens.toDouble()) < 0.88) return 0
        }

        val avgSim = sumSim / qTokens.size.toDouble()
        val orderScale = if (inOrder) 1.0 else 0.95

        if (allMatched && allExact) {
            return if (cCount == qTokens.size) {
                if (inOrder) 715_000 else 713_500
            } else {
                val base = if (inOrder) 712_000 else 706_000
                base - (cCount - qTokens.size) * 350
            }
        }
        if (allMatched) {
            if (usedFuzzyTypo && profile != PROFILE_SHORT_TAG) {
                var score = 535_000 + (88_000.0 * avgSim * orderScale).roundToInt()
                score += if (cCount == qTokens.size) 2_000 else -(cCount - qTokens.size) * 350
                return score.coerceAtMost(628_000)
            }
            var score = 660_000 + (46_000.0 * avgSim * orderScale).roundToInt()
            score += if (cCount == qTokens.size) 2_500 else -(cCount - qTokens.size) * 350
            return score.coerceAtMost(TIER_TOKEN_SET_MAX - 3_000)
        }
        return (540_000 + (110_000.0 * avgSim * orderScale).roundToInt()).coerceAtMost(635_000)
    }
}
