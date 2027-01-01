package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.platform.LiveTvPlatform
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvPlatformStreamTest {
    @Test
    fun `append and replace file helpers keep streamed downloads intact`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "nuvio-livetv-stream-" + System.nanoTime())
        dir.mkdirs()
        try {
            val path = File(dir, "list.m3u").absolutePath
            val first = "#EXTM3U\n#EXTINF:-1,A\nhttp://a/1.ts\n".encodeToByteArray()
            val second = "#EXTINF:-1,B\nhttp://a/2.ts\n".encodeToByteArray()
            assertTrue(LiveTvPlatform.appendBytesFile(path, first, 0, first.size))
            assertTrue(LiveTvPlatform.appendBytesFile(path, second, 0, second.size))
            val out = File(dir, "out.m3u").absolutePath
            assertTrue(LiveTvPlatform.replaceFile(path, out))
            assertFalse(File(path).exists())
            assertEquals((first + second).decodeToString(), File(out).readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a download is zipped as it comes in and compared without holding it`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "nuvio-livetv-download-" + System.nanoTime())
        try {
            fun save(name: String, bytes: ByteArray, step: Int): String {
                val path = File(dir, name).absolutePath
                openDownloadFile(path).use { to ->
                    for (i in bytes.indices step step) bytes.copyOfRange(i, minOf(i + step, bytes.size)).let { to.write(it, it.size) }
                }
                return path
            }
            val guide = "<programme channel=\"one\"/>\n".repeat(20_000).encodeToByteArray()
            val zipped = checkNotNull(LiveTvPlatform.gzipBytes(guide, bestSpeed = false))
            val plain = save("a", guide, 1_000)
            assertTrue(File(plain).length() < guide.size / 4)
            assertTrue(guide.contentEquals(LiveTvPlatform.gunzipBytes(File(plain).readBytes())))
            // One that arrives zipped stays as it is, also when its first bytes come one by one.
            val arrived = save("b", zipped, 1)
            assertTrue(zipped.contentEquals(File(arrived).readBytes()))
            assertTrue(sameUnzipped(plain, arrived))
            assertFalse(sameUnzipped(plain, save("c", guide + 1, 70_000)))
            assertFalse(sameUnzipped(plain, save("d", guide.copyOf().also { it[it.size - 1] = 1 }, 70_000)))
            assertFalse(sameUnzipped(plain, File(dir, "none").absolutePath))
            assertEquals("<programme", unzippedPrefix(arrived, 10)?.decodeToString())
            assertEquals("x", unzippedPrefix(save("e", "x".encodeToByteArray(), 1), 10)?.decodeToString())
            assertEquals(0, unzippedPrefix(save("f", ByteArray(0), 1), 10)?.size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
