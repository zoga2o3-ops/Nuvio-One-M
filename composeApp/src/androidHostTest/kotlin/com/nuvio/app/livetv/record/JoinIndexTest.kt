package com.nuvio.app.livetv.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The join has to work identically for every kind of recording, and every outcome has to be
 * recorded rather than silently doing nothing.
 */
class JoinIndexTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun recording(title: String = "News at Six") = LiveTvRecording(
        id = "rec1",
        channelKey = "ch1",
        channelName = "Channel 1",
        channelLogo = null,
        title = title,
        startedAtMs = 1_700_000_000_000L,
        stopAtMs = 1_700_003_600_000L,
        dir = temp.root.absolutePath,
    )

    private fun playlist(pieces: List<String>) {
        val text = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")
            pieces.forEach { append("#EXTINF:6.000,\n").append(it).append('\n') }
        }
        File(temp.root, "index.m3u8").writeText(text)
    }

    private fun ts(name: String, size: Int = 188 * 4) {
        // A TS piece starts with 0x47, which is what the join checks before joining.
        File(temp.root, name).writeBytes(ByteArray(size) { 0x47 })
    }

    @Test
    fun `plain ts pieces are joined into one file`() {
        playlist(listOf("seg0.ts", "seg1.ts", "seg2.ts"))
        ts("seg0.ts"); ts("seg1.ts"); ts("seg2.ts")

        JoinIndex.start(temp.root) // the recorder does this when a recording begins
        val decided = JoinIndex.decide(temp.root, recording())!!
        assertEquals(JoinIndex.Mode.JOIN, decided.mode)

        val after = JoinIndex.join(temp.root, decided)
        assertEquals(3, after.pieces.size)
        assertEquals(188L * 4 * 3, after.lengthOf(1))

        // The pieces are gone and one growing file holds them.
        assertFalse(File(temp.root, "seg0.ts").exists())
        assertFalse(File(temp.root, "seg1.ts").exists())
        assertEquals(188L * 4 * 3, File(temp.root, after.current!!.path).length())
    }

    @Test
    fun `separate picture and sound is kept as pieces`() {
        File(temp.root, "index.m3u8").writeText(
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nvideo.m3u8\n",
        )
        ts("seg0.ts")

        JoinIndex.start(temp.root)
        val decided = JoinIndex.decide(temp.root, recording())!!
        // A master names variant playlists, not pieces, so nothing is joined: the guarantee is
        // that the recording is left as pieces, not which decision was written.
        assertNotEquals(JoinIndex.Mode.JOIN, decided.mode)

        // Nothing is moved, and the piece survives.
        val after = JoinIndex.join(temp.root, decided)
        assertNotEquals(JoinIndex.Mode.JOIN, after.mode)
        assertTrue(File(temp.root, "seg0.ts").exists())
    }

    @Test
    fun `fmp4 pieces are kept as pieces`() {
        File(temp.root, "index.m3u8").writeText(
            "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:6.0,\nseg0.m4s\n",
        )
        JoinIndex.start(temp.root)
        val decided = JoinIndex.decide(temp.root, recording())!!
        assertEquals(JoinIndex.Mode.PIECES, decided.mode)
    }

    @Test
    fun `finishing names the joined file and writes a seekable vod playlist`() {
        playlist(listOf("seg0.ts", "seg1.ts"))
        ts("seg0.ts"); ts("seg1.ts")

        var rec = recording()
        JoinIndex.start(temp.root)
        rec = rec.copy(joinedFile = null)
        JoinIndex.join(temp.root, JoinIndex.decide(temp.root, rec)!!)
        val finished = JoinIndex.finish(temp.root, rec.copy(status = RecordingStatus.DONE))

        val name = finished!!.files.first().path
        assertTrue("the joined file takes its final name", File(temp.root, name).isFile)
        assertFalse("no in-progress suffix left", name.endsWith(RecordingNames.IN_PROGRESS))

        val index = File(temp.root, "index.m3u8").readText()
        assertTrue(index.contains("#EXT-X-PLAYLIST-TYPE:VOD"))
        assertTrue(index.contains("#EXT-X-ENDLIST"))
        assertTrue(
            "the playlist names the joined file",
            index.lines().any {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) == name
            }
        )
        assertFalse("the pieces are no longer named", index.contains("seg0.ts"))
    }

    @Test
    fun `a piece still on disk keeps the folder from being finished off`() {
        playlist(listOf("seg0.ts", "seg1.ts"))
        ts("seg0.ts", 752)
        JoinIndex.start(temp.root)
        val rec = recording()
        val decided = JoinIndex.decide(temp.root, rec)!!
        JoinIndex.join(temp.root, decided)

        // seg1 is named by the playlist and still on disk, so it never went into the join.
        ts("seg1.ts", 752)
        val idx = JoinIndex.finish(temp.root, rec.copy(status = RecordingStatus.DONE))

        assertFalse("the join is not sealed while a piece is unaccounted for", JoinIndex.finished(temp.root))
        assertTrue("the unnamed piece is kept, not deleted", File(temp.root, "seg1.ts").isFile)
        assertEquals(1, idx!!.pieces.size)
    }

    @Test
    fun `a finished join removes the pieces but keeps metadata`() {
        playlist(listOf("seg0.ts", "seg1.ts"))
        ts("seg0.ts"); ts("seg1.ts")
        File(temp.root, "info.json").writeText("{}")

        val rec = recording()
        JoinIndex.start(temp.root)
        JoinIndex.join(temp.root, JoinIndex.decide(temp.root, rec)!!)
        JoinIndex.finish(temp.root, rec.copy(status = RecordingStatus.DONE))

        assertFalse(File(temp.root, "seg0.ts").exists())
        assertFalse(File(temp.root, "seg1.ts").exists())
        assertTrue("metadata stays so the folder still reads as a recording", File(temp.root, "info.json").isFile)
        assertTrue(JoinIndex.finished(temp.root))
    }

    @Test
    fun `a recording still being made is not finished off`() {
        playlist(listOf("seg0.ts"))
        ts("seg0.ts")
        val rec = recording()
        JoinIndex.start(temp.root)
        JoinIndex.join(temp.root, JoinIndex.decide(temp.root, rec)!!)

        val idx = JoinIndex.finish(temp.root, rec) // still RECORDING
        assertEquals(1, idx!!.pieces.size)
        assertFalse(JoinIndex.finished(temp.root))
    }

    @Test
    fun `a piece missing from disk stops the join instead of skipping it`() {
        playlist(listOf("seg0.ts", "seg1.ts", "seg2.ts"))
        ts("seg0.ts"); ts("seg2.ts") // seg1 not written yet

        JoinIndex.start(temp.root)
        val after = JoinIndex.join(temp.root, JoinIndex.decide(temp.root, recording())!!)
        assertEquals("only the piece that exists goes in", 1, after.pieces.size)
        assertTrue("later pieces are untouched", File(temp.root, "seg2.ts").exists())
    }

    @Test
    fun `a piece can be found inside the joined file`() {
        playlist(listOf("seg0.ts", "seg1.ts"))
        ts("seg0.ts", 752); ts("seg1.ts", 752)
        val rec = recording()
        JoinIndex.start(temp.root)
        JoinIndex.join(temp.root, JoinIndex.decide(temp.root, rec)!!)

        val first = RecordingPieces.find(temp.root, "seg0.ts")
        val second = RecordingPieces.find(temp.root, "seg1.ts")
        assertNotNull(first); assertNotNull(second)
        assertEquals(0L, first!!.offset)
        assertEquals(752L, second!!.offset)
        assertEquals(752L, first.length)
    }

    @Test
    fun `a piece of a recording kept as pieces is not looked up in a joined file`() {
        File(temp.root, "index.m3u8").writeText(
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nvideo.m3u8\n",
        )
        ts("seg0.ts")
        JoinIndex.start(temp.root)
        JoinIndex.decide(temp.root, recording())

        assertNull("pieces stay pieces", RecordingPieces.find(temp.root, "seg0.ts"))
    }

    @Test
    fun `the vod playlist rounds the target duration up`() {
        val text = JoinIndex.vodPlaylistText("Show.ts", 61.4)
        assertTrue(text.contains("#EXT-X-TARGETDURATION:62"))
        assertTrue(text.contains("#EXTINF:61.400,"))
    }

    @Test
    fun `a recording named after its episode keeps the guide number`() {
        val rec = recording("The Show").copy(episode = "S02 E07")
        assertEquals("The Show - S02E07.ts", RecordingNames.fileName(RecordingNames.baseName(rec), 1))
    }

    @Test
    fun `a recording with no episode number is named after when it aired`() {
        val rec = recording("The Show").copy(programStartMs = 1_700_000_000_000L)
        val name = RecordingNames.baseName(rec)
        assertTrue(name.startsWith("The Show - "))
        assertTrue(name.endsWith(".ts").not())
    }

    @Test
    fun `characters a share will not take are removed from the name`() {
        val rec = recording("""News: 6 o'clock / "live"""")
        val name = RecordingNames.baseName(rec)
        assertFalse(name.contains(':'))
        assertFalse(name.contains('/'))
        assertFalse(name.contains('"'))
    }

    @Test
    fun `the finished playlist encodes spaced media names`() {
        playlist(listOf("seg0.ts", "seg1.ts"))
        ts("seg0.ts"); ts("seg1.ts")
        val rec = recording("24/7: 101 Dalmatians — pilot")
        JoinIndex.start(temp.root)
        JoinIndex.join(temp.root, JoinIndex.decide(temp.root, rec)!!)
        val finished = JoinIndex.finish(temp.root, rec.copy(status = RecordingStatus.DONE))
        val name = finished!!.files.first().path

        val index = File(temp.root, "index.m3u8").readText()
        val segmentLines = index.lines().filter { it.endsWith(".ts") }
        assertTrue(segmentLines.isNotEmpty())
        assertTrue(
            "no raw spaces or non-ASCII in segment lines",
            segmentLines.none { line -> line.contains(' ') || line.any { it.code > 127 } }
        )
        assertEquals(name, java.net.URLDecoder.decode(segmentLines.first(), "UTF-8"))
    }

    @Test
    fun `the finished playlist has one byte-range entry per piece`() {
        playlist(listOf("seg0.ts", "seg1.ts"))
        ts("seg0.ts"); ts("seg1.ts")
        val rec = recording()
        JoinIndex.start(temp.root)
        JoinIndex.join(temp.root, JoinIndex.decide(temp.root, rec)!!)
        val finished = JoinIndex.finish(temp.root, rec.copy(status = RecordingStatus.DONE))
        val name = finished!!.files.first().path

        val index = File(temp.root, "index.m3u8").readText()
        assertTrue(index.contains("#EXT-X-BYTERANGE:752@0"))
        assertTrue(index.contains("#EXT-X-BYTERANGE:752@752"))
        assertEquals(
            "one entry per piece",
            2,
            index.lines().count {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) == name
            }
        )
    }

    @Test
    fun `a missing middle piece finalizes what joined and clears staging leftovers`() {
        playlist(listOf("seg0.ts", "seg1.ts", "seg2.ts"))
        ts("seg0.ts"); ts("seg2.ts") // seg1 never landed (interrupted recording)
        File(temp.root, "seg2.ts.part").writeBytes(ByteArray(128) { 0x47 })
        val rec = recording()
        JoinIndex.start(temp.root)
        JoinIndex.join(temp.root, JoinIndex.decide(temp.root, rec)!!)

        val finished = JoinIndex.finish(temp.root, rec.copy(status = RecordingStatus.DONE))

        assertTrue("sealed at the gap instead of never finishing", JoinIndex.finished(temp.root))
        assertEquals(1, finished!!.pieces.size)
        assertFalse("unjoined tail piece removed", File(temp.root, "seg2.ts").exists())
        assertFalse("stale staging twin removed", File(temp.root, "seg2.ts.part").exists())
        val index = File(temp.root, "index.m3u8").readText()
        assertTrue(index.contains("#EXT-X-BYTERANGE:752@0"))
        assertFalse("nothing past the gap is offered", index.contains("@752"))
    }
}
