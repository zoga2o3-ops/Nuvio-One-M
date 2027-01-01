package com.nuvio.app.core.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OrbPlaceTest {
    private val upright = Rect(40f, 100f, 900f, 2100f)
    private val sideways = Rect(40f, 60f, 2100f, 900f)

    @Test
    fun `it stays where it was dropped`() {
        val at = Offset(300f, 700f)
        val back = OrbPlace.of(at, upright).topLeft(upright)
        assertEquals(at.x, back.x, 0.1f)
        assertEquals(at.y, back.y, 0.1f)
    }

    @Test
    fun `it is never off the screen, turned or not`() {
        val place = OrbPlace.of(Offset(-500f, 9000f), upright)
        assertEquals(Offset(40f, 2100f), place.topLeft(upright))
        assertEquals(Offset(40f, 900f), place.topLeft(sideways))
        // no room at all still gives a place
        assertEquals(Offset(10f, 10f), OrbPlace.of(Offset(5f, 5f), Rect(10f, 10f, 0f, 0f)).topLeft(Rect(10f, 10f, 0f, 0f)))
    }

    @Test
    fun `what was saved is read back, and anything odd is the corner`() {
        val place = OrbPlace(0.25f, 0.5f)
        assertEquals(place, OrbPlace.decode(place.encode()))
        listOf(null, "", "0.5", "a,b", "2,0.1", "NaN,0.5", "0.1,0.2,0.3").forEach { assertNull(OrbPlace.decode(it), "$it") }
    }
}
