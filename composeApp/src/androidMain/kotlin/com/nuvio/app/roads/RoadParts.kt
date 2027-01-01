package com.nuvio.app.roads

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.hub.*
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalTextApi::class)
private val Shoulders = FontFamily(Font(com.nuvio.app.R.font.big_shoulders_display, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800))))

@Composable
private fun Shout(text: String, size: TextUnit, color: Color, modifier: Modifier, lines: Int, align: TextAlign?) = Text(
    text.uppercase(), modifier, color = color, fontSize = size, lineHeight = size * 1.02f, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align,
    style = TextStyle(fontFamily = Shoulders, fontWeight = FontWeight.ExtraBold)
)

/** A road map's name the way its poster writes it. */
@Composable
internal fun RoadName(name: String, size: Int, color: Color = Hub.text, modifier: Modifier = Modifier, lines: Int = 3) = Shout(name, size.sp, color, modifier, lines, null)

/** [color] light enough to read on a dark page. */
internal fun soft(color: Int): Color = lerp(Color.White, Color(color), .72f)

@Composable
internal fun Emblem(name: String, color: Color, modifier: Modifier) =
    AsyncImage(FranchiseRepository.get(LocalContext.current).emblem(name), null, modifier, contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(color))

/** A picture of a stop: the usual one, or TMDB's when there is none. */
@Composable
internal fun StopPicture(node: FranchiseNode, kind: String, modifier: Modifier) {
    var url by remember(node.contentId, kind) { mutableStateOf(node.imdb?.let { artOf(it, kind) }) }
    val roads = FranchiseRepository.get(LocalContext.current)
    val other by produceState<String?>(null, node.contentId, url == null) { if (url == null) value = roads.images(node)?.let { if (kind == "poster") it.poster else it.backdrop } }
    AsyncImage(url ?: other, null, modifier, contentScale = ContentScale.Crop, onError = { url = null })
}

@Composable
internal fun StopPoster(node: FranchiseNode, modifier: Modifier, corner: Int = 9, named: Boolean = false) =
    Box(modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(corner.dp)).background(Hub.card), contentAlignment = Alignment.Center) {
        if (named) HubText(node.title, Modifier.padding(4.dp), 10, color = Hub.muted, align = TextAlign.Center, maxLines = 4)
        StopPicture(node, "poster", Modifier.fillMaxSize())
    }

/** The logo of [pack], or null when its name is written out. */
@Composable
internal fun logoOf(pack: FranchisePack): String? = if (pack.origin == RoadOrigin.APP) FranchiseRepository.get(LocalContext.current).logo(pack.id) else RoadLogo.url(RoadLogo.ofRoad(pack))

@Composable
internal fun progressLine(c: FranchiseCover): String = if (c.watched > 0) stringResource(Res.string.hub_of_watched, c.watched, c.stops.size) else pluralStringResource(Res.plurals.hub_titles, c.stops.size, c.stops.size)

/** A road map's poster: its emblem in its color, its logo or name, and its road lit as far as you've come. */
@Composable
internal fun RoadPoster(
    name: String, accent: Int, emblem: String, logo: String?, line: String, modifier: Modifier = Modifier, share: Float = 0f,
    /** One somebody made has its title above the icon when a logo takes the name's place. */
    made: Boolean = true, logoUrl: String? = RoadLogo.url(logo), onClick: (() -> Unit)? = null
) {
    val color = Color(accent)
    val dark = Color(0xFF101113)
    BoxWithConstraints(
        modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(Brush.verticalGradient(0f to lerp(dark, color, .34f), .72f to dark))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).semantics(mergeDescendants = true) { contentDescription = "$name, $line" }
    ) {
        val u = maxWidth / 100
        val density = LocalDensity.current
        fun text(units: Float) = with(density) { (u * units).toSp() }
        var written by remember(logoUrl) { mutableStateOf(logoUrl == null) }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            val titled = made && !written
            if (titled) Shout(name, text(9.5f), Color.White, Modifier.padding(start = u * 6, end = u * 6, top = u * 6), 2, TextAlign.Center)
            Emblem(emblem, soft(accent), Modifier.padding(top = u * (if (titled) 3 else 13)).size(u * (if (titled) 34 else 40)))
            if (written) Shout(name, text(if (name.length > 18) 11.5f else 14f), Color.White, Modifier.padding(start = u * 6, end = u * 6, top = u * 6), 3, TextAlign.Center)
            else AsyncImage(logoUrl, null, Modifier.padding(top = u * 5).width(u * 80).height(u * 24), contentScale = ContentScale.Fit, onError = { written = true })
        }
        HubText(line, Modifier.align(Alignment.BottomCenter).padding(bottom = u * 19), maxOf(10, (maxWidth.value * .076f).toInt()), color = Color(0xFFDFE3E2), maxLines = 1)
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 188f
            val road = Path().apply {
                moveTo(0f, 262f * k)
                cubicTo(30f * k, 254f * k, 48f * k, 270f * k, 78f * k, 266f * k)
                cubicTo(108f * k, 262f * k, 112f * k, 250f * k, 134f * k, 253f * k)
                cubicTo(156f * k, 256f * k, 166f * k, 276f * k, 188f * k, 270f * k)
            }
            drawPath(road, Color(0xFF2A2D30), style = Stroke(12f * k))
            drawPath(road, Color.White.copy(alpha = .4f), style = Stroke(1.3f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * k, 6f * k))))
            if (share > 0f) {
                val lit = Path()
                PathMeasure().apply { setPath(road, false) }.let { it.getSegment(0f, it.length * share, lit, true) }
                drawPath(lit, color, style = Stroke(5f * k, cap = StrokeCap.Round))
            }
        }
    }
}

@Composable
internal fun RoadCover(pack: FranchisePack, modifier: Modifier = Modifier, line: String? = null, onClick: (() -> Unit)? = null) =
    RoadPoster(pack.name, pack.accent, pack.emblem, null, line ?: pluralStringResource(Res.plurals.hub_titles, pack.routes.first().keys.size, pack.routes.first().keys.size), modifier, made = pack.origin != RoadOrigin.APP, logoUrl = logoOf(pack), onClick = onClick)

@Composable
internal fun RoadCover(c: FranchiseCover, modifier: Modifier = Modifier, onClick: () -> Unit) =
    RoadPoster(c.pack.name, c.pack.accent, c.pack.emblem, null, progressLine(c), modifier, c.share, c.pack.origin != RoadOrigin.APP, logoOf(c.pack), onClick)

/** How far along, as a line that fills. */
@Composable
internal fun Meter(share: Float, color: Color, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = .24f))) {
    Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(5.dp).clip(CircleShape).background(color))
}

/** Somebody the road introduces: their portrait, or their initials. */
@Composable
internal fun Face(who: FranchiseCharacter, faces: Map<String, String>, color: Color, size: Int = 54) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(lerp(Hub.raised, color, .34f)), contentAlignment = Alignment.Center) {
        HubText(who.name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase(), weight = FontWeight.SemiBold)
        val picture = who.image ?: faces[FranchiseRepository.faceKey(who.actor)]
        if (!picture.isNullOrEmpty()) AsyncImage(tmdbImage(picture, "w185"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
    }

/** "Season 2, episodes 1 to 7"; blank for a movie. */
@Composable
internal fun partWords(n: FranchiseNode): String {
    if (!n.tv) return ""
    if (n.seasons.isEmpty()) return stringResource(Res.string.hub_all_seasons)
    if (n.seasons == listOf(0) && n.episodeFrom != null && n.episodeTo == n.episodeFrom) return stringResource(Res.string.hub_special)
    val l = n.seasons.filter { it > 0 }
    val specials = if (0 in n.seasons) stringResource(Res.string.hub_specials) else null
    val s = listOfNotNull(when {
        l.isEmpty() -> null
        l.size == 1 -> stringResource(Res.string.hub_season, l[0])
        l.last() - l.first() == l.size - 1 -> stringResource(Res.string.hub_seasons_to, l.first(), l.last())
        else -> stringResource(Res.string.hub_seasons_178b, l.joinToString(", "))
    }, specials).joinToString(" + ")
    val from = n.episodeFrom ?: return s
    return s + ", " + when (n.episodeTo) { null -> stringResource(Res.string.hub_from_episode, from); from -> stringResource(Res.string.hub_episode_0878, from); else -> stringResource(Res.string.hub_episodes_to, from, n.episodeTo) }
}

/** An order's name: its own, or what the app calls it. */
@Composable
internal fun orderName(kind: OrderKind, own: String = ""): String = when (kind) {
    OrderKind.RELEASE -> stringResource(Res.string.hub_order_release)
    OrderKind.STORY -> stringResource(Res.string.hub_order_story)
    OrderKind.SHORT -> stringResource(Res.string.hub_order_short)
    OrderKind.OWN -> if (own.isBlank()) stringResource(Res.string.hub_order_own) else if (own == OrderKind.OWN.title) stringResource(Res.string.hub_watch_order) else own
}

/** A route's name. The app's own road maps say theirs; the others have one of the orders everybody can use. */
@Composable
internal fun routeName(pack: FranchisePack, r: FranchiseRoute): String = if (pack.origin == RoadOrigin.APP) r.name else orderName(OrderKind.of(r.id), r.name)
