package com.nuvio.app.livetv.ui

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class ComeBackTest {
    @Test
    fun aChannelStartsAtWhatIsOnNow() {
        assertEquals(ComeBack.Live, comeBack(live = true, opened = true, positionMs = 600_000, durationMs = 900_000, awayMs = 60_000))
        assertEquals(ComeBack.Live, comeBack(live = false, opened = true, positionMs = 600_000, durationMs = C.TIME_UNSET, awayMs = 60_000))
        assertEquals(ComeBack.Live, comeBack(live = false, opened = false, positionMs = 0, durationMs = C.TIME_UNSET, awayMs = 60_000))
    }

    @Test
    fun aChannelOfYourOwnKeepsItsClock() {
        assertEquals(ComeBack.At(660_000), comeBack(live = false, opened = true, positionMs = 600_000, durationMs = 900_000, awayMs = 60_000))
        assertEquals(ComeBack.At(660_000), comeBack(live = false, opened = false, positionMs = 600_000, durationMs = C.TIME_UNSET, awayMs = 60_000))
        assertEquals(ComeBack.Ended, comeBack(live = false, opened = true, positionMs = 600_000, durationMs = 900_000, awayMs = 300_000))
    }
}
