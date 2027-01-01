package com.nuvio.app.core.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.glass.LiquidGlassEffectDefaults
import com.nuvio.app.core.ui.glass.LiquidGlassStyle
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h800dp-port-mdpi")
class OrbMoveTest {
    @get:Rule
    val compose = createComposeRule()

    private var open by mutableStateOf(false)
    private var preview by mutableStateOf(false)
    private val picked = mutableListOf<String>()

    @BeforeTest
    fun start() {
        OrbPlaces.place = null
    }

    @AfterTest
    fun reset() {
        OrbPlaces.place = null
    }

    private fun show() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    NewStyleNavigationBar(
                        orb = true,
                        open = open,
                        onOpenChange = { open = it },
                        items = listOf(
                            FloatingNavigationItem("Home", true, { picked += "Home" }, Icons.Filled.Home),
                            FloatingNavigationItem("Search", false, { picked += "Search" }, Icons.Filled.Search),
                        ),
                        pinned = emptyList(),
                        unpinned = emptyList(),
                        onPinnedChange = {},
                        editRequest = 0,
                        scrollState = NuvioNavBarScrollState(),
                        backdrop = null,
                        glassStyle = LiquidGlassStyle.Default,
                        glowEnabled = false,
                        liquidGlassBarEffects = LiquidGlassEffectDefaults.floatingBar,
                        liquidGlassSelectionEffects = LiquidGlassEffectDefaults.floatingBar,
                        defaultIconColorOverride = null,
                        miniPlayerVisible = false,
                        showHint = false,
                        previewBottomPadding = if (preview) 12.dp else null,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private val orb
        get() = compose.onNode(
            hasContentDescription("Home", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick),
            useUnmergedTree = false,
        )
    private fun place() = orb.getBoundsInRoot()

    /** One finger, moved in steps as a real one is; it goes by the distance on the screen, not on the circle. */
    private fun drag(by: Offset, holdMs: Long = 0) {
        orb.performTouchInput {
            down(center)
            if (holdMs > 0) advanceEventTime(holdMs)
        }
        if (holdMs > 0) compose.mainClock.advanceTimeBy(holdMs)
        repeat(20) {
            touch { moveBy(by / 20f) }
        }
        touch { up() }
        compose.waitForIdle()
        val now = place()
        assertTrue(now.left >= 0.dp && now.right <= 400.dp && now.top >= 0.dp && now.bottom <= 800.dp)
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        compose.onNode(androidx.compose.ui.test.isRoot()).performTouchInput(block)
        compose.waitForIdle()
    }

    @Test
    fun `a tap still opens the bar`() {
        show()
        orb.performTouchInput { down(center); up() }
        compose.waitForIdle()
        assertTrue(open)
        assertNull(OrbPlaces.place)
    }

    @Test
    fun `a drag moves it, it stays there, and near its corner it goes home`() {
        show()
        val start = place()
        drag(Offset(-200f, -400f))
        val moved = place()
        assertFalse(open)
        assertEquals(start.left.value - 200f, moved.left.value, 3f)
        assertEquals(start.top.value - 400f, moved.top.value, 3f)
        assertNotNull(OrbPlaces.place)
        // off the screen it stops at the edge
        drag(Offset(-900f, -900f))
        assertEquals(16f, place().left.value, 1f)
        // and it opens from wherever it is
        orb.performTouchInput { down(center); up() }
        compose.waitForIdle()
        assertTrue(open)
        open = false
        compose.waitForIdle()
        drag(Offset(900f, 900f))
        assertNull(OrbPlaces.place)
        assertEquals(start.left.value, place().left.value, 1f)
        assertEquals(start.top.value, place().top.value, 1f)
    }

    @Test
    fun `held and slid along the bar it picks a section, held and pulled away it moves`() {
        show()
        drag(Offset(-60f, 0f), holdMs = 400)
        assertNull(OrbPlaces.place)
        assertEquals(1, picked.size)
        open = false
        compose.waitForIdle()
        drag(Offset(-100f, -500f), holdMs = 400)
        assertNotNull(OrbPlaces.place)
        assertEquals(1, picked.size)
        assertFalse(open)
    }

    @Test
    fun `in the settings preview it stays put`() {
        preview = true
        show()
        val start = place()
        drag(Offset(-200f, -300f))
        assertEquals(start, place())
        assertNull(OrbPlaces.place)
    }
}
