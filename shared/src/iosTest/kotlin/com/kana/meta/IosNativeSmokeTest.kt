package com.kana.meta

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSProcessInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IosNativeSmokeTest {
    @OptIn(ExperimentalForeignApi::class)
    @Test
    fun appleCommonCryptoSha256MatchesNistEmptyVector() {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        val input = ByteArray(0)
        digest.usePinned { outPin ->
            input.usePinned { inPin ->
                CC_SHA256(null, 0u, outPin.addressOf(0))
            }
        }
        val hex = digest.joinToString("") { byte ->
            byte.toInt().toString(16).padStart(2, '0')
        }
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            hex
        )
        assertTrue(NSProcessInfo.processInfo.physicalMemory > 0uL)
    }
}
