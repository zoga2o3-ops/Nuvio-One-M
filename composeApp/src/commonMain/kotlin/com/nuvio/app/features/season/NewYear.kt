package com.nuvio.app.features.season

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas as Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * A few fireworks that write "Happy New Year" over the big picture on Home, once on each device. Our service has the
 * last word ([wanted]), so they can be stopped without an update. The phone and the TV have the same drawing.
 */
internal object NewYear {
    const val ADDRESS = "https://nuvioone-scores.zoga2o3.workers.dev/v1/season"
    const val PLAYED = "new_year_2027"
    const val LENGTH = 8.4f

    /** [day] as "yyyy-MM-dd": they end by themselves. */
    fun inSeason(day: String): Boolean = day in "2026-12-31".."2027-01-04"

    fun wanted(answer: String): Boolean = Regex("\"fireworks\"\\s*:\\s*true").containsMatchIn(answer)
}

/** Where the words go, in shares of the picture, and how far left the bursts may be. */
internal class NewYearPlace(val x: Float, val y: Float, val width: Float, val from: Float) {
    companion object {
        /** The picture on the right side of the TV. */
        val Side = NewYearPlace(.6f, .4f, .64f, .3f)
        val Wide = NewYearPlace(.73f, .4f, .44f, .5f)
        val Upright = NewYearPlace(.5f, .42f, .84f, .08f)
    }
}

/** [mayPlay] is asked when everything is ready to start; [onPlayed] is told at the start, so it is never seen twice. */
@Composable
internal fun NewYearSky(words: String, place: NewYearPlace, few: Boolean, modifier: Modifier, mayPlay: suspend () -> Boolean, onPlayed: () -> Unit) {
    val measurer = rememberTextMeasurer()
    var letters by remember { mutableStateOf<List<Offset>?>(null) }
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        // Home settles first.
        delay(1_200)
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f || !mayPlay()) return@LaunchedEffect
        letters = withContext(Dispatchers.Default) { runCatching { newYearLetters(words, measurer) }.getOrNull() }?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        onPlayed()
        val start = withFrameNanos { it }
        while (time.floatValue < NewYear.LENGTH) withFrameNanos { time.floatValue = (it - start) / 1e9f }
        letters = null
    }
    val shown = letters ?: return
    Canvas(modifier) { newYear(time.floatValue, shown, place, few) }
}

/** Evenly spread points along the middle of the letters' strokes, in shares of the width, from the middle of the text. */
internal fun newYearLetters(words: String, measurer: TextMeasurer): List<Offset> {
    val w = 600
    val lines = words.split('\n')
    fun measure(line: String, size: Float) = measurer.measure(line, TextStyle(color = Color.White, fontSize = size.sp), softWrap = false, maxLines = 1, density = Density(1f, 1f))
    val size = min(127f, 127f * (w - 14) / lines.maxOf { measure(it, 127f).size.width })
    val laid = lines.map { measure(it, size) }
    val step = laid.maxOf { it.size.height } * .88f
    val h = (step * lines.size + size * .4f).roundToInt()
    val image = ImageBitmap(w, h)
    val surface = Surface(image)
    laid.forEachIndexed { i, l ->
        surface.save()
        surface.translate((w - l.size.width) / 2f, i * step)
        l.multiParagraph.paint(surface, Color.White)
        surface.restore()
    }
    val pixels = image.toPixelMap()
    val ink = BooleanArray(w * h) { pixels[it % w, it / w].alpha > .47f }
    fun on(x: Int, y: Int) = x in 0 until w && y in 0 until h && ink[y * w + x]
    fun run(x: Int, y: Int, dx: Int, dy: Int): Int {
        var n = 0
        while (n < 24 && on(x + dx * (n + 1), y + dy * (n + 1))) n++
        return n
    }
    val gap = 7.3f
    val across = (w / gap).toInt() + 3
    val cells = HashMap<Int, MutableList<Offset>>()
    val kept = ArrayList<Offset>()
    for (y in 0 until h) for (x in 0 until w) {
        if (!on(x, y)) continue
        // The middle of a stroke is as far from its edge on both sides.
        val middle = DIRECTIONS.any { (dx, dy) -> val a = run(x, y, dx, dy); val b = run(x, y, -dx, -dy); abs(a - b) <= 1 && a + b < 17 }
        if (!middle) continue
        val cx = (x / gap).toInt() + 1
        val cy = (y / gap).toInt() + 1
        val near = (-1..1).any { i -> (-1..1).any { j -> cells[(cy + j) * across + cx + i]?.any { hypot(it.x - x, it.y - y) < gap } == true } }
        if (near) continue
        val at = Offset(x.toFloat(), y.toFloat())
        cells.getOrPut(cy * across + cx) { ArrayList(2) }.add(at)
        kept.add(at)
    }
    if (kept.isEmpty()) return kept
    val middle = (kept.minOf { it.y } + kept.maxOf { it.y }) / 2
    return kept.map { Offset((it.x - w / 2f) / w, (it.y - middle) / w) }
}

private val DIRECTIONS = listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)
private val GOLD = Color(0xFFFFD98A)
private val INK = listOf(Color(0xFFFFE1A0), Color.White, Color(0xFFFFC9A3), Color(0xFFBCD4FF))

private class Burst(val at: Float, val x: Float, val y: Float, val r: Float, val color: Color)
private val SKY = listOf(
    Burst(.2f, .22f, .28f, .20f, GOLD), Burst(.9f, .78f, .24f, .19f, Color(0xFFA9C8FF)),
    Burst(5.5f, .12f, .22f, .15f, Color(0xFFFFB3A7)), Burst(5.9f, .86f, .26f, .17f, GOLD)
)
private const val RISE = .7f
private const val GLOW = 2.1f
private const val WRITE = 2.6f
private const val FADE = 6.4f

/** The sky at second [t]. [few]: fewer sparks, for slow devices. */
internal fun DrawScope.newYear(t: Float, letters: List<Offset>, place: NewYearPlace, few: Boolean) {
    val unit = min(size.width * (if (place === NewYearPlace.Side) .85f else .56f), size.height).let { if (place === NewYearPlace.Upright) size.width * .56f else it }
    val spark = (unit / 210).coerceAtLeast(1f)
    fun dot(x: Float, y: Float, r: Float, color: Color, alpha: Float) {
        if (alpha <= .01f) return
        if (!few) drawCircle(color, r * 2.6f, Offset(x, y), alpha.coerceAtMost(1f) * .36f)
        drawCircle(color, r, Offset(x, y), alpha.coerceAtMost(1f))
    }
    fun rocket(x: Float, y: Float, a: Float, color: Color) {
        val left = (1 - a / RISE).pow(2)
        for (i in 0 until 7) dot(x, y + left * unit * .45f + i * spark * 3, spark * (.9f - i * .1f), color, .85f * (1 - i / 7f))
    }
    SKY.forEachIndexed { n, b ->
        val a = t - b.at
        if (a < 0 || a > RISE + GLOW) return@forEachIndexed
        val x = (place.from + (1 - place.from) * b.x) * size.width
        val y = b.y * size.height
        if (a < RISE) return@forEachIndexed rocket(x, y, a, b.color)
        val s = a - RISE
        val fade = (1 - s / GLOW).coerceAtLeast(0f).pow(.8f)
        val dots = if (few) 22 else 44
        for (i in 0 until dots) {
            // The golden angle spreads them evenly; each spark drags a short tail.
            val way = i * 2.39996f + n
            val far = b.r * unit * (.45f + .55f * sqrt((i + .5f) / dots))
            for (k in 0 until if (few) 2 else 4) {
                val q = (s - k * .07f).coerceAtLeast(0f)
                val out = far * (1 - exp(-2.6f * q))
                dot(x + cos(way) * out, y + sin(way) * out + unit * .035f * q * q, spark * (.8f - k * .15f), b.color, fade * (1 - k * .2f))
            }
        }
    }
    // The words: three rockets burst, and their sparks land on the letters.
    val a = t - WRITE
    val width = place.width * size.width
    val cx = place.x * size.width
    val cy = place.y * size.height
    if (a >= 0 && a < RISE) for (i in 0..2) rocket(cx + (i - 1) * .32f * width, cy, a, INK[i])
    if (a < RISE || t >= NewYear.LENGTH) return
    val s = a - RISE
    val gone = (t - FADE).coerceAtLeast(0f)
    for (i in letters.indices) {
        val p = letters[i]
        val from = (p.x / .32f).roundToInt().coerceIn(-1, 1) * .32f
        val out = 1 - exp(-4.2f * (s - (i * 7 % 10) / 60f).coerceAtLeast(0f))
        val alpha = min(1f, s * 5) * (1 - gone / (1.1f + i % 7 * .13f)).coerceAtLeast(0f) * (.93f + .07f * sin((s * 9 + i * 1.7f) % (2 * PI.toFloat())))
        dot(cx + (from + (p.x - from) * out) * width, cy + p.y * out * width + unit * .06f * gone * gone, (width / 330).coerceAtLeast(1f) * (if (few) 1.2f else 1f), INK[i * 5 % 4], alpha)
    }
}
