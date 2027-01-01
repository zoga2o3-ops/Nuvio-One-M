package com.nuvio.app.features.kids

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What a kids profile asks a grown-up, over whatever page is open. Drawn by [KidsGateHost]. */
object KidsGate {
    internal sealed interface Ask
    internal data class Pin(val title: StringResource, val profile: Int, val then: () -> Unit) : Ask
    /** The profile button inside a kids profile. */
    internal data class Me(val name: String, val onSwitch: () -> Unit, val onSettings: () -> Unit) : Ask
    internal data class NewPin(val then: (String) -> Unit) : Ask
    /** How much time a parent adds. */
    internal data class More(val profile: Int) : Ask

    private val _ask = MutableStateFlow<Ask?>(null)
    internal val ask: StateFlow<Ask?> = _ask.asStateFlow()

    fun pin(title: StringResource, profile: Int = KidsProfiles.id, then: () -> Unit) { _ask.value = Pin(title, profile, then) }

    fun addTime(profile: Int) = pin(Res.string.kids_add, profile) { _ask.value = More(profile) }

    fun newPin(then: (String) -> Unit) { _ask.value = NewPin(then) }

    /** Runs [then] now, or after the PIN when that would leave the kids profile in use for profile [to] (null: any). */
    fun leave(to: Int?, then: () -> Unit) {
        if (KidsProfiles.mayLeave(to)) then()
        else pin(Res.string.kids_pin_leave) {
            KidsProfiles.leave()
            then()
        }
    }

    fun me(name: String, onSwitch: () -> Unit, onSettings: () -> Unit) {
        _ask.value = Me(
            name,
            onSwitch = { leave(null, onSwitch) },
            onSettings = {
                pin(Res.string.kids_pin_settings) {
                    KidsProfiles.parent(true)
                    onSettings()
                }
            },
        )
    }

    fun close() { _ask.value = null }
}

@Composable
fun KidsGateHost() {
    val ask by KidsGate.ask.collectAsStateWithLifecycle()
    when (val a = ask) {
        null -> Unit
        is KidsGate.Pin -> KidsPinDialog(a)
        is KidsGate.NewPin -> KidsNewPinDialog(a)
        is KidsGate.More -> KidsAddSheet(a.profile)
        is KidsGate.Me -> DialogSurface(onDismissRequest = KidsGate::close) {
            KidsSheetText(a.name, stringResource(Res.string.kids_me_note))
            KidsButton(stringResource(Res.string.kids_me_switch), main = true) { KidsGate.close(); a.onSwitch() }
            KidsButton(stringResource(Res.string.kids_me_settings)) { KidsGate.close(); a.onSettings() }
            KidsButton(stringResource(Res.string.kids_ask_back), quiet = true, onClick = KidsGate::close)
        }
    }
    KidsSetupHost()
}

@Composable
private fun KidsPinDialog(ask: KidsGate.Pin) {
    var pin by remember(ask) { mutableStateOf("") }
    var wrong by remember(ask) { mutableStateOf(false) }
    var code by remember(ask) { mutableStateOf(false) }
    var wait by remember(ask) { mutableIntStateOf(KidsProfiles.waitSeconds(ask.profile)) }
    LaunchedEffect(ask, wait > 0) {
        while (wait > 0) {
            delay(500)
            wait = KidsProfiles.waitSeconds(ask.profile)
        }
    }
    fun enter(text: String) {
        if (KidsProfiles.check(ask.profile, text)) {
            KidsGate.close()
            ask.then()
        } else {
            wrong = true
            pin = ""
            wait = KidsProfiles.waitSeconds(ask.profile)
        }
    }
    DialogSurface(onDismissRequest = KidsGate::close) {
        val note = when {
            wait > 0 -> pluralStringResource(Res.plurals.kids_pin_wait, wait, wait)
            wrong -> stringResource(Res.string.kids_pin_wrong)
            code -> stringResource(Res.string.kids_recovery_enter)
            else -> stringResource(Res.string.kids_pin_new_note)
        }
        KidsSheetText(stringResource(ask.title), note, alarm = wrong || wait > 0)
        if (code) {
            KidsCodeField(pin, enabled = wait == 0) { typed ->
                pin = typed
                wrong = false
                if (typed.length == 12) enter(typed)
            }
            KidsButton(stringResource(Res.string.kids_cancel), quiet = true, onClick = KidsGate::close)
        } else {
            KidsKeypad(pin.length, enabled = wait == 0, onErase = { pin = pin.dropLast(1) }, onCancel = KidsGate::close) { digit ->
                wrong = false
                pin += digit
                if (pin.length == 4) enter(pin)
            }
            KidsButton(stringResource(Res.string.kids_recovery_use), quiet = true) {
                pin = ""
                wrong = false
                code = true
            }
        }
    }
}

@Composable
private fun KidsNewPinDialog(ask: KidsGate.NewPin) {
    var first by remember(ask) { mutableStateOf<String?>(null) }
    var pin by remember(ask) { mutableStateOf("") }
    var differs by remember(ask) { mutableStateOf(false) }
    DialogSurface(onDismissRequest = KidsGate::close) {
        KidsSheetText(
            stringResource(if (first == null) Res.string.kids_pin_new else Res.string.kids_pin_again),
            stringResource(if (differs) Res.string.kids_pin_differs else Res.string.kids_pin_new_note),
            alarm = differs,
        )
        KidsKeypad(pin.length, enabled = true, onErase = { pin = pin.dropLast(1) }, onCancel = KidsGate::close) { digit ->
            pin += digit
            differs = false
            if (pin.length < 4) return@KidsKeypad
            val typed = pin
            pin = ""
            when (first) {
                null -> first = typed
                typed -> {
                    KidsGate.close()
                    ask.then(typed)
                }
                else -> {
                    first = null
                    differs = true
                }
            }
        }
    }
}

@Composable
internal fun KidsSheetText(title: String, note: String, alarm: Boolean = false) {
    val colors = MaterialTheme.nuvio.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, textAlign = TextAlign.Center)
        Text(note, style = MaterialTheme.typography.bodyMedium, color = if (alarm) colors.danger else colors.textSecondary, textAlign = TextAlign.Center)
    }
}

@Composable
private fun KidsCodeField(value: String, enabled: Boolean, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = { t -> onChange(t.filter(Char::isDigit).take(12)) },
    enabled = enabled,
    singleLine = true,
    textStyle = MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center, letterSpacing = 2.sp),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun KidsKeypad(entered: Int, enabled: Boolean, onErase: () -> Unit, onCancel: () -> Unit, onDigit: (Char) -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.padding(vertical = 8.dp).semantics { contentDescription = "$entered / 4" }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(4) { i ->
                Box(
                    Modifier.size(15.dp).clip(CircleShape)
                        .then(if (i < entered) Modifier.background(colors.textPrimary) else Modifier.border(2.dp, colors.textMuted, CircleShape)),
                )
            }
        }
        listOf("123", "456", "789", "c0e").forEach { line ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                line.forEach { key ->
                    val word = when (key) {
                        'c' -> stringResource(Res.string.kids_cancel)
                        'e' -> stringResource(Res.string.kids_erase)
                        else -> null
                    }
                    Box(
                        Modifier.weight(1f).height(56.dp).clip(CircleShape)
                            .background(if (word == null) colors.surfaceCard else Color.Transparent)
                            .clickable(enabled = enabled || key == 'c', role = Role.Button) {
                                when (key) {
                                    'c' -> onCancel()
                                    'e' -> onErase()
                                    else -> onDigit(key)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            word ?: "$key",
                            style = if (word == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                            color = if (enabled || key == 'c') colors.textPrimary else colors.textDisabled,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun KidsButton(text: String, main: Boolean = false, quiet: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Box(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(26.dp))
            .background(if (main) colors.accent else if (quiet) Color.Transparent else colors.surfaceCard)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = if (main) colors.onAccent else colors.textPrimary, textAlign = TextAlign.Center)
    }
}

/** The "KIDS" mark on a profile picture. */
@Composable
fun KidsBadge(modifier: Modifier = Modifier) = Text(
    stringResource(Res.string.kids_badge),
    modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFFFFCF4A)).padding(horizontal = 7.dp, vertical = 1.dp),
    color = Color(0xFF201700), fontSize = 10.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp, maxLines = 1,
)

/** A page with nothing for the child. */
@Composable
fun KidsNothing(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val colors = MaterialTheme.nuvio.colors
    Column(
        modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, textAlign = TextAlign.Center)
        Text(stringResource(Res.string.kids_off_text), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, textAlign = TextAlign.Center)
        if (onBack != null) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.widthIn(max = 260.dp)) { KidsButton(stringResource(Res.string.kids_ask_back), onClick = onBack) }
        }
    }
}

/** Asks a parent about one title, in place of its page. */
@Composable
internal fun KidsAskPage(name: String, title: KidsTitle, onBack: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    var found by remember(title) { mutableStateOf<KidsRatings.Found?>(null) }
    LaunchedEffect(title) { found = KidsRatings.find(title.id, title.type) }
    val shown = name.ifBlank { stringResource(Res.string.kids_ask_this_title) }
    val note = found.let { f ->
        when {
            f == null -> stringResource(Res.string.kids_loading)
            f.failed -> stringResource(Res.string.kids_ask_unknown, shown)
            f.rating == null -> stringResource(Res.string.kids_ask_unrated, shown)
            else -> stringResource(Res.string.kids_ask_rated, shown, f.rating)
        }
    }
    val ids = found?.ids ?: KidsRatings.aliases(title.id, title.type)
    Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(colors.surfaceSheet)
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            KidsSheetText(stringResource(Res.string.kids_ask_title), note)
            KidsButton(stringResource(Res.string.kids_ask_once), main = true) {
                KidsGate.pin(Res.string.kids_pin_enter) { KidsProfiles.allowOnce(ids) }
            }
            KidsButton(stringResource(Res.string.kids_ask_always)) {
                KidsGate.pin(Res.string.kids_pin_enter) {
                    KidsProfiles.change(KidsProfiles.id) { r -> r.copy(titles = r.titles + (shown to r.titles[shown].orEmpty() + ids)) }
                }
            }
            KidsButton(stringResource(Res.string.kids_ask_back), quiet = true, onClick = onBack)
            Text(stringResource(Res.string.kids_ask_note), Modifier.fillMaxWidth().padding(bottom = 16.dp), style = MaterialTheme.typography.bodySmall, color = colors.textMuted, textAlign = TextAlign.Center)
        }
    }
}
