// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music.next

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** The four card designs a listener can pick from. */
internal enum class LyricsShareStyle { CoverGradient, BlurredCover, DarkPlain, LightPlain }

/** The lines, wrapping and sizing that the share card needs. Pure, so it can be unit tested. */
internal object LyricsShareText {
    const val MAX_LINES = 6
    const val ROW_SPACING = 1.3f
    const val GROUP_SPACING = 0.6f
    private const val ELLIPSIS = "…"
    private val WHITESPACE = Regex("\\s+")

    /** Trims each line and drops the blank gap lines that lyrics use between verses. */
    fun cleanLines(lines: List<String>): List<String> = lines.map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Adds or removes [index] from the picked lines. Picks stop at [max], and the last pick
     * can't be removed, so a card always has at least one line.
     */
    fun toggleSelection(selected: Set<Int>, index: Int, max: Int = MAX_LINES): Set<Int> = when {
        index in selected -> if (selected.size > 1) selected - index else selected
        selected.size >= max -> selected
        else -> selected + index
    }

    /**
     * Breaks [text] into at most [maxLines] rows no wider than [maxWidth], as measured by
     * [measure]. Words are kept whole when they fit and split by character when they don't.
     * If the text runs past [maxLines], the last row ends with an ellipsis.
     */
    fun wrap(text: String, maxWidth: Float, maxLines: Int, measure: (String) -> Float): List<String> {
        require(maxLines >= 1) { "maxLines must be at least 1" }
        val words = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val pieces = words.flatMap { splitWord(it, maxWidth, measure) }
        val rows = ArrayList<String>()
        var current = ""
        for (piece in pieces) {
            val candidate = if (current.isEmpty()) piece else "$current $piece"
            if (measure(candidate) <= maxWidth) {
                current = candidate
                continue
            }
            if (current.isNotEmpty()) {
                rows += current
                if (rows.size == maxLines) return withEndEllipsis(rows, maxWidth, measure)
            }
            current = piece
        }
        if (current.isNotEmpty()) rows += current
        return rows
    }

    /** Height of a block of wrapped lyric groups at [textSize]: rows, plus a gap between lyric lines. */
    fun blockHeight(groups: List<List<String>>, textSize: Float): Float {
        val rows = groups.sumOf { it.size }
        val gaps = max(0, groups.size - 1)
        return rows * textSize * ROW_SPACING + gaps * textSize * GROUP_SPACING
    }

    /**
     * Picks the largest of [sizes] (in descending order) at which every lyric line fits in
     * [maxHeight]. If none fits, the smallest size is used and the lines are cut, with an
     * ellipsis on the last row that is shown.
     */
    fun layoutLyrics(
        lines: List<String>,
        maxWidth: Float,
        maxHeight: Float,
        sizes: List<Float>,
        maxRowsPerLine: Int,
        measure: (text: String, textSize: Float) -> Float,
    ): LyricsLayout {
        require(sizes.isNotEmpty()) { "At least one text size is needed" }
        for (size in sizes) {
            val groups = lines.map { wrap(it, maxWidth, maxRowsPerLine) { text -> measure(text, size) } }
            if (blockHeight(groups, size) <= maxHeight) return LyricsLayout(size, groups)
        }
        val size = sizes.last()
        val measureAt: (String) -> Float = { text -> measure(text, size) }
        val rowHeight = size * ROW_SPACING
        val kept = ArrayList<List<String>>()
        var used = 0f
        var cut = false
        for (group in lines.map { wrap(it, maxWidth, maxRowsPerLine, measureAt) }) {
            if (group.isEmpty()) continue
            val gap = if (kept.isEmpty()) 0f else size * GROUP_SPACING
            val rowsFit = ((maxHeight - used - gap) / rowHeight).toInt()
            if (rowsFit >= group.size) {
                kept += group
                used += gap + group.size * rowHeight
                continue
            }
            if (rowsFit >= 1) kept += group.take(rowsFit)
            cut = true
            break
        }
        if (cut && kept.isNotEmpty()) {
            val last = kept.last()
            kept[kept.lastIndex] = last.dropLast(1) + withEllipsis(last.last(), maxWidth, measureAt)
        }
        return LyricsLayout(size, kept)
    }

    private fun splitWord(word: String, maxWidth: Float, measure: (String) -> Float): List<String> {
        if (measure(word) <= maxWidth) return listOf(word)
        val pieces = ArrayList<String>()
        var start = 0
        while (start < word.length) {
            var end = start + 1
            while (end < word.length && measure(word.substring(start, end + 1)) <= maxWidth) end++
            pieces += word.substring(start, end)
            start = end
        }
        return pieces
    }

    private fun withEndEllipsis(rows: List<String>, maxWidth: Float, measure: (String) -> Float): List<String> {
        val kept = rows.toMutableList()
        kept[kept.lastIndex] = withEllipsis(kept.last(), maxWidth, measure)
        return kept
    }

    private fun withEllipsis(line: String, maxWidth: Float, measure: (String) -> Float): String {
        val base = line.trimEnd()
        var end = base.length
        while (end > 0 && measure(base.substring(0, end).trimEnd() + ELLIPSIS) > maxWidth) end--
        return base.substring(0, end).trimEnd() + ELLIPSIS
    }
}

/** Lyric groups after fitting: one group per picked line, each already wrapped into rows. */
internal data class LyricsLayout(val textSize: Float, val groups: List<List<String>>)

/** Colour maths on ARGB ints, using the WCAG relative luminance and contrast ratio. */
internal object LyricsShareColor {
    fun luminance(argb: Int): Double {
        fun linear(channel: Int): Double {
            val s = channel / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear((argb shr 16) and 0xFF) +
            0.7152 * linear((argb shr 8) and 0xFF) +
            0.0722 * linear(argb and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Multiplies the red, green and blue channels by [factor], keeping alpha. */
    fun scale(argb: Int, factor: Double): Int {
        fun channel(shift: Int): Int = (((argb shr shift) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        return (argb and 0xFF000000.toInt()) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Darkens [background] step by step until [text] reaches [minRatio] on it. */
    fun darkenUntilReadable(background: Int, text: Int, minRatio: Double): Int {
        var result = background
        repeat(40) {
            if (contrast(text, result) >= minRatio) return result
            result = scale(result, 0.9)
        }
        return result
    }
}

/** The colours and treatment for one card style, worked out from the cover's colours. */
internal data class LyricsSharePalette(
    val backgroundTop: Int,
    val backgroundBottom: Int,
    val primary: Int,
    val secondary: Int,
    val rule: Int,
    val placeholder: Int,
    /** Draw the cover blurred behind the text, under [scrim]. */
    val blurCover: Boolean,
    val scrim: Int,
) {
    companion object {
        private val WHITE = 0xFFFFFFFF.toInt()
        private val DARK_BACKGROUND = 0xFF0E0D12.toInt()
        private val DARK_SECONDARY = 0xFFBDB8C8.toInt()
        private val LIGHT_BACKGROUND = 0xFFF5F2EC.toInt()
        private val LIGHT_PRIMARY = 0xFF141318.toInt()
        private val LIGHT_SECONDARY = 0xFF4A4654.toInt()
        /** Lighter than white on purpose, so the secondary line stays legible on a dark cover. */
        private val COVER_SECONDARY = 0xFFE4E0EE.toInt()
        private val SCRIM = 0xB3000000.toInt()
        private const val MIN_CONTRAST = 4.5

        /**
         * [coverColours] is the cover's top-half and bottom-half average, or null when there is
         * no cover. Cover styles fall back to the plain dark card without one.
         */
        fun resolve(style: LyricsShareStyle, coverColours: Pair<Int, Int>?): LyricsSharePalette {
            val effective = if (coverColours == null &&
                (style == LyricsShareStyle.CoverGradient || style == LyricsShareStyle.BlurredCover)
            ) {
                LyricsShareStyle.DarkPlain
            } else {
                style
            }
            return when (effective) {
                LyricsShareStyle.DarkPlain -> plain(DARK_BACKGROUND, WHITE, DARK_SECONDARY)
                LyricsShareStyle.LightPlain -> plain(LIGHT_BACKGROUND, LIGHT_PRIMARY, LIGHT_SECONDARY)
                LyricsShareStyle.CoverGradient -> {
                    val (top, bottom) = requireNotNull(coverColours)
                    // Dark cover tints keep white text readable; the secondary colour is the stricter test.
                    fun tint(colour: Int) = LyricsShareColor.darkenUntilReadable(
                        background = LyricsShareColor.scale(colour, 0.6),
                        text = COVER_SECONDARY,
                        minRatio = MIN_CONTRAST,
                    )
                    LyricsSharePalette(
                        backgroundTop = tint(top),
                        backgroundBottom = tint(bottom),
                        primary = WHITE,
                        secondary = COVER_SECONDARY,
                        rule = withAlpha(COVER_SECONDARY, 0x40),
                        placeholder = withAlpha(WHITE, 0x26),
                        blurCover = false,
                        scrim = 0,
                    )
                }
                LyricsShareStyle.BlurredCover -> LyricsSharePalette(
                    backgroundTop = DARK_BACKGROUND,
                    backgroundBottom = DARK_BACKGROUND,
                    primary = WHITE,
                    secondary = COVER_SECONDARY,
                    rule = withAlpha(COVER_SECONDARY, 0x40),
                    placeholder = withAlpha(WHITE, 0x26),
                    blurCover = true,
                    scrim = SCRIM,
                )
            }
        }

        private fun plain(background: Int, primary: Int, secondary: Int) = LyricsSharePalette(
            backgroundTop = background,
            backgroundBottom = background,
            primary = primary,
            secondary = secondary,
            rule = withAlpha(secondary, 0x40),
            placeholder = withAlpha(primary, 0x26),
            blurCover = false,
            scrim = 0,
        )

        private fun withAlpha(colour: Int, alpha: Int): Int = (colour and 0x00FFFFFF) or (alpha shl 24)
    }
}
