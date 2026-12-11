package com.nuvio.app.livetv.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class LiveTvRecordingServerTest {

    @Test
    fun `recording file names are encoded for the request line`() {
        val name = "24 7 101 Dalmatians — Thu 10 35 AM - 2026-12-10 10.35.ts"
        val encoded = LiveTvRecordingServer.encodePath(name)
        assertFalse("encoded name must not contain raw spaces", encoded.contains(' '))
        assertFalse("encoded name must be plain ASCII", encoded.any { it.code > 127 })
        // The server URL-decodes the request path before resolving the file.
        assertEquals(name, URLDecoder.decode(encoded, "UTF-8"))
    }

    @Test
    fun `served playlists encode segment names`() {
        val playlist = "#EXTM3U\n#EXTINF:8.000,\n24 7 Show — today.ts\n#EXT-X-ENDLIST\n"
        val served = LiveTvRecordingServer.encodePlaylistSegments(playlist)
        assertTrue(served.contains("#EXT-X-ENDLIST"))
        val segment = served.lines().first { it.endsWith(".ts") }
        assertFalse(segment.contains(' '))
        assertEquals("24 7 Show — today.ts", URLDecoder.decode(segment, "UTF-8"))
    }

    @Test
    fun `served playlists leave already encoded segment names alone`() {
        val playlist = "#EXTM3U\n#EXTINF:8.000,\n24%207%20Show%20%E2%80%94%20today.ts\n#EXT-X-ENDLIST\n"
        val served = LiveTvRecordingServer.encodePlaylistSegments(playlist)
        assertTrue(served.contains("24%207%20Show%20%E2%80%94%20today.ts"))
        assertFalse(served.contains("%2520"))
    }

    @Test
    fun `plus signs and percent signs survive the round trip`() {
        val name = "a+b 100%.ts"
        assertEquals(name, URLDecoder.decode(LiveTvRecordingServer.encodePath(name), "UTF-8"))
    }
}
