package com.nuvio.app.livetv.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `plus signs and percent signs survive the round trip`() {
        val name = "a+b 100%.ts"
        assertEquals(name, URLDecoder.decode(LiveTvRecordingServer.encodePath(name), "UTF-8"))
    }
}
