package com.nuvio.app.features.discord

import android.content.Context
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.cloud.CloudLibraryContentType
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.party.partyInviteLink
import com.nuvio.app.features.player.FloatingVideo
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.AppIconRepository
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.parental.ParentalControls
import com.nuvio.app.livetv.ui.LiveTvWindow
import com.nuvio.app.music.MusicPlayer
import com.nuvio.app.music.withoutChannelHandles
import com.nuvio.app.roads.FranchiseRepository
import com.nuvio.app.roads.FranchiseStop
import com.nuvio.app.youtube.OneTubeAbout
import com.nuvio.app.youtube.OneTubeWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.discord_button_get
import nuvio.composeapp.generated.resources.discord_button_party
import nuvio.composeapp.generated.resources.discord_button_youtube
import nuvio.composeapp.generated.resources.discord_browsing
import nuvio.composeapp.generated.resources.discord_road
import nuvio.composeapp.generated.resources.discord_rpc_button_imdb
import nuvio.composeapp.generated.resources.discord_rpc_presence_live
import nuvio.composeapp.generated.resources.discord_rpc_presence_paused
import nuvio.composeapp.generated.resources.discord_test_sub
import org.jetbrains.compose.resources.getString
import org.json.JSONObject

/** Shows on Discord what this profile is playing. Does nothing at all until a profile has connected. */
@OptIn(ExperimentalCoroutinesApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class DiscordPresence private constructor(private val context: Context) : DiscordDoor {
    private val _state = MutableStateFlow(DiscordState())
    override val state: StateFlow<DiscordState> = _state.asStateFlow()

    /** The connection's own thread; what is playing is read on the main one. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val api by lazy { DiscordApi() }
    private var store: DiscordStore? = null
    private var inside = false
    @Volatile private var visible = false
    private var line: DiscordLine? = null
    private var work: Job? = null
    private var signIn: Job? = null
    private var retryAt = 0L
    private var tries = 0
    private var shown: DiscordItem? = null
    private var shownParty: String? = null
    private var dirty = false
    private var testUntil = 0L

    private fun start() {
        // The sign-in of the version before this one used the account itself. It isn't kept.
        scope.launch { context.deleteSharedPreferences("nuvio_discord_rpc") }
        scope.launch { ProfileRepository.state.map { it.activeProfile?.profileIndex ?: 0 }.distinctUntilChanged().collect { if (it > 0) open(it) } }
        scope.launch(Dispatchers.Main) { AppForegroundMonitor.events().collect { visible = it == AppVisibility.Foreground } }
        DiscordSync.start(
            read = { id -> DiscordStore(context, id).choices },
            write = { id, c -> DiscordStore(context, id).choices = c; scope.launch { took(id) } },
        )
    }

    private fun open(id: Int) {
        signIn?.cancel()
        hangUp()
        val s = DiscordStore(context, id)
        store = s
        tries = 0
        retryAt = 0
        testUntil = 0
        _state.value = DiscordState(s.token.isNotEmpty(), s.name, s.choices)
        follow()
    }

    /** Choices that came from another device. */
    private fun took(id: Int) {
        val s = store ?: return
        if (ProfileRepository.activeProfileId == id) { _state.update { it.copy(choices = s.choices) }; dirty = true }
    }

    override fun inside(value: Boolean) { scope.launch { inside = value; follow() } }

    override fun choose(change: (DiscordChoices) -> DiscordChoices) {
        _state.update { it.copy(choices = change(it.choices).copy(changed = System.currentTimeMillis())) }
        val now = _state.value.choices
        scope.launch { store?.choices = now; dirty = true; DiscordSync.changed() }
    }

    override fun removeProfile(profile: Int) { scope.launch { DiscordStore.removeProfile(context, profile) } }

    override fun clock(ms: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(ms))

    override fun test() {
        scope.launch {
            testUntil = System.currentTimeMillis() + TEST_MS
            _state.update { it.copy(testing = true) }
        }
    }

    // ------------------------------------------------------------------ connecting

    override fun connect() {
        scope.launch {
            signIn?.cancel()
            val mine = store ?: return@launch
            signIn = scope.launch {
                _state.update { it.copy(asking = true, failed = false, code = null) }
                val code = api.code()
                _state.update { it.copy(code = code, failed = code == null) }
                if (code == null) return@launch
                val tokens = api.approved(code)
                if (tokens == null) { _state.update { it.copy(code = null, failed = true) }; return@launch }
                if (mine !== store) { api.signOut(tokens.token); return@launch }
                mine.signedIn(tokens)
                tries = 0
                retryAt = 0
                _state.update { it.copy(connected = true, asking = false, code = null) }
                follow()
            }
        }
    }

    override fun stopConnecting() {
        scope.launch { signIn?.cancel(); _state.update { it.copy(asking = false, code = null, failed = false) } }
    }

    override fun disconnect() {
        scope.launch {
            val s = store ?: return@launch
            val token = s.token
            hangUp()
            s.signedOut()
            testUntil = 0
            _state.update { it.copy(connected = false, name = "", testing = false) }
            follow()
            if (token.isNotEmpty()) api.signOut(token)
        }
    }

    // ------------------------------------------------------------------ showing

    private fun follow() {
        val want = inside && _state.value.connected
        if (want && work?.isActive != true) work = scope.launch { watch() }
        else if (!want) { work?.cancel(); work = null; hangUp() }
    }

    private fun hangUp() {
        line?.close()
        line = null
        shown = null
    }

    private suspend fun watch() {
        var seen: DiscordItem? = null
        var seenAt = 0L
        var movedAt = System.currentTimeMillis()
        while (scope.isActive) {
            val t = System.currentTimeMillis()
            val c = _state.value.choices
            val testing = t < testUntil
            if (!testing && _state.value.testing) _state.update { it.copy(testing = false) }
            val now = if (testing) test(t) else runCatching { playing(t) ?: browsing() }.getOrNull()
                ?.takeIf { c.shows(it.kind, t) && !c.hides(it.id, it.title) && !PlayerSettingsRepository.uiState.value.privateViewingEnabled }
            if (now?.kind != seen?.kind || now?.title != seen?.title) { seenAt = t; movedAt = t }
            // Paused and left: nobody is watching any more.
            val left = now?.paused == true && seen?.paused == true && t - movedAt > LEFT_MS
            if (now?.paused != true) movedAt = t
            seen = now
            val item = now?.takeIf { !left && !(it.paused && c.hidePaused) }
            if (item != null) goneAt = t
            // A line is opened for something to show, and once after connecting, for the name.
            if (line == null && t >= retryAt && (item != null || _state.value.name.isEmpty())) dial()
            val l = line
            if (l?.ready == true) {
                // Channels flipped past are not announced one by one.
                if (item != null && (testing || t - seenAt >= SETTLED_MS) && (dirty || party() != shownParty || !item.sameAs(shown))) show(l, item)
                else if (item == null && shown != null) { l.show(null, c.status); shown = null }
                else if (item == null && t - goneAt > QUIET_MS) hangUp()
            }
            // Nothing to do while the phone is in a pocket and nothing plays.
            delay(if (now == null && line == null && !visible) IDLE_MS else EVERY_MS)
        }
    }
    private var goneAt = 0L

    private fun party(): String? = PartyRepository.state.value.party?.let { partyInviteLink(it.code) }

    private suspend fun show(l: DiscordLine, item: DiscordItem) {
        dirty = false
        val c = _state.value.choices
        val token = store?.token.orEmpty()
        val picture = if (c.picture) item.picture?.let { api.picture(it, token) } else null
        AppIconRepository.ensureLoaded()
        val party = party()
        val words = DiscordWords(
            getString(Res.string.discord_rpc_presence_paused), getString(Res.string.discord_rpc_presence_live), getString(Res.string.discord_button_get),
            getString(Res.string.discord_rpc_button_imdb), getString(Res.string.discord_button_youtube), getString(Res.string.discord_button_party),
        )
        if (line !== l) return
        l.show(JSONObject(DiscordCard.activity(item, c, picture, DiscordCard.logo(c.logo, AppIconRepository.state.value.selected), party, words).toString()), c.status)
        shown = item
        shownParty = party
    }

    private suspend fun dial() {
        val s = store ?: return
        if (s.until - System.currentTimeMillis() < RENEW_MS && !renew(s)) return
        if (s !== store) return
        goneAt = System.currentTimeMillis()
        line = DiscordLine(api.http, s.token, scope, onReady = { name ->
            tries = 0
            shown = null
            if (s === store && name.isNotEmpty() && name != s.name) { s.name = name; _state.update { it.copy(name = name) } }
        }, onEnd = { code ->
            line = null
            shown = null
            backOff()
            // Discord no longer takes the sign-in: once more with a new one, or it has to be connected again.
            if (code == 4004) scope.launch { renew(s) }
        })
    }

    private fun backOff() { tries++; retryAt = System.currentTimeMillis() + (5_000L shl tries.coerceAtMost(6)) }

    private suspend fun renew(s: DiscordStore): Boolean {
        when (val r = api.renew(s.refresh)) {
            is DiscordRenewal.Done -> { if (s === store) s.signedIn(r.tokens); return s === store }
            DiscordRenewal.Refused -> { s.signedOut(); if (s === store) { _state.update { it.copy(connected = false, name = "") }; follow() } }
            DiscordRenewal.Later -> backOff()
        }
        return false
    }

    // ------------------------------------------------------------------ what is playing

    private class Small(val kind: DiscordItem.Kind, val title: String, val channel: String?, val tube: String?, val position: Long, val length: Long, val paused: Boolean)

    private suspend fun playing(now: Long): DiscordItem? {
        val (video, small) = withContext(Dispatchers.Main) { DiscordHost.video?.invoke() to small() }
        // A paused small window doesn't hide the song that is heard.
        return video?.let { video(it, now) } ?: small?.takeIf { !it.paused }?.let { small(it, now) } ?: song(now) ?: small?.let { small(it, now) }
    }

    /** The app is open on this phone and nothing plays. */
    private suspend fun browsing(): DiscordItem? = if (visible) DiscordItem(DiscordItem.Kind.BROWSING, getString(Res.string.discord_browsing)) else null

    private suspend fun test(now: Long) = DiscordItem(
        DiscordItem.Kind.TITLE, "Heat", getString(Res.string.discord_test_sub), picture = DiscordCard.posterOf("tt0113277"),
        start = testUntil - TEST_MS - 71 * 60_000L, end = testUntil - TEST_MS + 99 * 60_000L, about = "https://www.imdb.com/title/tt0113277/", id = "tt0113277",
    ).takeIf { now < testUntil }

    private suspend fun video(v: DiscordVideo, now: Long): DiscordItem? {
        val start = now - v.positionMs.coerceAtLeast(0L)
        val end = if (v.durationMs > 0) start + v.durationMs else 0L
        val paused = !v.playing && !v.loading
        v.contentId?.takeIf { it.startsWith("youtube:") }?.let { return tube(it.removePrefix("youtube:"), v.title, start, end, paused) }
        if (v.channel != null) {
            val key = v.channel.removePrefix("ts:")
            val known = LiveTv.peek()?.repository?.channels?.value?.any { it.key == key } == true
            if (known) return channel(key, now, paused)
            // Not a channel: a title of the provider's own list. Anything else stays unsaid.
            if (v.durationMs <= 0) return null
        }
        // Files of one's own, without a place in any list, stay one's own.
        if (v.contentId.isNullOrBlank() || v.type == CloudLibraryContentType || v.title.isBlank() || ParentalControls.isAdult(v.title)) return null
        val code = if (v.season != null && v.episode != null) "S${v.season} E${v.episode}" else null
        val imdb = DiscordCard.imdb(v.contentId)
        val meta = v.type?.let { MetaDetailsRepository.peek(it, v.contentId) }
        val about = listOfNotNull(meta?.releaseInfo?.take(4)?.takeIf { it.isNotBlank() }, meta?.genres?.take(2)?.joinToString(", ")?.takeIf { it.isNotBlank() })
        return DiscordItem(
            DiscordItem.Kind.TITLE, v.title, about.joinToString(" · "), code, v.episodeName?.takeIf { it != v.title },
            DiscordCard.posterOf(v.contentId) ?: v.pictures.firstNotNullOfOrNull(DiscordCard::publicPicture), start, end, paused, v.contentId,
            imdb?.let { "https://www.imdb.com/title/$it/" }, road(v.contentId, v.season, v.episode),
        )
    }

    private fun tube(id: String, title: String, start: Long, end: Long, paused: Boolean): DiscordItem? = title.takeIf { it.isNotBlank() }?.let {
        DiscordItem(
            DiscordItem.Kind.TUBE, it, OneTubeAbout.author(id), picture = "https://i.ytimg.com/vi/$id/hqdefault.jpg", start = start, end = end, paused = paused,
            id = "youtube:$id", about = "https://www.youtube.com/watch?v=$id",
        )
    }

    /** What plays on a page or in the small window. On the main thread. */
    private fun small(): Small? {
        val s = FloatingVideo.source ?: return null
        val p = s.player ?: return null
        val length = s.place?.second ?: 0L
        return when (s) {
            is LiveTvWindow -> Small(DiscordItem.Kind.LIVE, s.title, s.channel?.key ?: s.request?.channelKey, null, p.currentPosition, 0L, s.paused)
            is OneTubeWindow -> s.holder.loadedVideoId?.let { Small(DiscordItem.Kind.TUBE, s.title, null, it, p.currentPosition, length, !p.playWhenReady) }
            else -> null
        }
    }

    private suspend fun small(s: Small, now: Long): DiscordItem? = when {
        s.tube != null -> (now - s.position).let { start -> tube(s.tube, s.title, start, if (s.length > 0) start + s.length else 0L, s.paused) }
        s.channel != null -> channel(s.channel.removePrefix("ts:"), now, s.paused)
        else -> null
    }

    private suspend fun channel(key: String, now: Long, paused: Boolean): DiscordItem? {
        val live = LiveTv.peek() ?: return null
        val ch = live.repository.channels.value.firstOrNull { it.key == key } ?: return null
        if (ParentalControls.isAdult(ch.group) || ParentalControls.isAdult(ch.name)) return null
        // Behind a PIN on this phone, so not for friends either, also while it is open.
        if (ch.groupId in live.prefs.userState.first().lockedGroups) return null
        val show = nowOn(live, key, now)
        return DiscordItem(
            DiscordItem.Kind.LIVE, ch.name, show?.title.orEmpty(), picture = DiscordCard.publicPicture(show?.icon) ?: DiscordCard.publicPicture(ch.logo),
            start = show?.startMs ?: 0L, end = show?.stopMs ?: 0L, paused = paused, id = "livetv:$key",
        )
    }

    private var guide: Triple<String, EpgProgram?, Long>? = null
    private suspend fun nowOn(live: LiveTv, key: String, now: Long): EpgProgram? {
        guide?.takeIf { it.first == key && now - it.third < 60_000 && (it.second?.stopMs ?: Long.MAX_VALUE) > now }?.let { return it.second }
        val found = live.sports.nowOn(listOf(key))[key]
        guide = Triple(key, found, now)
        return found
    }

    private fun song(now: Long): DiscordItem? {
        val s = MusicPlayer.state.value
        val song = s.song?.takeIf { it.title.isNotBlank() } ?: return null
        val start = now - MusicPlayer.livePositionMs()
        return DiscordItem(
            DiscordItem.Kind.MUSIC, song.title, listOfNotNull(song.artist.withoutChannelHandles().takeIf { it.isNotBlank() }, song.albumName?.takeIf { it.isNotBlank() }).joinToString(" · "),
            picture = DiscordCard.publicPicture(song.thumbnailUrl) ?: song.videoId.takeIf { it.length == 11 }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
            start = start, end = if (s.durationMs > 0) start + s.durationMs else 0L, paused = !s.isPlaying && !s.isBuffering, id = "song:${song.videoId}",
        )
    }

    private var roadFor: Pair<String, String?>? = null

    /** "Marvel · 14 of 62" when this title is on a road map that is under way. Looked up once for each title. */
    private suspend fun road(id: String, season: Int?, episode: Int?): String? {
        if (!_state.value.choices.road) return null
        val key = "$id|$season|$episode"
        roadFor?.takeIf { it.first == key }?.let { return it.second }
        val covers = withTimeoutOrNull(10_000) { FranchiseRepository.get(context).covers.first { it != null } } ?: return null
        val own = DiscordChoices.key(id)
        val found = covers.filter { it.underWay || it.stops.any { s -> s.isWatched } }.firstNotNullOfOrNull { c ->
            val at = c.stops.indexOfFirst { it.covers(own, season, episode) }
            if (at < 0) null else getString(Res.string.discord_road, c.pack.shortName.ifBlank { c.pack.name }, at + 1, c.stops.size)
        }
        roadFor = key to found
        return found
    }

    private fun FranchiseStop.covers(id: String, season: Int?, episode: Int?): Boolean = id in node.ids &&
        (season == null || node.seasons.isEmpty() || season in node.seasons) &&
        (episode == null || node.episodeFrom == null || episode >= node.episodeFrom && episode <= (node.episodeTo ?: Int.MAX_VALUE))

    companion object {
        private const val EVERY_MS = 4_000L
        private const val IDLE_MS = 30_000L
        private const val SETTLED_MS = 7_000L
        private const val QUIET_MS = 60_000L
        private const val LEFT_MS = 15 * 60_000L
        private const val TEST_MS = 60_000L
        private const val RENEW_MS = 24 * 60 * 60_000L

        fun install(context: Context) {
            if (DiscordHost.door != null) return
            DiscordHost.door = DiscordPresence(context.applicationContext).also { it.start() }
        }
    }
}
