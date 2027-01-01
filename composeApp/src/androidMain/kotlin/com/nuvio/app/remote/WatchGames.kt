package com.nuvio.app.remote

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.android.gms.wearable.Wearable
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.sports.GameState
import com.nuvio.app.livetv.sports.MomentKind
import com.nuvio.app.livetv.sports.Sport
import com.nuvio.app.livetv.sports.SportsCatalog
import com.nuvio.app.livetv.sports.SportsEvent
import com.nuvio.app.livetv.sports.SportsFollows
import com.nuvio.app.livetv.sports.SportsRepository
import com.nuvio.one.link.*
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.watch_channel
import nuvio.composeapp.generated.resources.watch_following
import nuvio.composeapp.generated.resources.watch_sending
import org.jetbrains.compose.resources.getString

/** A score or the end of a game, worked out from how it was before. */
internal data class Scored(val event: SportsEvent, val kind: String, val home: Boolean?)

private val FEW_SCORES = setOf(Sport.FOOTBALL, Sport.HOCKEY, Sport.AMERICAN_FOOTBALL, Sport.BASEBALL, Sport.RUGBY, Sport.LACROSSE)

/** What a watch should hear about: a followed team that scored, any score in a chosen game, and the end of either. */
internal fun whatScored(before: Map<String, SportsEvent>, now: List<SportsEvent>, f: SportsFollows): List<Scored> = buildList {
    for (ev in now) {
        val was = before[ev.id] ?: continue
        if (was === ev || !ev.hasScore) continue
        val chosen = f.alertGames.any { it.eventId == ev.id }
        fun mine(id: String) = ev.leagueId in f.leagues || f.followsTeam(ev.leagueId, id)
        if (ev.state == GameState.POST && was.state == GameState.LIVE) {
            if (chosen || ev.sides.any { mine(it.team.id) }) add(Scored(ev, "final", (ev.sides.firstOrNull { mine(it.team.id) } ?: ev.sides.first()).home))
            continue
        }
        // In a sport such as basketball that would be every few seconds.
        if (ev.state != GameState.LIVE || !was.hasScore || SportsCatalog.league(ev.leagueId)?.sport !in FEW_SCORES) continue
        for (s in ev.sides) {
            if (!chosen && !mine(s.team.id)) continue
            val old = was.sides.firstOrNull { it.team.id == s.team.id }?.score?.toDoubleOrNull() ?: continue
            if ((s.score?.toDoubleOrNull() ?: continue) > old) add(Scored(ev, "goal", s.home))
        }
    }
}

/**
 * The watch's games. Scores come from this phone, so they work without a TV. While a game somebody follows is on,
 * the phone keeps looking by itself and tells the watch; before that an alarm waits for the start.
 */
internal class WatchGames private constructor(private val app: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs = app.getSharedPreferences("watch_games", Context.MODE_PRIVATE)
    private val live by lazy { LiveTv.get(app) }
    private val repo: SportsRepository get() = live.sports
    private val games by lazy { GamesForWatch(repo) }
    private val ear by lazy { WatchEar(app, { id, how -> tell(Listening(id, how)) }, { WatchKeep.want(app, "listen", it) }) }

    private var node: String
        get() = prefs.getString("node", "").orEmpty()
        set(v) = prefs.edit().putString("node", v).apply()
    private var alerts: Boolean
        get() = prefs.getBoolean("alerts", false)
        set(v) = prefs.edit().putBoolean("alerts", v).apply()

    private var lease: Job? = null
    /** Scores stay fresh for as long as the watch keeps asking. */
    private fun looking() {
        val had = lease?.isActive == true
        lease?.cancel()
        if (!had) repo.setViewing(true)
        lease = scope.launch { delay(45_000); repo.setViewing(false); lease = null }
    }
    private fun channel(ev: SportsEvent) = if (ev.state == GameState.POST) "" else repo.bestChannel(ev.id)?.channel?.name.orEmpty()

    fun from(source: String, m: Msg) {
        if (node != source) node = source
        scope.launch {
            when (m) {
                is GetGames -> {
                    if (alerts != m.alerts) alerts = m.alerts
                    looking()
                    if (repo.events.value.isEmpty()) {
                        // It is still looking: said at once, or the watch would try the TV.
                        tell(Sports(part = true))
                        withTimeoutOrNull(20_000) { repo.events.first { it.isNotEmpty() } }
                    }
                    tell(Sports(withContext(Dispatchers.Default) { games.list(::channel) }))
                    plan()
                }
                is GetGame -> event(m.id)?.let { ev -> looking(); tell(GameInfo(m.id, loading = true)); tell(withContext(Dispatchers.Default) { games.info(ev) }) }
                is GameDo -> event(m.id)?.let { games.change(it, m.act); delay(300); plan() }
                is Art -> tell(Picture(m.id, m.px, crest(m.id, m.px.coerceIn(32, 160))))
                is Listen -> if (!m.on) ear.stop(m.id) else event(m.id).let { ev -> if (ev == null) tell(Listening(m.id, "none")) else ear.play(node, m.id) { repo.matches.value[m.id].orEmpty().map { it.channel }.let { l -> val best = repo.bestChannel(m.id)?.channel; listOfNotNull(best) + l.filter { it.key != best?.key } } } }
                else -> Unit
            }
        }
    }
    private suspend fun event(id: String): SportsEvent? {
        fun now() = repo.events.value.firstOrNull { it.id == id } ?: repo.known.value.firstOrNull { it.id == id }
        return now() ?: withTimeoutOrNull(15_000) { repo.events.first { l -> l.any { it.id == id } }; now() }
    }
    private fun tell(m: Msg) {
        val n = node.ifEmpty { return }
        Wearable.getMessageClient(app).sendMessage(n, SPORTS_PATH, Wire.write(m).encodeToByteArray())
    }
    private suspend fun crest(id: String, px: Int): String = withContext(Dispatchers.IO) {
        val url = games.crest(id) ?: return@withContext ""
        val got = SingletonImageLoader.get(app).execute(ImageRequest.Builder(app).data(url).size(px).allowHardware(false).build()) as? SuccessResult ?: return@withContext ""
        crestPng(got.image.toBitmap(), px).takeIf { it.size < 60 * 1024 }?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }.orEmpty()
    }

    // ---------------------------------------------------------------- with the watch app closed

    private var work: Job? = null

    /** Follows the games that are on. Before one starts, an alarm does the waiting. */
    fun plan() {
        val on = alerts && node.isNotEmpty()
        val now = System.currentTimeMillis()
        val own = if (!on) emptyList() else repo.events.value.filter { games.tracked(it) && it.hasTime }
        if (own.any(::isOn)) { if (work?.isActive != true) work = scope.launch { follow() } }
        else {
            work?.cancel(); work = null
            WatchKeep.want(app, "games", false)
        }
        // Looked at again now and then too: games move, and teams get followed on another device.
        val next = own.filter { it.state == GameState.PRE && it.startMs > now }.minOfOrNull { it.startMs - 60_000 } ?: Long.MAX_VALUE
        alarm(if (!on) null else minOf(next.coerceAtLeast(now + 60_000), now + AGAIN_MS))
    }
    private fun isOn(ev: SportsEvent) = ev.state == GameState.LIVE || ev.state == GameState.PRE && System.currentTimeMillis() - ev.startMs in -2 * 60_000L..LATE_MS

    private suspend fun follow() {
        WatchKeep.want(app, "games", true)
        repo.setViewing(true)
        try {
            var before = emptyMap<String, SportsEvent>()
            var sent = emptyMap<String, Game>()
            var away = 0
            while (true) {
                val f = repo.follows.value
                val list = repo.events.value.filter { games.tracked(it, f) }
                val known = before
                before = list.associateBy { it.id }
                // A game that just ended is still told about.
                val shown = list.filter { isOn(it) || known[it.id]?.let(::isOn) == true }.associate { it.id to games.game(it, channel(it)) }
                val new = shown.values.filter { sent[it.id] != it }
                if (new.isNotEmpty()) tell(Sports(new, part = true))
                sent = sent + shown
                for (s in whatScored(known, list, f)) scope.launch { news(s) }
                if (list.none(::isOn)) break
                away = if (near()) 0 else away + 1
                if (away > AWAY) break
                withTimeoutOrNull(60_000) { repo.events.first { l -> l.any { before[it.id].let { b -> b != null && b !== it } } } }
                delay(1_000)
            }
        } finally {
            repo.setViewing(false)
            work = null
            WatchKeep.want(app, "games", false)
        }
        // What starts next. Not when the watch went out of reach: the alarm looks again.
        scope.launch { delay(500); if (near()) plan() else alarm(System.currentTimeMillis() + 15 * 60_000L) }
    }
    private suspend fun near(): Boolean = withContext(Dispatchers.IO) {
        runCatching { com.google.android.gms.tasks.Tasks.await(Wearable.getNodeClient(app).connectedNodes, 5, java.util.concurrent.TimeUnit.SECONDS).any { it.id == node } }.getOrDefault(false)
    }

    private suspend fun news(s: Scored) {
        val ev = s.event
        val game = games.game(ev, channel(ev))
        val who = ev.sides.firstOrNull { it.home == s.home }
        val side = game.sides.indexOfFirst { it.art == "crest:${who?.team?.key}" }
        val text = if (s.kind != "goal") "" else withTimeoutOrNull(5_000) {
            // Only when the list already has this one: it can be a minute behind.
            val m = runCatching { repo.gameExtras(ev) }.getOrNull()?.moments?.lastOrNull { it.kind == MomentKind.GOAL && it.home == s.home }
            m?.takeIf { near(it.clock, ev.status) }?.let { listOf(it.title, it.clock).filter(String::isNotBlank).joinToString(", ") }
        }.orEmpty()
        tell(GameNews(s.kind, game, side, text, onTv(ev.id)))
    }

    /** Whether the TV is showing that game right now. Nothing is assumed when it doesn't answer. */
    private suspend fun onTv(id: String): Boolean = runCatching { withTimeoutOrNull(5_000) { WatchRelayService.tvNow(app) }?.let { s -> s.play?.game?.id == id || s.panes.any { it.game?.id == id } } }.getOrNull() == true

    private fun alarm(at: Long?) {
        val a = app.getSystemService(AlarmManager::class.java)
        val go = PendingIntent.getBroadcast(app, 0, Intent(app, WatchGamesAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) return a.cancel(go)
        // An exact one may also start the work that follows a game.
        if (Build.VERSION.SDK_INT < 31 || a.canScheduleExactAlarms()) a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, go)
        else a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, go)
    }

    fun woken() {
        if (!alerts || node.isEmpty()) return
        // Held up while the first scores are fetched.
        WatchKeep.want(app, "games", true)
        repo.setViewing(true)
        scope.launch {
            try {
                withTimeoutOrNull(40_000) { repo.events.first { it.isNotEmpty() } }
                delay(6_000)
                tell(Sports(withContext(Dispatchers.Default) { games.list(::channel) }))
            } finally { repo.setViewing(false) }
            if (repo.events.value.isEmpty()) { WatchKeep.want(app, "games", false); alarm(System.currentTimeMillis() + 15 * 60_000L) } else plan()
        }
    }

    companion object {
        private const val AGAIN_MS = 6 * 3_600_000L
        private const val LATE_MS = 90 * 60_000L
        /** Minutes or so without the watch before it is left alone. */
        private const val AWAY = 20
        private var one: WatchGames? = null
        fun get(context: Context): WatchGames = one ?: WatchGames(context.applicationContext).also { one = it }

        /** The watch tells about games itself, so the phone's own notices aren't copied to it as well. */
        fun tells(context: Context): Boolean = context.getSharedPreferences("watch_games", Context.MODE_PRIVATE).let { it.getBoolean("alerts", false) && it.getString("node", "").orEmpty().isNotEmpty() }

        /** "61'" and "62'": the same moment. A clock without minutes has to be the same. */
        internal fun near(a: String, b: String?): Boolean {
            val x = Regex("^\\d+").find(a)?.value?.toIntOrNull(); val y = b?.let { Regex("^\\d+").find(it)?.value?.toIntOrNull() }
            return if (x == null || y == null) a.isNotBlank() && a == b else abs(x - y) <= 2
        }
    }
}

class WatchGamesAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = WatchGames.get(context).woken()
}

/** Keeps the phone app awake while there is something to do for the watch, and says so. */
class WatchKeep : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val listening = "listen" in reasons
        val text = kotlinx.coroutines.runBlocking { getString(if (listening) Res.string.watch_sending else Res.string.watch_following) }
        val name = kotlinx.coroutines.runBlocking { getString(Res.string.watch_channel) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val n: Notification = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(com.nuvio.app.R.drawable.ic_notification_small).setContentTitle(text).setContentIntent(open).setOngoing(true).setLocalOnly(true).setSilent(true).build()
        runCatching { ServiceCompat.startForeground(this, ID, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0) }.onFailure { stopSelf() }
        if (reasons.isEmpty()) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "watch"
        private const val ID = 8231
        private val reasons = mutableSetOf<String>()
        /** On the main thread. */
        fun want(context: Context, why: String, on: Boolean) {
            if (!(if (on) reasons.add(why) else reasons.remove(why))) return
            val i = Intent(context, WatchKeep::class.java)
            // Android can refuse this from the background. The work then goes on for as long as it lets it.
            if (reasons.isEmpty()) context.stopService(i) else runCatching { ContextCompat.startForegroundService(context, i) }
        }
    }
}
