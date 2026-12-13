package com.kana.meta.data

import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.ZipCompression
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamingZipAndBackupTest {
    @Test
    fun streamingDeflateAndStoreFilesRoundTripAcrossMultiple64KbChunks() {
        val fs = PlatformFs.fileSystem
        val dir = PlatformFs.createTempDir("meta_zip_stream")
        try {
            val largeDeflateSrc = dir / "large_database.json"
            val largeStoreSrc = dir / "page_001.bin"
            val emptySrc = dir / "empty.txt"
            val archivePath = dir / "bundle.zip"

            val jsonPayload = buildString {
                append("{\"Gallery\":[")
                repeat(4500) { idx ->
                    if (idx > 0) append(',')
                    append("{\"idGallery\":$idx,\"title_pretty\":\"Gallery Title #$idx with \\\"quotes\\\" and unicode あいう\"}")
                }
                append("]}")
            }.encodeToByteArray()
            assertTrue(jsonPayload.size > 260_000, "Test payload should exceed multiple 64 KiB streaming chunks")

            val binaryPayload = ByteArray(150_000) { i -> ((i * 73 + 19) and 0xFF).toByte() }
            val smallBytes = "settings-entry-payload".encodeToByteArray()

            fs.write(largeDeflateSrc) { write(jsonPayload) }
            fs.write(largeStoreSrc) { write(binaryPayload) }
            fs.write(emptySrc) { write(ByteArray(0)) }

            PlatformZip.writeZip(archivePath) { writer ->
                writer.writeEntryFile("Database.json", largeDeflateSrc, ZipCompression.DEFLATE)
                writer.writeEntryFile("001.bin", largeStoreSrc, ZipCompression.STORE)
                writer.writeEntryFile("empty.txt", emptySrc, ZipCompression.DEFLATE)
                writer.writeEntryBytes("Settings.json", smallBytes, ZipCompression.DEFLATE)
            }

            val readBack = LinkedHashMap<String, ByteArray>()
            PlatformZip.readZipEntries(archivePath) { name, readBytes ->
                if (name != "001.bin") {
                    readBack[name] = readBytes()
                }
            }
            assertEquals(setOf("Database.json", "empty.txt", "Settings.json"), readBack.keys)
            assertContentEquals(jsonPayload, readBack["Database.json"])
            assertContentEquals(ByteArray(0), readBack["empty.txt"])
            assertContentEquals(smallBytes, readBack["Settings.json"])

            var storeBytes: ByteArray? = null
            PlatformZip.readZipEntries(archivePath) { name, readBytes ->
                if (name == "001.bin") {
                    storeBytes = readBytes()
                }
            }
            assertContentEquals(binaryPayload, storeBytes)
        } finally {
            PlatformFs.deleteRecursively(dir)
        }
    }
}
