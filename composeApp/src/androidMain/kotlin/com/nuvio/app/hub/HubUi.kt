package com.nuvio.app.hub

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The parts Community, Road Maps and Channel Builder are made of, in the app theme's own colors. */
internal object Hub {
    val page: Color @Composable get() = MaterialTheme.nuvio.colors.background
    val raised: Color @Composable get() = MaterialTheme.nuvio.colors.surface
    val card: Color @Composable get() = MaterialTheme.nuvio.colors.surfaceCard
    val text: Color @Composable get() = MaterialTheme.nuvio.colors.textPrimary
    val muted: Color @Composable get() = MaterialTheme.nuvio.colors.textSecondary
    val accent: Color @Composable get() = MaterialTheme.nuvio.colors.accent
    val onAccent: Color @Composable get() = MaterialTheme.nuvio.colors.onAccent
    val line: Color @Composable get() = text.copy(alpha = .13f)
    val bad = Color(0xFFFF9B93)
    val warning = Color(0xFFF2BD5A)
    val good = Color(0xFF5FDC98)
    val heart = Color(0xFFFF6B81)

    fun say(text: String) = NuvioToastController.show(text)
}

@Composable
internal fun HubText(
    text: String, modifier: Modifier = Modifier, size: Int = 15, weight: FontWeight = FontWeight.Normal,
    color: Color = Hub.text, maxLines: Int = Int.MAX_VALUE, align: TextAlign? = null, lineHeight: Float = 1.36f
) = Text(
    text, modifier, color = color, fontWeight = weight, fontSize = size.sp, lineHeight = (size * lineHeight).sp,
    maxLines = maxLines, overflow = TextOverflow.Ellipsis, textAlign = align, style = MaterialTheme.typography.bodyMedium
)

@Composable
internal fun HubIcon(icon: ImageVector, tint: Color = Hub.text, size: Dp = 22.dp, label: String? = null, modifier: Modifier = Modifier) =
    Icon(icon, label, modifier.size(size), tint = tint)

/** Room under the last item, clear of the system's own bar. */
@Composable
internal fun hubEnd(extra: Dp = 24.dp): PaddingValues =
    PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + extra)

// ------------------------------------------------------------------ pages

@Composable
internal fun HubPage(
    title: String, onBack: () -> Unit, modifier: Modifier = Modifier, sub: String? = null,
    /** Stands in the title's place. */
    head: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) = Column(modifier.fillMaxSize().background(Hub.page).statusBarsPadding().imePadding()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        HubBack(onBack)
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            if (head != null) head() else HubText(title, Modifier.semantics { heading() }, 20, FontWeight.Bold, maxLines = 2, lineHeight = 1.2f)
            if (sub != null) HubText(sub, size = 13, color = Hub.muted, maxLines = 1)
        }
        actions()
    }
    Column(Modifier.weight(1f).fillMaxWidth(), content = content)
    if (footer != null) HubFooter(footer)
}

/** A page whose picture runs up under the status bar. */
@Composable
internal fun HubPicturePage(
    onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) = Column(Modifier.fillMaxSize().background(Hub.page)) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
        content()
        Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xD9060808), Color.Transparent)))) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp)) {
                HubBack(onBack, Color(0xB80A0C0C), Color.White)
                Spacer(Modifier.weight(1f))
                actions()
            }
        }
    }
    if (footer != null) HubFooter(footer)
}

@Composable
private fun HubFooter(content: @Composable RowScope.() -> Unit) = Column(Modifier.background(Hub.page)) {
    Box(Modifier.fillMaxWidth().background(Hub.line).heightIn(min = 1.dp).size(1.dp))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).navigationBarsPadding(),
        horizontalArrangement = Arrangement.spacedBy(10.dp), content = content
    )
}

@Composable
internal fun HubBack(onBack: () -> Unit, behind: Color = Color.Transparent, tint: Color = Hub.text) =
    HubIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(Res.string.action_back), behind, tint, onBack)

@Composable
internal fun HubIconButton(icon: ImageVector, label: String, behind: Color = Color.Transparent, tint: Color = Hub.text, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(behind), contentAlignment = Alignment.Center) { HubIcon(icon, tint, label = label) }
    }

@Composable
internal fun HubTabs(names: List<String>, picked: Int, onPick: (Int) -> Unit) = Column {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
        names.forEachIndexed { i, name ->
            val on = i == picked
            Box(Modifier.heightIn(min = 48.dp).selectable(on, role = Role.Tab) { onPick(i) }.padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
                HubText(name, size = 14, weight = FontWeight.SemiBold, color = if (on) Hub.text else Hub.muted, maxLines = 1)
                if (on) Box(Modifier.matchParentSize()) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(min = 3.dp).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(Hub.accent))
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Hub.line))
}

// ------------------------------------------------------------------ words between things

@Composable
internal fun HubHeading(text: String, modifier: Modifier = Modifier, first: Boolean = false, end: (@Composable () -> Unit)? = null) = Row(
    modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (first) 12.dp else 26.dp, bottom = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
) {
    HubText(text, Modifier.weight(1f).semantics { heading() }, 17, FontWeight.Bold, lineHeight = 1.25f)
    end?.invoke()
}

@Composable
internal fun HubNote(text: String, modifier: Modifier = Modifier) = HubText(text, modifier.padding(horizontal = 16.dp, vertical = 12.dp), 13, color = Hub.muted)

@Composable
internal fun HubInfo(text: String, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Hub.warning.copy(alpha = .15f)).padding(horizontal = 14.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp)
) {
    HubIcon(Icons.Rounded.WarningAmber, Color(0xFFF6D699), 20.dp)
    HubText(text, size = 14, color = Color(0xFFF6D699))
}

@Composable
internal fun HubEmpty(title: String, line: String, button: String? = null, icon: ImageVector? = null, onClick: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 72.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
) {
    HubText(title, size = 18, weight = FontWeight.SemiBold, align = TextAlign.Center)
    HubText(line, Modifier.padding(bottom = 14.dp), color = Hub.muted, align = TextAlign.Center)
    if (button != null) HubButton(button, icon = icon, primary = true, onClick = onClick)
}

// ------------------------------------------------------------------ buttons

@Composable
internal fun HubButton(
    text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, primary: Boolean = false, bad: Boolean = false,
    small: Boolean = false, enabled: Boolean = true, onClick: () -> Unit
) {
    val color = when { primary -> Hub.onAccent; bad -> Hub.bad; else -> Hub.text }
    Row(
        modifier.alpha(if (enabled) 1f else .38f).clip(if (small) CircleShape else RoundedCornerShape(16.dp))
            .background(if (primary) Hub.accent else Hub.text.copy(alpha = .1f))
            .clickable(enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = if (small) 40.dp else 50.dp).padding(horizontal = if (small) 15.dp else 18.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) HubIcon(icon, color, 20.dp)
        HubText(text, size = if (small) 14 else 15, weight = FontWeight.SemiBold, color = color, align = TextAlign.Center, maxLines = 2, lineHeight = 1.2f)
    }
}

@Composable
internal fun HubFloating(text: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) = Row(
    modifier.navigationBarsPadding().padding(16.dp).clip(RoundedCornerShape(18.dp)).background(Hub.accent).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 56.dp).padding(start = 17.dp, end = 22.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
) {
    HubIcon(icon, Hub.onAccent)
    HubText(text, weight = FontWeight.Bold, color = Hub.onAccent)
}

@Composable
internal fun HubChip(text: String, on: Boolean, modifier: Modifier = Modifier, wide: Boolean = true, onClick: () -> Unit) = Box(
    modifier.clip(if (wide) CircleShape else RoundedCornerShape(12.dp)).background(if (on) Hub.text else Hub.card)
        .selectable(on, role = Role.Checkbox, onClick = onClick).heightIn(min = if (wide) 40.dp else 44.dp).padding(horizontal = if (wide) 14.dp else 2.dp),
    contentAlignment = Alignment.Center
) {
    // Seven of the narrow ones share a line, so their words can't grow with the system's text size.
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides if (wide) density else androidx.compose.ui.unit.Density(density.density, 1f)) {
        HubText(text, size = if (wide) 14 else 13, weight = FontWeight.SemiBold, color = if (on) Hub.page else Hub.text, maxLines = 1)
    }
}

/** How many things about [each] dp wide fit side by side, and no fewer than [least]. */
@Composable
internal fun hubAcross(each: Int, least: Int): Int = maxOf(least, androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / each)

/** The height of the picture on top of a page: less on a phone held sideways. */
@Composable
internal fun hubPictureHeight(): Dp = minOf(330, androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 55 / 100).dp

@Composable
internal fun HubSegments(names: List<String>, picked: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) =
    Row(modifier.clip(CircleShape).background(Hub.card).padding(3.dp)) {
        names.forEachIndexed { i, name ->
            val on = i == picked
            Box(
                Modifier.clip(CircleShape).background(if (on) Hub.text else Color.Transparent).selectable(on, role = Role.RadioButton) { onPick(i) }
                    .heightIn(min = 38.dp).padding(horizontal = 13.dp), contentAlignment = Alignment.Center
            ) { HubText(name, size = 13, weight = FontWeight.SemiBold, color = if (on) Hub.page else Hub.muted, maxLines = 1) }
        }
    }

@Composable
internal fun HubSwitch(on: Boolean) {
    val back by animateColorAsState(if (on) Hub.accent else Hub.text.copy(alpha = .26f), label = "switch")
    val at by animateDpAsState(if (on) 21.dp else 3.dp, label = "knob")
    Box(Modifier.size(46.dp, 28.dp).clip(CircleShape).background(back)) {
        Box(Modifier.offset(x = at, y = 3.dp).size(22.dp).clip(CircleShape).background(if (on) Hub.onAccent else Color.White))
    }
}

@Composable
internal fun HubTick(on: Boolean, round: Boolean = false, modifier: Modifier = Modifier) {
    val shape = if (round) CircleShape else RoundedCornerShape(7.dp)
    Box(
        modifier.size(24.dp).clip(shape).then(if (on) Modifier.background(Hub.accent) else Modifier.border(2.dp, Hub.muted, shape)),
        contentAlignment = Alignment.Center
    ) { if (on) HubIcon(Icons.Rounded.Check, Hub.onAccent, 17.dp) }
}

@Composable
internal fun HubStepper(value: Int, range: IntRange, less: String, more: String, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    @Composable fun Step(sign: String, label: String, to: Int) = Box(
        Modifier.size(46.dp).alpha(if (to in range) 1f else .38f).clip(RoundedCornerShape(12.dp)).background(Hub.card)
            .clickable(to in range, onClickLabel = label, role = Role.Button) { onChange(to) }, contentAlignment = Alignment.Center
    ) { HubText(sign, size = 22, weight = FontWeight.SemiBold) }
    Step("\u2212", less, value - 1)
    HubText("$value", Modifier.width(46.dp), 17, FontWeight.Bold, align = TextAlign.Center)
    Step("+", more, value + 1)
}

// ------------------------------------------------------------------ lists

@Composable
internal fun HubGroup(modifier: Modifier = Modifier, inSheet: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().then(if (inSheet) Modifier else Modifier.padding(horizontal = 16.dp)).clip(RoundedCornerShape(16.dp))
        .background(if (inSheet) Hub.text.copy(alpha = .06f) else Hub.raised), content = content
)

@Composable
internal fun HubLine() = Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Hub.line))

@Composable
internal fun HubItem(
    title: String, modifier: Modifier = Modifier, sub: String? = null, icon: ImageVector? = null, lead: (@Composable () -> Unit)? = null,
    value: String? = null, opens: Boolean = false, bad: Boolean = false, enabled: Boolean = true, subColor: Color = Hub.muted,
    /** Says to a screen reader that this is a choice, and whether it is on. */
    on: Boolean? = null, role: Role = Role.Button, end: (@Composable () -> Unit)? = null, onClick: (() -> Unit)?
) = Row(
    modifier.fillMaxWidth()
        .then(
            when {
                onClick == null -> Modifier
                on == null -> Modifier.clickable(enabled = enabled, role = role, onClick = onClick)
                role == Role.RadioButton -> Modifier.selectable(on, enabled = enabled, role = role, onClick = onClick)
                else -> Modifier.toggleable(on, enabled = enabled, role = role) { onClick() }
            }
        ).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 9.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
) {
    if (icon != null) HubIcon(icon, if (bad) Hub.bad else Hub.text)
    lead?.invoke()
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        HubText(title, weight = FontWeight.SemiBold, color = if (bad) Hub.bad else Hub.text)
        if (!sub.isNullOrBlank()) HubText(sub, size = 13, color = subColor)
    }
    if (value != null) HubText(value, size = 14, color = Hub.muted, align = TextAlign.End)
    end?.invoke()
    if (opens) HubIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, Hub.muted, 20.dp)
}

@Composable
internal fun HubSwitchItem(title: String, on: Boolean, sub: String? = null, icon: ImageVector? = null, modifier: Modifier = Modifier, onClick: () -> Unit) =
    HubItem(title, modifier, sub, icon, on = on, role = Role.Switch, end = { HubSwitch(on) }, onClick = onClick)

@Composable
internal fun HubChoice(title: String, on: Boolean, sub: String? = null, lead: (@Composable () -> Unit)? = null, value: String? = null, onClick: () -> Unit) =
    HubItem(title, sub = sub, lead = lead, value = value, on = on, role = Role.RadioButton, end = { HubTick(on, round = true) }, onClick = onClick)

// ------------------------------------------------------------------ typing

@Composable
internal fun HubField(
    label: String, value: String, max: Int, modifier: Modifier = Modifier, hint: String = "", enabled: Boolean = true, wrong: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text, focus: FocusRequester? = null, under: String? = null, onDone: (() -> Unit)? = null, onChange: (String) -> Unit
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (label.isNotEmpty()) HubText(label, size = 13, color = Hub.muted)
    HubBox(value, { onChange(it.replace('\n', ' ').take(max)) }, hint, if (focus != null) Modifier.focusRequester(focus) else Modifier, enabled, wrong, keyboard = keyboard, onDone = onDone)
    if (under != null) HubText(under, size = 13, color = if (wrong) Hub.bad else Hub.muted)
}

@Composable
internal fun HubSearch(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) =
    HubBox(value, onChange, hint, modifier, search = true)

@Composable
private fun HubBox(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, enabled: Boolean = true, wrong: Boolean = false, search: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text, onDone: (() -> Unit)? = null
) {
    val plain = search || keyboard != KeyboardType.Text
    val focus = LocalFocusManager.current
    BasicTextField(
        value, onChange, modifier.fillMaxWidth().alpha(if (enabled) 1f else .5f), enabled = enabled, singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.merge(TextStyle(color = Hub.text, fontSize = 16.sp)), cursorBrush = SolidColor(Hub.accent),
        keyboardOptions = KeyboardOptions(capitalization = if (plain) KeyboardCapitalization.None else KeyboardCapitalization.Sentences, keyboardType = keyboard, imeAction = if (search) ImeAction.Search else ImeAction.Done),
        keyboardActions = KeyboardActions { focus.clearFocus(); onDone?.invoke() },
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        decorationBox = { field ->
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.clip(shape).background(Hub.page).border(1.dp, if (wrong) Hub.bad else Hub.text.copy(alpha = .26f), shape).heightIn(min = 50.dp).padding(start = 14.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                if (search) HubIcon(Icons.Rounded.Search, Hub.muted)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) HubText(hint, size = 16, color = Hub.muted, maxLines = 1)
                    field()
                }
                if (value.isNotEmpty() && enabled) HubIconButton(Icons.Rounded.Close, stringResource(Res.string.hub_clear), tint = Hub.muted) { onChange("") }
            }
        }
    )
}

/** Looks like the search box, and opens the search page. */
@Composable
internal fun HubSearchButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(Hub.raised).border(1.dp, Hub.text.copy(alpha = .2f), shape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 50.dp).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) { HubIcon(Icons.Rounded.Search, Hub.muted); HubText(text, size = 16, color = Hub.muted) }
}

// ------------------------------------------------------------------ pictures

/** The usual artwork for a title, the same source the add-ons' posters come from. */
internal fun artOf(imdb: String, kind: String = "poster") = "https://images.metahub.space/$kind/medium/$imdb/img"

/** A poster, with the title's name in its place until the picture is there. */
@Composable
internal fun HubPoster(url: String?, name: String, modifier: Modifier = Modifier, corner: Dp = 8.dp, ratio: Float? = 2f / 3f, named: Boolean = true) {
    var loaded by remember(url) { mutableStateOf(false) }
    Box(modifier.then(if (ratio != null) Modifier.aspectRatio(ratio) else Modifier).clip(RoundedCornerShape(corner)).background(Hub.card), contentAlignment = Alignment.Center) {
        if (named && !loaded) HubText(name, Modifier.padding(4.dp), 10, color = Hub.muted, align = TextAlign.Center, maxLines = 4, lineHeight = 1.2f)
        if (!url.isNullOrBlank()) AsyncImage(url, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, onSuccess = { loaded = true })
    }
}

/** Up to four titles side by side. */
@Composable
internal fun HubFour(pics: List<Pair<String?, String>>, modifier: Modifier = Modifier) {
    val shown = pics.take(4)
    Row(modifier.fillMaxWidth().aspectRatio(3f).background(Hub.card), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        shown.forEach { (url, name) -> HubPoster(url, name, Modifier.weight(1f).fillMaxSize(), 0.dp, ratio = null) }
    }
}

/** A quiet block that stands where something is still loading. */
@Composable
internal fun HubBone(modifier: Modifier = Modifier) = Box(modifier.clip(RoundedCornerShape(20.dp)).background(Hub.raised))

/** A row that leads somewhere else, like Browse Community. */
@Composable
internal fun HubPromo(title: String, sub: String, icon: ImageVector? = null, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, value: String? = null, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Hub.card).clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
) {
    if (icon != null) HubIcon(icon, Hub.accent)
    lead?.invoke()
    Column(Modifier.weight(1f)) {
        HubText(title, weight = FontWeight.SemiBold)
        HubText(sub, size = 13, color = Hub.muted)
    }
    if (value != null) HubText(value, size = 14, color = Hub.muted) else HubIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, Hub.muted, 20.dp)
}

// ------------------------------------------------------------------ sheets

/** Lets what is in a sheet slide it away before going on. */
internal open class HubSheetScope(private val slideAway: (() -> Unit) -> Unit) {
    fun close(after: () -> Unit) = slideAway(after)
}

/** The same for the buttons under it, which stand in a row. */
internal class HubFooterScope(sheet: HubSheetScope, row: RowScope) : HubSheetScope({ sheet.close(it) }), RowScope by row

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HubSheet(
    title: String, onDismiss: () -> Unit, sub: String? = null, top: (@Composable () -> Unit)? = null, onBack: (() -> Unit)? = null,
    /** False while something is being sent, so it can't be swept away. */
    canClose: Boolean = true,
    /** Stands before the title, like a channel's logo. */
    lead: (@Composable () -> Unit)? = null,
    footer: (@Composable HubFooterScope.() -> Unit)? = null, content: @Composable HubSheetScope.() -> Unit
) {
    val open by androidx.compose.runtime.rememberUpdatedState(canClose)
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { open || it != androidx.compose.material3.SheetValue.Hidden })
    val scope = rememberCoroutineScope()
    val sheet = remember(state) {
        HubSheetScope { after ->
            scope.launch { runCatching { state.hide() } }.invokeOnCompletion { after() }
        }
    }
    NuvioModalBottomSheet(onDismissRequest = { if (open) onDismiss() }, sheetState = state) {
        androidx.activity.compose.BackHandler(onBack != null) { onBack?.invoke() }
        Column(Modifier.fillMaxWidth().imePadding().padding(bottom = 18.dp)) {
            top?.invoke()
            Row(Modifier.fillMaxWidth().padding(start = if (onBack != null) 6.dp else 20.dp, end = 20.dp, top = 2.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) HubBack(onBack)
                if (lead != null) Box(Modifier.padding(end = 12.dp)) { lead() }
                Column(Modifier.weight(1f)) {
                    HubText(title, Modifier.semantics { heading() }, 20, FontWeight.Bold, lineHeight = 1.2f)
                    if (sub != null) HubText(sub, Modifier.padding(top = 5.dp), 14, color = Hub.muted)
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { sheet.content() }
            if (footer != null) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { footer(HubFooterScope(sheet, this)) }
        }
    }
}

/** "Leave without saving?" and other questions with a safe answer first. */
@Composable
internal fun HubAsk(title: String, line: String, keep: String, drop: String, onDismiss: () -> Unit, onDrop: () -> Unit) = HubSheet(title, onDismiss, line) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HubButton(keep, Modifier.weight(1f), primary = true) { close(onDismiss) }
        HubButton(drop, Modifier.weight(1f), bad = true) { close(onDrop) }
    }
}

/** True when the system asks for no movement. */
@Composable
internal fun rememberStill(): Boolean {
    val context = LocalContext.current
    return remember { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}
