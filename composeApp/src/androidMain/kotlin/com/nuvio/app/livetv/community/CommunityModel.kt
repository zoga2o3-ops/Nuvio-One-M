package com.nuvio.app.livetv.community

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.livetv.LiveTvHost
import com.nuvio.app.hub.Hub
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannelEntry
import com.nuvio.app.livetv.data.SeriesChannels
import com.nuvio.app.livetv.studio.ChannelStudioData
import com.nuvio.app.livetv.ui.liveTvRequest
import com.nuvio.app.roads.FranchiseRepository
import com.nuvio.app.roads.RoadMap
import com.nuvio.app.roads.RoadShareException
import com.nuvio.app.roads.ShareStatus
import com.nuvio.app.roads.SharedCard
import com.nuvio.app.roads.SharedRoad
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString

/** A channel under Your channels: the one on this phone, what the service says about it, or both. */
@Immutable
internal data class OwnChannel(val def: CustomChannelDef?, val own: OwnShare?, /** It was shared, but how it is doing isn't known now. */ val unknown: Boolean) {
    val key: String get() = def?.id ?: own!!.id
    val name: String get() = def?.name ?: own!!.name
}

internal fun ownChannels(defs: List<CustomChannelDef>, me: CommunityMe?, account: String?): List<OwnChannel> {
    val theirs = me?.channels.orEmpty().associateBy { it.id }
    val here = defs.map { d ->
        val link = d.share?.takeIf { account == null || it.account == account }
        OwnChannel(d, link?.let { theirs[it.id] }, unknown = link != null && me == null)
    }
    val known = here.mapNotNullTo(HashSet()) { it.own?.id }
    // Shared from another device, or deleted here since: it can still be taken down.
    return here + theirs.values.filter { it.id !in known }.map { OwnChannel(null, it, false) }
}

/** What the community's pages show. Kept while the app runs, so going back and forth loses nothing. */
internal class CommunityModel private constructor(context: Context) {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val roads = FranchiseRepository.get(this.context)
    private val service = CommunityService(roads.share)
    private val repository = LiveTv.get(this.context).repository

    val maker: StateFlow<String?> = roads.makerName.stateIn(scope, SharingStarted.Eagerly, null)
    val signedIn: StateFlow<Boolean> = service.signedIn.stateIn(scope, SharingStarted.Eagerly, service.isSignedIn)
    val canShare: Boolean get() = service.canShare
    val account: String? get() = service.account

    /** Every list that was asked for, by what it is of. */
    private val channels = mutableStateMapOf<String, Listing<ChannelCard>>()
    private val maps = mutableStateMapOf<Boolean, Listing<SharedCard>>()
    /** Every road map, to search and filter here. Null until it is there, and empty when the service has no such list: then they come in pages. */
    var finder by mutableStateOf<RoadFinder?>(null)
        private set
    /** Road maps from others that are on this phone already. */
    var added by mutableStateOf<Set<String>>(emptySet())
        private set
    var me by mutableStateOf<CommunityMe?>(null)
        private set
    var defs by mutableStateOf<List<CustomChannelDef>?>(null)
        private set
    /** Shared channels that were opened, with their episodes. */
    private val cards = mutableStateMapOf<String, ChannelCard>()
    val packs = mutableStateMapOf<String, ChannelPack>()
    val packFailed = mutableStateListOf<String>()

    init {
        scope.launch { signedIn.collect { me = null; loadMe() } }
        scope.launch { roads.addedRoads.collect { l -> added = l.mapTo(HashSet()) { it.id } } }
        // A copy that was added from the community is gone from this phone.
        scope.launch { repository.sharedCopiesRemoved.collect { id -> if (service.canShare && service.isSignedIn) attempt { service.count(id, false) } } }
    }

    // ------------------------------------------------------------------ the lists

    private fun keyOf(top: Boolean, with: String?) = "${with.orEmpty()}:$top"
    fun channels(top: Boolean, with: String?): Listing<ChannelCard> = channels[keyOf(top, with)] ?: Listing()
    fun maps(top: Boolean): Listing<SharedCard> = maps[top] ?: Listing()

    fun loadChannels(top: Boolean, with: String?, again: Boolean = false) {
        val key = keyOf(top, with)
        fetch(again, { channels[key] }, { channels[key] = it }) { someChannels(top, with = with) }
    }

    private suspend fun someChannels(top: Boolean, page: Int = 0, with: String?) = service.channels(top, page, with).also { l -> (l.items + l.spot).groupBy { it.lang }.forEach { (lang, c) -> roads.wantNames(c.flatMap { it.pics }.map { it.first to null }, lang) } }

    fun loadMaps(top: Boolean, again: Boolean = false) = fetch(again, { maps[top] }, { maps[top] = it }) { someMaps(top) }

    private fun <T> fetch(again: Boolean, now: () -> Listing<T>?, set: (Listing<T>) -> Unit, ask: suspend () -> Listing<T>) {
        val before = now()
        if (before != null && (before.loading || !again && !before.failed)) return
        set((before ?: Listing()).copy(loading = true, failed = false))
        scope.launch {
            val r = attempt { ask() }
            val old = now() ?: Listing()
            set(r ?: old.copy(loading = false, failed = old.items.isEmpty()))
        }
    }

    fun moreChannels(top: Boolean, with: String?) {
        val key = keyOf(top, with)
        more({ channels[key] }, { channels[key] = it }, { it.id }) { someChannels(top, it, with) }
    }

    private var finding = false
    fun loadFinder(again: Boolean = false) {
        if (finding || finder != null && !again) return
        finding = true
        scope.launch {
            // What was there before stays when there is no answer.
            try { attempt { service.finder() ?: RoadFinder(emptyList()) }?.let { f -> finder = f; roads.wantNames(f.all.take(NAMED).map { it.card }) } } finally { finding = false }
        }
    }

    private suspend fun someMaps(top: Boolean, page: Int = 0) = service.maps(top, page).also { roads.wantNames(it.items + it.spot) }

    fun moreMaps(top: Boolean) = more({ maps[top] }, { maps[top] = it }, { it.id }) { someMaps(top, it) }

    private fun <T> more(at: () -> Listing<T>?, set: (Listing<T>) -> Unit, id: (T) -> String, ask: suspend (Int) -> Listing<T>) {
        val now = at() ?: return
        if (now.loading || !now.more) return
        set(now.copy(loading = true))
        scope.launch {
            val r = attempt { ask(now.items.size / PAGE) }
            // Likes given meanwhile are kept.
            val l = at() ?: now
            set(if (r == null) l.copy(loading = false, more = false) else l.copy(items = (l.items + r.items).distinctBy(id), loading = false, more = r.more && r.items.isNotEmpty()))
        }
    }

    fun loadMine() { scope.launch { defs = withContext(Dispatchers.IO) { repository.customChannels() } } }

    fun loadMe() {
        if (!service.canShare || !service.isSignedIn) { me = null; return }
        scope.launch { attempt { service.me() }?.let { me = it } }
    }

    // ------------------------------------------------------------------ likes

    fun isLiked(id: String): Boolean = me?.liked?.contains(id) == true
    fun isMine(id: String): Boolean = me?.let { m -> (m.channels + m.maps).any { it.id == id } } == true
    fun copyOf(id: String): CustomChannelDef? = defs?.firstOrNull { it.from == id }
    fun likesOf(id: String): Int = channels.values.firstNotNullOfOrNull { l -> (l.items + l.spot).firstOrNull { it.id == id }?.likes }
        ?: maps.values.firstNotNullOfOrNull { l -> (l.items + l.spot).firstOrNull { it.id == id }?.likes } ?: finder?.all?.firstOrNull { it.card.id == id }?.card?.likes ?: 0

    /** True when it is liked from now on. [askSignIn] opens the question to sign in first. */
    fun like(id: String, map: Boolean, askSignIn: () -> Unit): Boolean {
        if (!service.canShare) return false
        if (!service.isSignedIn) { askSignIn(); return false }
        if (isMine(id)) { tell { getString(Res.string.hub_this_one_is_yours_likes_come_from_other_people) }; return false }
        val now = me ?: run { loadMe(); tell { noAnswer() }; return false }
        val like = id !in now.liked
        fun set(liked: Boolean, count: (Int) -> Int) {
            me = me?.let { m -> m.copy(liked = if (liked) m.liked + id else m.liked - id) }
            channels.keys.toList().forEach { k -> channels[k] = channels.getValue(k).each { if (it.id == id) it.copy(likes = count(it.likes).coerceAtLeast(0)) else it } }
            maps.keys.toList().forEach { k -> maps[k] = maps.getValue(k).each { if (it.id == id) it.copy(likes = count(it.likes).coerceAtLeast(0)) else it } }
            if (map) finder = finder?.each { if (it.id == id) it.copy(likes = count(it.likes).coerceAtLeast(0)) else it }
            cards[id]?.let { cards[id] = it.copy(likes = count(it.likes).coerceAtLeast(0)) }
            roadCards[id]?.let { roadCards[id] = it.copy(likes = count(it.likes).coerceAtLeast(0)) }
        }
        set(like) { it + if (like) 1 else -1 }
        scope.launch {
            val n = attempt { service.like(id, map, like) }
            if (n != null) set(like) { n } else {
                set(!like) { it + if (like) -1 else 1 }
                Hub.say(noAnswer())
            }
        }
        return like
    }

    private fun <T> Listing<T>.each(change: (T) -> T) = copy(items = items.map(change), spot = spot.map(change))
    private fun tell(words: suspend () -> String) { scope.launch { Hub.say(words()) } }
    private suspend fun noAnswer() = getString(Res.string.hub_that_didnt_work_check_your_internet_connection_a)

    /** This account's channel that was picked for the spotlight this week, told once. */
    fun newPick(): ChannelCard? {
        val m = me ?: return null
        val picked = channels.values.flatMap { it.spot }.firstOrNull { c -> m.channels.any { it.id == c.id && it.spot } } ?: return null
        val seen = context.getSharedPreferences("community", Context.MODE_PRIVATE)
        val now = "${m.week}:${picked.id}"
        if (seen.getString(PICKED, null) == now) return null
        seen.edit().putString(PICKED, now).apply()
        return picked
    }

    // ------------------------------------------------------------------ one channel

    fun card(id: String): ChannelCard? = cards[id] ?: channels.values.firstNotNullOfOrNull { l -> (l.items + l.spot).firstOrNull { it.id == id } }

    fun loadPack(id: String) {
        packFailed -= id
        scope.launch {
            val r = attempt { service.channel(id) }
            if (r == null) { if (id !in packs && id !in packFailed) packFailed += id; return@launch }
            cards[id] = r.first
            packs[id] = r.second
            roads.wantNames(r.second.titles.map { it.imdb to it.show }, r.first.lang)
        }
    }

    /** How many titles have been looked up while a channel is being added. */
    var adding by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    private var addJob: Job? = null
    fun stopAdding() { addJob?.cancel(); adding = null }

    /** Looks every title up through this phone's own add-ons, then saves the channel as one of the person's own. */
    fun add(id: String, name: String, onDone: () -> Unit) {
        val c = card(id) ?: return
        val p = packs[id] ?: return
        if (adding != null) return
        adding = 0 to p.titles.size
        addJob = scope.launch {
            var done = 0
            var poster: String? = null
            val found: Map<Int, List<CustomChannelEntry>> = coroutineScope {
                p.titles.mapIndexed { i, t ->
                    async {
                        val title = ChannelStudioData.title(if (t.show) "series" else "movie", t.imdb)
                        adding = ++done to p.titles.size
                        title?.let { if (poster == null || i == 0) poster = it.poster ?: poster; i to it.entries }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
            val (entries, plan) = p.build(found)
            val missing = p.titles.indices.filter { i -> found[i]?.any(p.titles[i]::plays) != true }.map { p.titles[it].title }
            val made = if (entries.isEmpty()) null else attempt {
                repository.createCustomChannel(name.trim().ifBlank { roads.names.value.of(c).name }, poster, p.shuffle, entries, plan, language = p.language, from = c.id)
            }
            adding = null
            if (made == null) {
                Hub.say(if (entries.isEmpty()) getString(Res.string.hub_your_add_ons_dont_have_any_of_its_titles_so_it_c) else getString(Res.string.hub_the_channel_couldnt_be_added_try_again))
                return@launch
            }
            defs = defs.orEmpty() + made
            onDone()
            Hub.say(
                if (missing.isEmpty()) getString(Res.string.hub_is_in_your_guide, made.name)
                else getString(Res.string.hub_is_in_your_guide_your_add_ons_dont_have_so_it_pl, made.name, missing.take(3).joinToString(", ") + if (missing.size > 3) "\u2026" else "")
            )
            if (service.canShare && service.isSignedIn) attempt { service.count(c.id, true) }?.let {
                cards[id]?.let { cards[id] = it.copy(adds = it.adds + 1) }
                channels.keys.toList().forEach { k -> channels[k] = channels.getValue(k).each { if (it.id == c.id) it.copy(adds = it.adds + 1) else it } }
            }
        }
    }

    fun report(id: String, map: Boolean, reason: Int) {
        scope.launch {
            val sent = attempt { if (map) roads.share.report(id, reason) else service.report(id, reason) } != null
            Hub.say(if (sent) getString(Res.string.hub_thanks_its_been_reported) else noAnswer())
        }
    }

    /** Opens one of the person's own channels in the player. */
    fun watch(channelId: String) {
        scope.launch {
            val live = LiveTv.get(context)
            // A channel that was only just added takes a moment to be in the guide.
            val channel = withTimeoutOrNull(12_000L) {
                repository.channels.mapNotNull { all -> all.firstOrNull { SeriesChannels.decodeCustomRef(it.url)?.channelId == channelId } }.firstOrNull()
            }
            if (channel == null) Hub.say(getString(Res.string.hub_its_still_being_added_to_your_guide_try_again_in))
            else LiveTvHost.playFromBrowse?.invoke(liveTvRequest(channel, live.repository.programs.value[channel.key], System.currentTimeMillis()))
        }
    }

    // ------------------------------------------------------------------ your channels

    val yours: List<OwnChannel> get() = ownChannels(defs.orEmpty(), me, service.account)

    fun stopSharing(o: OwnChannel) {
        val id = o.own?.id ?: o.def?.share?.id ?: return
        scope.launch {
            if (attempt { service.stop(id) } == null) { Hub.say(noAnswer()); return@launch }
            o.def?.let { attempt { repository.linkCustomChannel(it.id, null) } }
            me = me?.let { m -> m.copy(channels = m.channels.filter { it.id != id }) }
            channels.keys.toList().forEach { k -> channels[k] = channels.getValue(k).let { l -> l.copy(items = l.items.filter { it.id != id }, spot = l.spot.filter { it.id != id }) } }
            loadMine()
            Hub.say(getString(Res.string.hub_its_no_longer_shared))
        }
    }

    // ------------------------------------------------------------------ road maps

    /** Shared road maps that were opened. */
    val roadPacks = mutableStateMapOf<String, SharedRoad>()
    val roadCards = mutableStateMapOf<String, SharedCard>()
    val roadFailed = mutableStateListOf<String>()
    /** Read as they were written, not translated. */
    val roadOriginals = mutableStateListOf<String>()

    fun loadRoad(id: String) {
        roadFailed -= id
        (maps.values.firstNotNullOfOrNull { l -> (l.items + l.spot).firstOrNull { it.id == id } } ?: finder?.all?.firstOrNull { it.card.id == id }?.card)?.let { if (id !in roadCards) roadCards[id] = it }
        scope.launch {
            val r = attempt { roads.share.get(id) }
            if (r == null) { if (id !in roadFailed) roadFailed += id; return@launch }
            roadPacks[id] = r
            roads.wantNames(r.pack)
            roadCards[id] = r.card
            // The copy on this phone follows what its maker changed.
            if (roads.addedRoads.first().any { it.id == id && it.at != r.card.at }) roads.addRoad(r.translated(roads.names.value).added())
        }
    }

    fun addRoad(id: String) {
        val r = roadPacks[id] ?: return
        scope.launch { roads.addRoad((if (id in roadOriginals) r else r.translated(roads.names.value)).added()); Hub.say(getString(Res.string.hub_added_to_your_road_maps)); countRoad(id, true) }
    }

    fun removeRoad(id: String) { scope.launch { roads.removeRoad(id); Hub.say(getString(Res.string.hub_removed_from_your_road_maps)); countRoad(id, false) } }

    /** The number of people who added it; only accounts are counted. */
    private suspend fun countRoad(id: String, added: Boolean) {
        if (!service.canShare || !service.isSignedIn || attempt { roads.share.count(id, added) } == null) return
        fun count(c: SharedCard) = c.copy(adds = (c.adds + if (added) 1 else -1).coerceAtLeast(0))
        roadCards[id]?.let { roadCards[id] = count(it) }
        maps.keys.toList().forEach { k -> maps[k] = maps.getValue(k).each { if (it.id == id) count(it) else it } }
        finder = finder?.each { if (it.id == id) count(it) else it }
    }

    /** How the shared ones are doing. */
    fun refreshRoadShares() {
        val me = service.account ?: return
        if (service.canShare) scope.launch { attempt { roads.share.mine() }?.let { roads.updateShares(me, it) } }
    }

    /** Takes it off the service. False when that didn't work, with the reason on screen. */
    private suspend fun unshare(m: RoadMap): Boolean {
        val s = m.share ?: return true
        if (s.account != service.account) { Hub.say(getString(Res.string.hub_it_was_shared_from_another_account_sign_in_to_th)); return false }
        // Gone there already is as good.
        val wrong = sending { try { roads.share.stop(s.id) } catch (e: RoadShareException) { if (e.code != 404) throw e } }
        if (wrong != null) Hub.say(wrong.ifEmpty { noAnswer() })
        return wrong == null
    }

    fun stopSharingRoad(m: RoadMap) { scope.launch { if (unshare(m)) { roads.setShare(m.id, null); Hub.say(getString(Res.string.hub_its_no_longer_shared)) } } }
    fun deleteRoad(m: RoadMap) { scope.launch { if (unshare(m)) { roads.deleteRoad(m.id); Hub.say(getString(Res.string.hub_road_map_deleted)) } } }

    // ------------------------------------------------------------------ sharing one

    /** Null when it was sent, otherwise what went wrong. A blank answer means signing in comes first. */
    suspend fun send(def: CustomChannelDef, by: String): String? = sending {
        val link = service.send(def, by.ifBlank { ANONYMOUS })
        repository.linkCustomChannel(def.id, link)
        loadMine()
        loadMe()
    }

    suspend fun sending(block: suspend () -> Unit): String? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: RoadShareException) {
        Log.w(TAG, "Not shared: ${e.code}")
        if (e.code == 401) "" else e.reason ?: noAnswer()
    } catch (e: Exception) {
        Log.w(TAG, "Not shared: ${e.javaClass.simpleName}")
        noAnswer()
    }

    /** Whether saving [def] is a moment to ask about sharing: a new one, or a shared one that changed. */
    fun asksAfterSave(def: CustomChannelDef, isNew: Boolean): Boolean {
        if (!service.canShare) return false
        val pack = ChannelPack.of(def).first ?: return false
        val link = def.share?.takeIf { it.account == service.account }
        return if (link != null) link.sent != pack.content() else isNew && def.from.isEmpty()
    }

    fun isShared(def: CustomChannelDef): Boolean {
        val link = def.share?.takeIf { it.account == service.account } ?: return false
        val m = me ?: return true
        return m.channels.any { it.id == link.id && it.status != ShareStatus.DENIED }
    }

    /** How many shared channels have [imdb], and whether there are more than that. */
    suspend fun countWith(imdb: String): Pair<Int, Boolean>? = attempt { service.channels(true, with = imdb) }?.let { it.items.size to it.more }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Community: ${(e as? RoadShareException)?.code ?: e.javaClass.simpleName}")
        null
    }

    companion object {
        private const val TAG = "Community"
        private const val PAGE = 48
        /** How many get their official names looked up right away. */
        const val NAMED = 150
        const val ANONYMOUS = "Anonymous"
        private const val PICKED = "picked"

        @android.annotation.SuppressLint("StaticFieldLeak") // the application's own context
        @Volatile private var made: CommunityModel? = null
        fun get(context: Context): CommunityModel = made ?: synchronized(this) { made ?: CommunityModel(context).also { made = it } }
    }
}
