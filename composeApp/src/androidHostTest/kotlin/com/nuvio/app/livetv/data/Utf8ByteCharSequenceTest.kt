package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.EpgProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Utf8ByteCharSequenceTest {
    private fun assertSameAsString(text: String) {
        val expected = text
        val actual = text.encodeToByteArray().asUtf8CharSequence()
        assertEquals(expected.length, actual.length)
        for (i in expected.indices) {
            assertEquals("char at $i", expected[i], actual[i])
        }
        // Random access and substrings (tags, attributes and text are read this way).
        for (start in expected.indices) {
            for (end in start..minOf(expected.length, start + 12)) {
                assertEquals(expected.substring(start, end), actual.subSequence(start, end).toString())
            }
        }
        assertEquals(expected, actual.toString())
    }

    @Test
    fun `ascii bytes behave exactly like a string`() {
        assertSameAsString("<tv><channel id=\"c1\"><display-name>News 24</display-name></channel></tv>")
        assertSameAsString("")
    }

    @Test
    fun `utf8 text with accents cjk and emoji matches decoded string`() {
        assertSameAsString("Canál 1 — Notícias · 日本語 · Café 😀🎬 end")
        assertSameAsString("\uFEFF<tv><display-name>Événement</display-name></tv>")
    }

    @Test
    fun `invalid utf8 uses the same replacement fallback`() {
        val bytes = byteArrayOf(0x41, 0xFF.toByte(), 0x42, 0xC3.toByte())
        val expected = bytes.decodeToString()
        val actual = bytes.asUtf8CharSequence()
        assertEquals(expected, actual.toString())
        for (i in expected.indices) assertEquals(expected[i], actual[i])
    }

    @Test
    fun `xmltv parser gives the same result from bytes and string`() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="c1"><display-name>Canál 1</display-name><icon src="http://x/1.png"/></channel>
              <channel id="c2"><display-name>News &amp; More</display-name></channel>
              <programme start="20261230120000 +0000" stop="20261230130000 +0000" channel="c1">
                <title>Notícias — Café 😀</title>
                <desc>A &amp; B</desc>
                <category>News</category>
                <episode-num system="onscreen">S2 E5</episode-num>
              </programme>
              <programme start="20261230130000 +0000" stop="20261230140000 +0000" channel="c2">
                <title>Midday</title>
              </programme>
            </tv>""".trimIndent()
        val wanted = setOf("c1")
        val fromString = XmltvParser.parse(xml, 0L, Long.MAX_VALUE) { wanted }
        val fromBytes = XmltvParser.parse(xml.encodeToByteArray().asUtf8CharSequence(), 0L, Long.MAX_VALUE) { wanted }
        assertEquals(fromString.channels, fromBytes.channels)
        assertEquals(fromString.programs, fromBytes.programs)
        assertEquals(fromString.error, fromBytes.error)
        assertEquals(fromString.programChannelIds, fromBytes.programChannelIds)
        assertTrue(fromBytes.programs["c1"]?.single()?.title?.contains("Café") == true)

        val streamed = HashMap<String, List<EpgProgram>>()
        XmltvParser.parse(xml.encodeToByteArray().asUtf8CharSequence(), 0L, Long.MAX_VALUE) {
            wanted
        }.programs.keys.forEach { id ->
            val list = ArrayList<EpgProgram>()
            XmltvParser.parse(xml.encodeToByteArray().asUtf8CharSequence(), 0L, Long.MAX_VALUE, onPrograms = { channel, programs ->
                if (channel == id) list += programs
            }) { wanted }
            streamed[id] = list
        }
        assertEquals(fromBytes.programs, streamed)
    }
}
