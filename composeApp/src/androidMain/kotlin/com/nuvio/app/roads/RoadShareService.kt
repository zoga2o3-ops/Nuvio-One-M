package com.nuvio.app.roads

import androidx.compose.runtime.Immutable
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.SharedOkHttpClient
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.settings.CommunityConfig
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A shared road map as the community page lists it. */
@Immutable
data class SharedCard(val id: String, val name: String, val by: String, val accent: Int, val emblem: String, val count: Int, val adds: Int, val at: Long,
    /** The logo on its poster ([RoadLogo]), when the service says. */
    val logo: String? = null,
    val likes: Int = 0,
    /** Why it is in the spotlight: 0 is new, 1 worth finding, 2 popular. */
    val why: Int? = null,
    /** The language it is written in, when it is known. */
    val lang: String? = null,
    /** Its name in the viewer's language, when the service has made one. */
    val local: String? = null,
    /** The IMDb id of its first title. */
    val first: String? = null
)

/** A shared road map with everything on it. */
@Immutable
data class SharedRoad(
    val card: SharedCard, val pack: FranchisePack, val packJson: String,
    /** Its name, chapters and own order in the viewer's language, by what they are now. */
    val words: Map<String, String> = emptyMap(),
    /** They were asked for, but can't be had right now. */
    val noWords: Boolean = false
) {
    /** The same road map in the viewer's language, as far as that is known. A title's official name in [names] goes before a translation of it. */
    fun translated(names: RoadNames = RoadNames()): SharedRoad {
        if (this.words.isEmpty()) return this
        val words = this.words.mapValues { (k, v) -> names.official(k, pack.nodes) ?: v }
        val json = JSONObject(packJson)
        words[pack.name]?.let { json.put("name", it) }
        json.getJSONObject("routes").optJSONObject(OrderKind.OWN.id)?.let { r -> words[r.optString("name")]?.let { r.put("name", it) } }
        json.getJSONArray("nodes").let { a -> (0 until a.length()).map(a::getJSONObject) }.forEach { n -> words[n.optString("group")]?.let { n.put("group", it) } }
        json.getJSONObject("routes").let { l -> l.keys().asSequence().mapNotNull { l.optJSONObject(it)?.optJSONObject("chapters") }.toList() }
            .forEach { c -> c.keys().asSequence().toList().forEach { k -> words[c.optString(k)]?.let { c.put(k, it) } } }
        val routes = pack.routes.map { r -> r.copy(name = if (r.id == OrderKind.OWN.id) words[r.name] ?: r.name else r.name, chapters = r.chapters?.mapValues { words[it.value] ?: it.value }) }
        return copy(pack = pack.copy(name = words[pack.name] ?: pack.name, shortName = words[pack.shortName] ?: pack.shortName, routes = routes, nodes = pack.nodes.map { n -> words[n.group]?.let { n.copy(group = it) } ?: n }), packJson = json.toString())
    }

    fun added() = AddedRoad(card.id, card.by, card.at, packJson)
}

/** [reason] is the server's own explanation, when it gave one worth showing. */
class RoadShareException(val code: Int, val reason: String?) : Exception("HTTP $code")

/** Reads the server's answers. Whatever isn't valid is left out. */
internal object RoadShareJson {
    private val shareId = Regex("[0-9a-f]{16}")
    private val hex = Regex("#[0-9a-fA-F]{6}")
    private val imdb = Regex("tt\\d{7,10}")

    fun card(o: JSONObject): SharedCard? = runCatching {
        SharedCard(
            id = o.getString("id").also { require(shareId.matches(it)) },
            name = o.getString("name").also { require(it.isNotBlank()) }.take(RoadMap.MAX_NAME),
            by = o.getString("by").take(MAX_BY),
            accent = 0xFF000000.toInt() or o.getString("accent").also { require(hex.matches(it)) }.drop(1).toInt(16),
            emblem = o.getString("emblem").also { require(FranchisePackParser.slug.matches(it)) },
            count = o.getInt("count"), adds = o.optInt("adds"), at = o.getLong("at"), logo = if (o.isNull("logo")) null else RoadLogo.parse(o.optString("logo")),
            likes = o.optInt("likes"), why = if (o.has("why")) o.getInt("why") else null, lang = RoadLanguage.parse(o.opt("lang")),
            local = o.optString("title").ifBlank { null }?.take(80), first = o.optString("first").takeIf(imdb::matches)
        )
    }.getOrNull()

    fun road(o: JSONObject): SharedRoad? {
        val card = card(o) ?: return null
        val json = o.optJSONObject("pack") ?: return null
        val pack = FranchisePackParser.parse(json) ?: return null
        return SharedRoad(
            card, pack.copy(id = AddedRoad.packId(card.id), origin = RoadOrigin.COMMUNITY, by = card.by), json.toString(),
            words = o.optJSONObject("words")?.let { w -> w.keys().asSequence().associateWith(w::optString).filterValues { it.isNotBlank() } }.orEmpty(), noWords = o.opt("words") == false
        )
    }

    fun mine(o: JSONObject): Map<String, RoadShare> = o.getJSONArray("maps").let { a ->
        (0 until a.length()).map(a::getJSONObject).associate { m ->
            val id = m.getString("id")
            id to RoadShare(
                id, "", ShareStatus.valueOf(m.getString("status").uppercase()), m.optBoolean("live"),
                if (m.isNull("reason")) null else m.optString("reason").ifEmpty { null }, m.optInt("adds")
            )
        }
    }

    const val MAX_BY = 20
}

/**
 * Road maps shared between people, kept by our own small service (road-maps-server). Looking needs
 * no account. Sharing sends the Nuvio sign-in along, only so the service can ask Nuvio whose it is.
 */
class RoadShareService {
    private val base = CommunityConfig.ROAD_MAPS_URL.trimEnd('/')
    private val http: OkHttpClient by lazy { SharedOkHttpClient.base.newBuilder().callTimeout(25, TimeUnit.SECONDS).followRedirects(false).build() }

    /** Sharing is checked against the official sign-in; another server's is never sent anywhere. */
    val canShare: Boolean
        get() = ServerConfigurationRepository.active.value.let { !it.isCustom && it.backendUrl.toHttpUrlOrNull()?.host.equals("api.nuvio.tv", ignoreCase = true) }

    val signedIn: Flow<Boolean> = AuthRepository.state.map { it.isAccount }
    val isSignedIn: Boolean get() = AuthRepository.state.value.isAccount

    /** This account as a short hash, so a road map shared from another one isn't mistaken for its own. */
    val account: String?
        get() = (AuthRepository.state.value as? AuthState.Authenticated)?.takeIf { it.isAccount }?.let { s ->
            MessageDigest.getInstance("SHA-256").digest("road:${s.userId}".toByteArray()).take(6).joinToString("") { "%02x".format(it) }
        }

    suspend fun list(top: Boolean, page: Int = 0): Pair<List<SharedCard>, Boolean> {
        val o = call("GET", "/v1/maps?sort=${if (top) "top" else "new"}&page=$page&lang=${RoadLanguage.current}")
        val a = o.optJSONArray("maps") ?: JSONArray()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(RoadShareJson::card) } to o.optBoolean("more")
    }

    suspend fun get(id: String): SharedRoad = RoadShareJson.road(call("GET", "/v1/maps/$id?to=${RoadLanguage.current}")) ?: throw RoadShareException(0, null)

    /** Sends [map], with the names each chapter introduces for whoever approves it. It keeps its place on the server when this account shared it before. */
    suspend fun send(map: RoadMap, by: String, introducing: List<List<String>> = emptyList()): RoadShare {
        val me = account ?: throw RoadShareException(401, null)
        val body = JSONObject().put("pack", map.packJson()).put("by", by).put("lang", RoadLanguage.current)
        if (introducing.any { it.isNotEmpty() }) body.put("introducing", JSONArray(introducing.map { JSONArray(it) }))
        val old = map.share?.takeIf { it.account == me }
        if (old != null) try {
            call("PUT", "/v1/maps/${old.id}", body, signed = true)
            return old.copy(status = ShareStatus.WAITING, reason = null, sent = map.content())
        } catch (e: RoadShareException) {
            if (e.code != 404) throw e
        }
        return RoadShare(call("POST", "/v1/maps", body, signed = true).getString("id"), me, ShareStatus.WAITING, sent = map.content())
    }

    suspend fun stop(id: String) { call("DELETE", "/v1/maps/$id", signed = true) }
    suspend fun mine(): Map<String, RoadShare> = RoadShareJson.mine(call("GET", "/v1/mine", signed = true))
    suspend fun count(id: String, added: Boolean) { call(if (added) "POST" else "DELETE", "/v1/maps/$id/add", if (added) JSONObject() else null, signed = true) }
    /** This profile's own road maps, as the account has them. */
    internal suspend fun kept(profile: Int): List<RoadKept> = call("GET", "/v1/own/$profile", signed = true).getJSONArray("maps").let { a -> (0 until a.length()).map(a::getJSONObject) }.map { RoadKept(it.getString("id"), it.getLong("at"), it.optJSONObject("data")) }
    /** Keeps [data] on the account, or deletes it there without one. Gives back when it counts as changed. */
    internal suspend fun keep(profile: Int, id: String, at: Long, data: JSONObject?): Long =
        call("PUT", "/v1/own/$profile/$id", JSONObject().put("at", at).put("data", data ?: JSONObject.NULL), signed = true).getLong("at")
    suspend fun report(id: String, reason: Int) { call("POST", "/v1/maps/$id/report", JSONObject().put("reason", reason), signed = true) }

    /** Also how shared channels are asked for. */
    internal suspend fun call(method: String, path: String, body: JSONObject? = null, signed: Boolean = false): JSONObject = try {
        once(method, path, body, signed)
    } catch (e: RoadShareException) {
        if (signed && e.code == 401 && isSignedIn && refreshed()) once(method, path, body, true) else throw e
    }

    private suspend fun refreshed(): Boolean = try {
        SupabaseProvider.client.auth.refreshCurrentSession()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private suspend fun once(method: String, path: String, body: JSONObject?, signed: Boolean): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(base + path).method(method, body?.toString()?.toRequestBody(json))
        if (signed) {
            val token = if (canShare) SupabaseProvider.client.auth.currentAccessTokenOrNull() else null
            request.header("Authorization", "Bearer ${token ?: throw RoadShareException(401, null)}").header("apikey", ServerConfigurationRepository.active.value.publishableKey)
        }
        http.newCall(request.build()).execute().use { r ->
            val source = r.body.source()
            check(!source.request(MAX_ANSWER + 1)) { "Too large" }
            val o = runCatching { JSONObject(source.readUtf8()) }.getOrNull()
            if (!r.isSuccessful) throw RoadShareException(r.code, o?.optString("error")?.takeIf { r.code in REASONS && it.isNotBlank() }?.take(160))
            o ?: throw RoadShareException(0, null)
        }
    }

    private companion object {
        val json = "application/json; charset=utf-8".toMediaType()
        /** All of a profile's own road maps can come in one answer. */
        const val MAX_ANSWER = 8L shl 20
        /** Answers whose explanation is meant for the person: not allowed, too many, not valid. */
        val REASONS = setOf(400, 409, 413, 429)
    }
}

/** Signed in with an account of their own, not the nameless one the app makes for itself. */
private val AuthState.isAccount: Boolean get() = this is AuthState.Authenticated && !isAnonymous
