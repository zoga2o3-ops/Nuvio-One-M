package com.nuvio.app.livetv.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * When a stored recording that still says RECORDING may be settled, and when it earns the
 * app-closed note.
 *
 * The share copy says RECORDING for the whole time a recording is being made on another
 * device, so settling it at once would stamp a healthy recording as stopped early — on
 * every device that reads the share.
 */
class RecordingMediaTest {

    private fun liveRec(startedAtMs: Long, stopAtMs: Long, durationSec: Double) = LiveTvRecording(
        id = "r1",
        channelKey = "ch",
        channelName = "Channel",
        channelLogo = null,
        title = "Death in Paradise",
        startedAtMs = startedAtMs,
        stopAtMs = stopAtMs,
        status = RecordingStatus.RECORDING,
        durationSec = durationSec,
        dir = "/rec"
    )

    @Test
    fun `a share recording still within its scheduled time is not settled`() {
        val rec = liveRec(startedAtMs = 1_000_000L, stopAtMs = 4_600_000L, durationSec = 600.0)

        assertNull(RecordingMedia.settledAfterReRead(rec, isRecordingHere = false, now = 4_500_000L))
    }

    @Test
    fun `a share recording just past its stop is left for the final upload`() {
        val rec = liveRec(startedAtMs = 1_000_000L, stopAtMs = 4_600_000L, durationSec = 3_300.0)

        assertNull(RecordingMedia.settledAfterReRead(rec, isRecordingHere = false, now = 4_900_000L))
    }

    @Test
    fun `a share recording past its stop grace settles clean when most of it is there`() {
        val rec = liveRec(startedAtMs = 1_000_000L, stopAtMs = 4_600_000L, durationSec = 3_300.0)

        val settled = RecordingMedia.settledAfterReRead(rec, isRecordingHere = false, now = 5_260_000L)

        // Only the final metadata upload was missed, so no app-closed note.
        assertEquals(RecordingStatus.DONE, settled?.status)
        assertEquals(4_600_000L, settled?.endedAtMs)
        assertNull(settled?.problem)
    }

    @Test
    fun `a share recording past its stop grace settles with the app-closed note when short`() {
        val rec = liveRec(startedAtMs = 1_000_000L, stopAtMs = 4_600_000L, durationSec = 600.0)

        val settled = RecordingMedia.settledAfterReRead(rec, isRecordingHere = false, now = 5_260_000L)

        assertEquals(RecordingStatus.DONE, settled?.status)
        assertEquals("The app closed before it finished, so it stops early", settled?.problem)
    }

    @Test
    fun `a recording made here is never settled from a re-read`() {
        val rec = liveRec(startedAtMs = 1_000_000L, stopAtMs = 4_600_000L, durationSec = 600.0)

        assertNull(RecordingMedia.settledAfterReRead(rec, isRecordingHere = true, now = 9_999_999L))
    }

    @Test
    fun `an interrupted recording settles now, with the note only when short`() {
        val short = liveRec(startedAtMs = 1_000_000L, stopAtMs = 4_600_000L, durationSec = 600.0)
        val nearlyDone = liveRec(startedAtMs = 1_000_000L, stopAtMs = 4_600_000L, durationSec = 3_420.0)

        val settledShort = RecordingMedia.afterInterruption(short, now = 1_600_000L)
        val settledDone = RecordingMedia.afterInterruption(nearlyDone, now = 4_420_000L)

        assertEquals(RecordingStatus.DONE, settledShort.status)
        assertEquals("The app closed before it finished, so it stops early", settledShort.problem)
        assertEquals(1_600_000L, settledShort.endedAtMs)
        assertEquals(RecordingStatus.DONE, settledDone.status)
        assertNull(settledDone.problem)
    }
}
