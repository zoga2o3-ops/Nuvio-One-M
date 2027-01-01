package com.nuvio.app.livetv.data

import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class GuideStreamingTest {
    private val channel = """<channel id="one"><display-name>Café &amp; 茶</display-name></channel>"""
    private val show = """<programme channel="one" start="20261229000000 +0000" stop="20261229010000 +0000"><title><![CDATA[News <Live>]]></title></programme>"""

    private fun gzip(xml: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(xml.encodeToByteArray()) }
        return out.toByteArray()
    }

    @Test fun plainAndCompressedMatchAcrossBoundaries() {
        val xml = "\uFEFF<?xml version='1.0'?><tv>" + "<!--padding-->\n".repeat(3000) +
            channel + show.repeat(500) + "</tv>"
        val expected = XmltvParser.parse(xml, 0, Long.MAX_VALUE) { null }
        check(expected.channels["one"]?.displayNames == listOf("Café & 茶"))
        check(expected.programs["one"]?.size == 500)
        for (bytes in listOf(xml.encodeToByteArray(), gzip(xml))) {
            check(XmltvParser.parse(bytes.inputStream(), 0, Long.MAX_VALUE) { null } == expected)
        }
        val tiny = object : GuideReader {
            var offset = 0
            override fun read(chars: CharArray, offset: Int, count: Int): Int {
                if (this.offset == xml.length) return -1
                chars[offset] = xml[this.offset++]
                return 1
            }
            override fun close() {}
        }
        check(XmltvParser.parseInput(GuideInput(reader = tiny), 0, Long.MAX_VALUE) { null } == expected)
    }

    @Test fun filtersChannelsAndPreservesPartialResultsAndLineNumbers() {
        val prefix = "<tv>\n" + "<!--padding-->\n".repeat(5000)
        val xml = prefix + channel + show.replace("one", "two") + show + "\n<!--cut"
        val expected = XmltvParser.parse(xml, 0, Long.MAX_VALUE) { setOf("one") }
        check(expected.error?.contains("line 5003:") == true)
        check(expected.programs.keys == setOf("one"))
        check(expected.programChannelIds == setOf("one", "two"))
        check(XmltvParser.parse(gzip(xml).inputStream(), 0, Long.MAX_VALUE) { setOf("one") } == expected)
    }

    @Test fun unlistedChannelsAndTimeWindow() {
        val xml = "<tv>" + show.replace("one", "two") + show + "</tv>"
        val result = XmltvParser.parse(gzip(xml).inputStream(), 0, Long.MAX_VALUE,
            keepUnlisted = { it == "two" }) { null }
        check(result.programs.keys == setOf("two"))
        check(XmltvParser.parse(xml.byteInputStream(), 0, 1) { null }.programs.isEmpty())
    }

    @Test fun corruptGzipFailsInsteadOfKeepingPartialGuide() {
        val bytes = gzip("<tv>$channel$show</tv>")
        bytes[bytes.lastIndex] = (bytes.last() + 1).toByte()
        val error = runCatching { XmltvParser.parse(bytes.inputStream(), 0, Long.MAX_VALUE) { null } }.exceptionOrNull()
        check(error is java.io.IOException)
    }

    @Test fun hugeUnclosedPartKeepsWhatCameBefore() {
        val xml = "<tv>$channel$show<!--" + "x".repeat(3 * 1024 * 1024)
        val result = XmltvParser.parse(gzip(xml).inputStream(), 0, Long.MAX_VALUE) { null }
        check(result.error != null)
        check(result.programs["one"]?.size == 1)
    }

    @Test fun linesAreTheSameAsTheWholeTexts() {
        val long = "x".repeat(70_000)
        listOf("", "one", "one\n", "a\r\nb\rc\n\nd", "y".repeat(32 * 1024 - 1) + "\r\nnext", "$long\r\n$long\n\u00e9\u0627").forEach { text ->
            listOf(text.encodeToByteArray(), gzip(text)).forEach { bytes ->
                check(bytes.inputStream().guideReader().use { it.lines().toList() } == text.lineSequence().toList())
            }
        }
    }

    @Test fun largeGuideUnderSmallHeap() {
        val file = File.createTempFile("guide-test", ".gz")
        try {
            val padding = ("<!--" + "x".repeat(8185) + "-->").encodeToByteArray()
            GZIPOutputStream(file.outputStream()).buffered().use { out ->
                out.write("<tv>$channel".encodeToByteArray())
                repeat(8192) { out.write(padding) }
                out.write("$show</tv>".encodeToByteArray())
            }
            var count = 0
            var progress = 0L
            checkNotNull(openGuideReader(file.path) { progress = it }).use {
                val result = XmltvParser.parseInput(GuideInput(reader = it), 0, Long.MAX_VALUE,
                    onPrograms = { id, programs ->
                        check(id == "one" && programs.single().title == "News <Live>")
                        count += programs.size
                    }) { it.keys }
                check(result.error == null && result.programs.isEmpty())
            }
            check(count == 1 && progress > 0)
        } finally {
            file.delete()
        }
    }
}
