package com.nuvio.app.features.season

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class NewYearTest {
    @Test fun `they show for a few days, and only when the service says so`() {
        assertEquals(listOf(false, true, true, false), listOf("2026-12-30", "2026-12-31", "2027-01-04", "2027-01-05").map(NewYear::inSeason))
        assertTrue(NewYear.wanted("""{"fireworks":true}"""))
        listOf("", "{}", """{"fireworks":false}""", "<html>true</html>").forEach { assertFalse(NewYear.wanted(it)) }
    }

    @Test fun `every language is written inside the picture`() {
        val measurer = TextMeasurer(createFontFamilyResolver(RuntimeEnvironment.getApplication()), Density(1f), LayoutDirection.Ltr)
        listOf("Happy\nNew Year", "Frohes\nneues Jahr", "Szczęśliwego\nNowego Roku", "كل عام\nوأنتم بخير").forEachIndexed { n, words ->
            val letters = newYearLetters(words, measurer)
            assertTrue("$words: ${letters.size}", letters.size in 90..700)
            assertTrue(letters.all { it.x in -.5f..(.5f) && it.y in -.4f..(.4f) })
            for ((name, place, w, h) in listOf(Shot("side", NewYearPlace.Side, 820, 420), Shot("wide", NewYearPlace.Wide, 1280, 420), Shot("up", NewYearPlace.Upright, 720, 760))) for (t in listOf(1.5f, 5f, 7f)) {
                if (n > 0 && t != 5f) continue
                val image = ImageBitmap(w, h)
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat())) {
                    drawRect(Color(0xFF16222F))
                    newYear(t, letters, place, few = n == 1)
                }
                System.getenv("ROAD_SHOTS")?.let { dir -> File(dir, "ny-$name-$n-$t.png").outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) } }
            }
        }
    }

    private data class Shot(val name: String, val place: NewYearPlace, val w: Int, val h: Int)
}
