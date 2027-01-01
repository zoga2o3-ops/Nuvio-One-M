// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.nuvio.app.music.next

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.artworkAt
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.compose.resources.stringResource
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGContextRestoreGState
import platform.CoreGraphics.CGContextSaveGState
import platform.CoreGraphics.CGDataProviderCopyData
import platform.CoreGraphics.CGImageCreateWithImageInRect
import platform.CoreGraphics.CGImageGetBytesPerRow
import platform.CoreGraphics.CGImageGetDataProvider
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSAttributedString
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.NSStringDrawingUsesLineFragmentOrigin
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIBezierPath
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsGetCurrentContext
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIRectFill
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindowScene
import platform.UIKit.boundingRectWithSize
import platform.UIKit.drawWithRect
import platform.UIKit.popoverPresentationController
import java.util.concurrent.TimeUnit

/**
 * Lets the listener pick up to six lines of the song's lyrics, choose a card style, and share
 * the card as an image through the system share sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricsShareSheet(
    song: Song,
    lines: List<String>,
    onDismiss: () -> Unit,
) {
    val context = musicAppContext()
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cleaned = remember(lines) { LyricsShareText.cleanLines(lines) }
    var selected by remember(cleaned) {
        mutableStateOf(if (cleaned.isEmpty()) emptySet() else setOf(0))
    }
    var style by remember { mutableStateOf(LyricsShareStyle.CoverGradient) }
    var sharing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val chooserTitle = stringResource(Res.string.music_lyrics_share_chooser)
    val failedMessage = stringResource(Res.string.music_lyrics_share_failed)
    val maxLines = LyricsShareText.MAX_LINES

    fun dismiss() {
        scope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
    }

    fun shareCard() {
        if (sharing || selected.isEmpty()) return
        val picked = selected.sorted().map { cleaned[it] }
        sharing = true
        errorText = null
        scope.launch {
            val cover = loadLyricsShareCover(context, song)
            val image = runCatching {
                LyricsShareRenderer.render(
                    LyricsShareCard(
                        title = song.title,
                        artist = song.artist,
                        lines = picked,
                        style = style,
                        cover = cover,
                    ),
                )
            }.getOrNull()
            val shared = image != null && runCatching { shareLyricsCardImage(image) }.getOrDefault(false)
            sharing = false
            if (!shared) errorText = failedMessage
        }
    }

    NuvioModalBottomSheet(
        onDismissRequest = { dismiss() },
        sheetState = sheetState,
        containerColor = NpColors.Sheet,
        contentColor = MusicPalette.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(Res.string.music_lyrics_share_title),
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.88).sp,
            )
            Spacer(Modifier.height(4.dp))
            if (cleaned.isEmpty()) {
                Text(
                    text = stringResource(Res.string.music_lyrics_share_empty),
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                )
                return@NuvioModalBottomSheet
            }
            Text(
                text = if (selected.size >= maxLines) {
                    stringResource(Res.string.music_lyrics_share_limit)
                } else {
                    stringResource(Res.string.music_lyrics_share_pick_hint)
                },
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
            ) {
                itemsIndexed(cleaned) { index, line ->
                    val picked = index in selected
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(musicCorner(14.dp)))
                            .background(if (picked) MusicPalette.accentSoft else MusicPalette.surface)
                            .border(
                                width = 1.dp,
                                color = if (picked) MusicPalette.accent else MusicPalette.border,
                                shape = RoundedCornerShape(musicCorner(14.dp)),
                            )
                            .clickable {
                                selected = LyricsShareText.toggleSelection(selected, index)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = line,
                            color = if (picked) MusicPalette.text else MusicPalette.textSecondary,
                            fontSize = 16.sp,
                            fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(Res.string.music_lyrics_share_count, selected.size, maxLines),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(Res.string.music_lyrics_share_style_heading),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LyricsShareStyle.entries.forEach { option ->
                    MusicPill(
                        label = lyricsShareStyleLabel(option),
                        selected = style == option,
                        onClick = { style = option },
                        compact = true,
                    )
                }
            }
            errorText?.let { message ->
                Spacer(Modifier.height(10.dp))
                Text(
                    text = message,
                    color = MusicPalette.error,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(20.dp))
            MusicPill(
                label = stringResource(Res.string.music_lyrics_share_action),
                selected = true,
                onClick = { shareCard() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun lyricsShareStyleLabel(style: LyricsShareStyle): String = when (style) {
    LyricsShareStyle.CoverGradient -> stringResource(Res.string.music_lyrics_share_style_gradient)
    LyricsShareStyle.BlurredCover -> stringResource(Res.string.music_lyrics_share_style_blurred)
    LyricsShareStyle.DarkPlain -> stringResource(Res.string.music_lyrics_share_style_dark)
    LyricsShareStyle.LightPlain -> stringResource(Res.string.music_lyrics_share_style_light)
}

internal data class LyricsShareCard(
    val title: String,
    val artist: String,
    /** The picked lines, already cleaned and in song order. */
    val lines: List<String>,
    val style: LyricsShareStyle,
    /** The square cover, or null when none could be loaded. */
    val cover: UIImage?,
)

/** Draws the lyrics card to a 4:5 image with UIKit. */
internal object LyricsShareRenderer {
    const val WIDTH = 1080
    const val HEIGHT = 1350
    private const val MARGIN = 88.0
    private const val COVER_SIZE = 200.0
    private const val COVER_RADIUS = 28.0
    private const val TITLE_SIZE = 44.0
    private const val TITLE_SPACING = 52.0
    private const val ARTIST_SIZE = 34.0
    private const val ARTIST_SPACING = 42.0
    private const val LYRICS_TOP = 400.0
    private const val LYRICS_BOTTOM = 1240.0
    private const val LYRICS_MAX_ROWS = 4
    private const val BLUR_DIVISOR = 24
    private val LYRIC_SIZES = (84 downTo 40 step 4).map { it.toFloat() }

    fun render(card: LyricsShareCard): UIImage {
        val palette = LyricsSharePalette.resolve(card.style, card.cover?.let { coverColours(it) })
        val format = UIGraphicsImageRendererFormat().apply {
            scale = 1.0
            opaque = true
        }
        val renderer = UIGraphicsImageRenderer(
            size = CGSizeMake(WIDTH.toDouble(), HEIGHT.toDouble()),
            format = format,
        )
        return renderer.imageWithActions { _ ->
            drawBackground(palette, card.cover)
            drawCoverArt(card.cover, palette)
            val textLeft = MARGIN + COVER_SIZE + 40.0
            val textWidth = WIDTH - MARGIN - textLeft
            val titleRows = LyricsShareText.wrap(card.title, textWidth.toFloat(), 2) { text ->
                textWidth(text, TITLE_SIZE, bold = true)
            }
            val titleBottom = drawRows(
                rows = titleRows,
                x = textLeft,
                top = MARGIN + 8.0,
                size = TITLE_SIZE,
                spacing = TITLE_SPACING,
                colourArgb = palette.primary,
                bold = true,
                maxWidth = textWidth,
            )
            val artistRows = LyricsShareText.wrap(card.artist, textWidth.toFloat(), 1) { text ->
                textWidth(text, ARTIST_SIZE, bold = false)
            }
            drawRows(
                rows = artistRows,
                x = textLeft,
                top = titleBottom + 10.0,
                size = ARTIST_SIZE,
                spacing = ARTIST_SPACING,
                colourArgb = palette.secondary,
                bold = false,
                maxWidth = textWidth,
            )
            val ruleY = MARGIN + COVER_SIZE + 48.0
            colorFromArgb(palette.rule).setFill()
            UIRectFill(CGRectMake(MARGIN, ruleY, WIDTH - 2.0 * MARGIN, 2.0))
            drawLyrics(card.lines, palette)
        }
    }

    /** Average colours of the cover's top and bottom halves, used for the gradient and the blur. */
    private fun coverColours(cover: UIImage): Pair<Int, Int>? = runCatching {
        val format = UIGraphicsImageRendererFormat().apply {
            scale = 1.0
            opaque = true
        }
        val tiny = UIGraphicsImageRenderer(size = CGSizeMake(1.0, 2.0), format = format).imageWithActions { _ ->
            cover.drawInRect(CGRectMake(0.0, 0.0, 1.0, 2.0))
        }
        val cg = tiny.CGImage ?: return@runCatching null
        val provider = CGImageGetDataProvider(cg) ?: return@runCatching null
        val data = CGDataProviderCopyData(provider) ?: return@runCatching null
        try {
            val length = CFDataGetLength(data).toInt()
            val ptr = CFDataGetBytePtr(data) ?: return@runCatching null
            val bytes = ptr.reinterpret<ByteVar>().readBytes(length)
            val rowBytes = CGImageGetBytesPerRow(cg).toInt()
            if (rowBytes <= 0 || bytes.size < rowBytes + 4) return@runCatching null
            argbFromRgb(bytes, 0) to argbFromRgb(bytes, rowBytes)
        } finally {
            CFRelease(data)
        }
    }.getOrNull()

    private fun argbFromRgb(bytes: ByteArray, offset: Int): Int {
        val r = bytes[offset].toInt() and 0xFF
        val g = bytes[offset + 1].toInt() and 0xFF
        val b = bytes[offset + 2].toInt() and 0xFF
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun drawBackground(palette: LyricsSharePalette, cover: UIImage?) {
        val full = CGRectMake(0.0, 0.0, WIDTH.toDouble(), HEIGHT.toDouble())
        if (palette.blurCover && cover != null) {
            val tinyWidth = WIDTH / BLUR_DIVISOR.toDouble()
            val tinyHeight = HEIGHT / BLUR_DIVISOR.toDouble()
            val format = UIGraphicsImageRendererFormat().apply {
                scale = 1.0
                opaque = true
            }
            val tiny = UIGraphicsImageRenderer(
                size = CGSizeMake(tinyWidth, tinyHeight),
                format = format,
            ).imageWithActions { _ ->
                drawCoverCrop(cover, 0.0, 0.0, tinyWidth, tinyHeight)
            }
            tiny.drawInRect(full)
            colorFromArgb(palette.scrim).setFill()
            UIRectFill(full)
            return
        }
        val strips = 96
        val stripHeight = HEIGHT.toDouble() / strips
        for (i in 0 until strips) {
            val t = i / (strips - 1).toDouble()
            colorFromArgb(lerpArgb(palette.backgroundTop, palette.backgroundBottom, t)).setFill()
            UIRectFill(CGRectMake(0.0, i * stripHeight, WIDTH.toDouble(), stripHeight + 1.0))
        }
    }

    private fun drawCoverArt(cover: UIImage?, palette: LyricsSharePalette) {
        val rect = CGRectMake(MARGIN, MARGIN, COVER_SIZE, COVER_SIZE)
        val path = UIBezierPath.bezierPathWithRoundedRect(rect, cornerRadius = COVER_RADIUS)
        if (cover != null) {
            val context = UIGraphicsGetCurrentContext()
            if (context != null) {
                CGContextSaveGState(context)
                path.addClip()
                drawCoverCrop(cover, MARGIN, MARGIN, COVER_SIZE, COVER_SIZE)
                CGContextRestoreGState(context)
            }
        } else {
            colorFromArgb(palette.placeholder).setFill()
            path.fill()
        }
    }

    private fun drawLyrics(lines: List<String>, palette: LyricsSharePalette) {
        val available = (LYRICS_BOTTOM - LYRICS_TOP).toFloat()
        val maxWidth = (WIDTH - 2.0 * MARGIN).toFloat()
        val layout = LyricsShareText.layoutLyrics(
            lines = lines,
            maxWidth = maxWidth,
            maxHeight = available,
            sizes = LYRIC_SIZES,
            maxRowsPerLine = LYRICS_MAX_ROWS,
            measure = { text, size -> textWidth(text, size.toDouble(), bold = true) },
        )
        val height = LyricsShareText.blockHeight(layout.groups, layout.textSize)
        var y = LYRICS_TOP + ((available - height) / 2f).toDouble()
        val spacing = layout.textSize * LyricsShareText.ROW_SPACING
        layout.groups.forEachIndexed { index, group ->
            if (index > 0) y += (layout.textSize * LyricsShareText.GROUP_SPACING).toDouble()
            y = drawRows(
                rows = group,
                x = MARGIN,
                top = y,
                size = layout.textSize.toDouble(),
                spacing = spacing.toDouble(),
                colourArgb = palette.primary,
                bold = true,
                maxWidth = maxWidth.toDouble(),
            )
        }
    }

    /** Draws [cover] centre-cropped into the destination rectangle, so a non-square cover is never stretched. */
    private fun drawCoverCrop(cover: UIImage, dstX: Double, dstY: Double, dstWidth: Double, dstHeight: Double) {
        if (dstWidth <= 0.0 || dstHeight <= 0.0) return
        val cg = cover.CGImage ?: return
        val srcWidth = CGImageGetWidth(cg).toDouble()
        val srcHeight = CGImageGetHeight(cg).toDouble()
        if (srcWidth <= 0.0 || srcHeight <= 0.0) return
        val dstAspect = dstWidth / dstHeight
        val cropLeft: Double
        val cropTop: Double
        val cropWidth: Double
        val cropHeight: Double
        if (srcWidth / srcHeight > dstAspect) {
            cropHeight = srcHeight
            cropWidth = (srcHeight * dstAspect).toInt().toDouble().coerceAtLeast(1.0)
            cropLeft = ((srcWidth - cropWidth) / 2.0).toInt().toDouble()
            cropTop = 0.0
        } else {
            cropWidth = srcWidth
            cropHeight = (srcWidth / dstAspect).toInt().toDouble().coerceAtLeast(1.0)
            cropLeft = 0.0
            cropTop = ((srcHeight - cropHeight) / 2.0).toInt().toDouble()
        }
        val cropped = CGImageCreateWithImageInRect(
            cg,
            CGRectMake(cropLeft, cropTop, cropWidth, cropHeight),
        ) ?: return
        try {
            UIImage.imageWithCGImage(cropped).drawInRect(CGRectMake(dstX, dstY, dstWidth, dstHeight))
        } finally {
            CFRelease(cropped)
        }
    }

    /** Draws each row on its own line box, centred vertically in [spacing]. Returns the y below the rows. */
    private fun drawRows(
        rows: List<String>,
        x: Double,
        top: Double,
        size: Double,
        spacing: Double,
        colourArgb: Int,
        bold: Boolean,
        maxWidth: Double,
    ): Double {
        if (rows.isEmpty()) return top
        val colour = colorFromArgb(colourArgb)
        val typeface = font(size, bold)
        var y = top
        for (row in rows) {
            val rich = attributed(row, typeface, colour)
            val (_, height) = textBounds(rich)
            val drawTop = y + (spacing - height) / 2.0
            rich.drawWithRect(
                CGRectMake(x, drawTop, maxWidth + 2.0, height + 2.0),
                NSStringDrawingUsesLineFragmentOrigin,
                null,
            )
            y += spacing
        }
        return y
    }

    private fun textWidth(text: String, size: Double, bold: Boolean): Float {
        val (width, _) = textBounds(attributed(text, font(size, bold), UIColor.blackColor))
        return width.toFloat()
    }

    private fun font(size: Double, bold: Boolean): UIFont =
        if (bold) UIFont.boldSystemFontOfSize(size) else UIFont.systemFontOfSize(size)

    private fun attributed(text: String, font: UIFont, colour: UIColor): NSAttributedString =
        NSAttributedString.create(
            text,
            mapOf<Any?, Any?>(
                NSFontAttributeName to font,
                NSForegroundColorAttributeName to colour,
            ),
        )

    private fun textBounds(rich: NSAttributedString): Pair<Double, Double> {
        val rect = rich.boundingRectWithSize(
            CGSizeMake(1.0e6, 1.0e6),
            NSStringDrawingUsesLineFragmentOrigin,
            null,
        )
        return rect.useContents { size.width to size.height }
    }

    private fun colorFromArgb(argb: Int): UIColor {
        val alpha = ((argb ushr 24) and 0xFF) / 255.0
        val red = ((argb ushr 16) and 0xFF) / 255.0
        val green = ((argb ushr 8) and 0xFF) / 255.0
        val blue = (argb and 0xFF) / 255.0
        return UIColor(red = red, green = green, blue = blue, alpha = alpha)
    }

    private fun lerpArgb(from: Int, to: Int, t: Double): Int {
        fun channel(shift: Int): Int {
            val a = (from ushr shift) and 0xFF
            val b = (to ushr shift) and 0xFF
            return (a + (b - a) * t).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}

private val lyricsShareClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}

/** Loads the song's cover at a card-sized resolution, or returns null when there is none. */
private suspend fun loadLyricsShareCover(context: Context, song: Song): UIImage? = withContext(Dispatchers.IO) {
    val url = runCatching { MusicArtworkResolver.resolve(context, song) }.getOrNull().artworkAt(720)
        ?: return@withContext null
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", "NuvioOne/1.0 (iOS)")
        .build()
    runCatching {
        lyricsShareClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val bytes = response.body?.bytes() ?: return@use null
            val data = bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
            UIImage.imageWithData(data)
        }
    }.getOrNull()
}

/** Opens the system share sheet with the rendered card image. */
private fun shareLyricsCardImage(image: UIImage): Boolean {
    val presenter = topViewControllerForShare() ?: return false
    val sheet = UIActivityViewController(activityItems = listOf(image), applicationActivities = null)
    // Required on iPad: an unanchored UIActivityViewController popover raises an
    // Objective-C exception and terminates the app.
    sheet.popoverPresentationController?.let { popover ->
        popover.sourceView = presenter.view
        popover.sourceRect = presenter.view.bounds.useContents {
            CGRectMake(size.width / 2.0, size.height / 2.0, 1.0, 1.0)
        }
        popover.permittedArrowDirections = 0uL
    }
    presenter.presentViewController(sheet, animated = true, completion = null)
    return true
}

private fun topViewControllerForShare(): UIViewController? {
    val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
    val window = scenes
        .firstOrNull { it.activationState == UISceneActivationStateForegroundActive && it.keyWindow != null }
        ?.keyWindow
        ?: scenes.firstOrNull()?.keyWindow
        ?: UIApplication.sharedApplication.keyWindow
    var controller = window?.rootViewController ?: return null
    while (true) {
        controller = controller.presentedViewController ?: break
    }
    return controller
}
