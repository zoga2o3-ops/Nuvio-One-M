package com.nuvio.app.features.player

import androidx.media3.common.Player
import com.nuvio.app.AppScreenTab
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FloatingVideoTest {
    private class Video(var playing: Boolean = true) : FloatingVideoSource() {
        val told = mutableListOf<String>()
        override val player: Player? = null
        override val title = "Video"
        override val wantsToPlay get() = playing
        override fun toggle() { playing = !playing }
        override fun open(openTab: (AppScreenTab) -> Unit) = Unit
        override fun close() { told += "close"; playing = false; FloatingVideo.drop(this) }
        override fun takenOver() { told += "takenOver"; playing = false; FloatingVideo.drop(this) }
        override fun left() { told += "left" }
        override fun dismissed() = Unit
    }

    private val before = FloatingVideo.allowed
    private var allowed = true

    @BeforeTest fun start() { FloatingVideo.allowed = { allowed } }

    @AfterTest fun end() {
        FloatingVideo.takeOver()
        FloatingVideo.inAndroidWindow = false
        FloatingVideo.allowed = before
    }

    @Test fun `a playing video goes on in the window when its page is left and back into the page`() {
        val v = Video()
        FloatingVideo.enter(v)
        FloatingVideo.claim(v)
        assertFalse(FloatingVideo.visible)
        FloatingVideo.leave(v)
        assertTrue(FloatingVideo.visible)
        assertTrue(FloatingVideo.elsewhere(v))
        FloatingVideo.enter(v)
        assertFalse(FloatingVideo.visible)
        assertTrue(v.told.isEmpty())
    }

    @Test fun `a paused video stays with its page`() {
        val v = Video(playing = false)
        FloatingVideo.enter(v)
        FloatingVideo.leave(v)
        assertFalse(FloatingVideo.visible)
        assertEquals(listOf("left"), v.told)
    }

    @Test fun `with the small window turned off the video stops with its page`() {
        allowed = false
        val v = Video()
        FloatingVideo.enter(v)
        FloatingVideo.claim(v)
        FloatingVideo.leave(v)
        assertFalse(FloatingVideo.visible)
        assertEquals(listOf("left"), v.told)
    }

    @Test fun `pausing it in the window does not make the window go away`() {
        val v = Video()
        FloatingVideo.enter(v)
        FloatingVideo.leave(v)
        v.toggle()
        assertTrue(FloatingVideo.visible)
    }

    @Test fun `one video at a time`() {
        val channel = Video()
        val clip = Video()
        FloatingVideo.enter(channel)
        FloatingVideo.leave(channel)
        FloatingVideo.enter(clip)
        FloatingVideo.claim(clip)
        assertEquals(listOf("takenOver"), channel.told)
        assertSame(clip, FloatingVideo.source)
        assertFalse(FloatingVideo.visible)
    }

    @Test fun `the full player takes over`() {
        val v = Video()
        FloatingVideo.enter(v)
        FloatingVideo.leave(v)
        FloatingVideo.takeOver()
        assertNull(FloatingVideo.source)
        assertEquals(listOf("takenOver"), v.told)
    }

    @Test fun `made small by hand it stays small when the page closes behind it`() {
        val v = Video()
        FloatingVideo.enter(v)
        FloatingVideo.minimize(v)
        FloatingVideo.leave(v)
        assertTrue(FloatingVideo.visible)
        assertTrue(v.told.isEmpty())
    }

    @Test fun `started after its page was left it shows in the window`() {
        val v = Video()
        FloatingVideo.claim(v)
        assertFalse(FloatingVideo.visible)
        FloatingVideo.settle()
        assertTrue(FloatingVideo.visible)
    }

    @Test fun `the page lets go of the picture while Android's window shows it`() {
        val v = Video()
        FloatingVideo.enter(v)
        FloatingVideo.claim(v)
        assertFalse(FloatingVideo.elsewhere(v))
        FloatingVideo.inAndroidWindow = true
        assertTrue(FloatingVideo.elsewhere(v))
        assertFalse(FloatingVideo.elsewhere(Video()))
    }

    @Test fun `closing it ends it`() {
        val v = Video()
        FloatingVideo.enter(v)
        FloatingVideo.leave(v)
        v.close()
        assertNull(FloatingVideo.source)
        assertFalse(FloatingVideo.visible)
    }
}
