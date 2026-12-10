package com.nuvio.app.livetv.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Merging here-and-share recording lists ([RecordingCatalog.merge]).
 *
 * Regression: the mirror uploads a folder while it is still recording, and the share scan used
 * to match that folder and swap the live local entry for the share's placeholder one
 * (nonexistent local dir, stale state) — and a scan that found nothing dropped the entry
 * altogether, which the recorder reads as "stop now". Recordings must be owned by the job
 * making them, not by whichever scan ran last.
 */
class RecordingCatalogTest {

    private val remoteRoot = "/files/recordings_remote/"

    private fun rec(
        id: String,
        dir: String,
        smbDir: String? = null,
        smb: Boolean = false,
        status: RecordingStatus = RecordingStatus.RECORDING,
        title: String = "Show A",
    ) = LiveTvRecording(
        id = id, channelKey = "ch", channelName = "Channel", channelLogo = null,
        title = title, startedAtMs = 1_000_000L, stopAtMs = 4_600_000L,
        status = status, dir = dir, smb = smb, smbDir = smbDir,
    )

    @Test
    fun `a recording being made here is never replaced by its share copy`() {
        val active = rec("rec1", "/recordings/rec1", smbDir = "Show A")
        val fromShare = rec("rec1", "/files/recordings_remote/Show A", smbDir = "Show A", smb = true)

        val out = RecordingCatalog.merge(listOf(active), listOf(fromShare), remoteRoot, listOf(active))

        assertEquals(1, out.size)
        assertEquals("/recordings/rec1", out[0].dir)
        assertTrue(out[0].isRecording)
    }

    @Test
    fun `an active recording survives a scan that finds nothing on the share`() {
        val active = rec("rec1", "/recordings/rec1", smbDir = "Show A")

        val out = RecordingCatalog.merge(listOf(active), emptyList(), remoteRoot, listOf(active))

        assertEquals(listOf(active), out)
    }

    @Test
    fun `a share entry from an earlier scan is replaced by the fresh scan`() {
        val stale = rec("rec9", "/files/recordings_remote/Show B", smbDir = "Show B", smb = true,
            status = RecordingStatus.DONE, title = "stale copy")
        val fresh = rec("rec9", "/files/recordings_remote/Show B", smbDir = "Show B", smb = true,
            status = RecordingStatus.DONE, title = "fresh copy")

        val out = RecordingCatalog.merge(listOf(stale), listOf(fresh), remoteRoot, emptyList())

        assertEquals(1, out.size)
        assertEquals("fresh copy", out[0].title)
    }

    @Test
    fun `a recording only on the share is listed once`() {
        val other = rec("rec2", "/files/recordings_remote/Show C", smbDir = "Show C", smb = true,
            status = RecordingStatus.DONE)

        val out = RecordingCatalog.merge(emptyList(), listOf(other), remoteRoot, emptyList())

        assertEquals(listOf(other), out)
    }
}
