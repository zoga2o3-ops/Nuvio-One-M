package com.nuvio.app.core.ui.jelly

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JellyGlowPositionTest {
    private fun bar() = JellyMotion(0, 5).apply { resize(400f, 64f, 5) }

    @Test
    fun aTouchWithoutAPositionIsIgnored() {
        val motion = bar()
        motion.begin(Float.NaN, Float.NaN)
        assertFalse(motion.dragging)
        motion.advance(0.016)
        assertTrue(motion.frame.originX.isFinite() && motion.frame.glowY.isFinite())
    }

    @Test
    fun aMoveWithoutAPositionKeepsTheLastOne() {
        val motion = bar()
        motion.begin(100f, 20f)
        motion.drag(10f, 0f)
        val at = motion.frame.originX
        motion.drag(Float.NaN, Float.POSITIVE_INFINITY)
        motion.advance(0.016)
        assertEquals(at, motion.frame.originX)
        assertTrue(motion.frame.position.isFinite() && motion.frame.trackOffsetY.isFinite())
    }
}
