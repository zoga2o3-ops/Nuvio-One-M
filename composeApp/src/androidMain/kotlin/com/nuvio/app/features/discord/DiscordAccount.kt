package com.nuvio.app.features.discord

import android.content.Context
import com.nuvio.app.music.MusicSecurePreferences
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** The sign-in of one profile and its choices. Encrypted, and only on this phone: the sign-in is not synced, backed up or reported. */
internal class DiscordStore(context: Context, profile: Int) {
    private val prefs = MusicSecurePreferences.open(context, "discord_secure_$profile", "discord_$profile")

    val token: String get() = prefs.getString("token", null).orEmpty()
    val refresh: String get() = prefs.getString("refresh", null).orEmpty()
    val until: Long get() = prefs.getLong("until", 0L)
    var name: String
        get() = prefs.getString("name", null).orEmpty()
        set(value) = prefs.edit().putString("name", value).apply()
    var choices: DiscordChoices
        get() = DiscordChoices.decode(prefs.getString("choices", null)) ?: DiscordChoices()
        set(value) = prefs.edit().putString("choices", value.encode()).apply()

    fun signedIn(t: DiscordTokens) = prefs.edit().putString("token", t.token).putString("refresh", t.refresh).putLong("until", t.until).apply()

    /** The choices stay, for the next time. */
    fun signedOut() = prefs.edit().remove("token").remove("refresh").remove("until").remove("name").apply()

    companion object {
        /** A deleted profile takes its sign-in with it: its number can be given out again. */
        fun removeProfile(context: Context, profile: Int) { DiscordStore(context, profile).prefs.edit().clear().apply() }
    }
}

internal class DiscordTokens(val token: String, val refresh: String, val until: Long)

internal sealed interface DiscordRenewal {
    class Done(val tokens: DiscordTokens) : DiscordRenewal
    /** Taken back on Discord's side: somebody has to connect again. */
    data object Refused : DiscordRenewal
    data object Later : DiscordRenewal
}

/** Discord's sign-in for its own page, and the pictures of a card. Nothing here writes a token to the log. */
internal class DiscordApi(private val base: String = "https://discord.com/api/v10") {
    val http: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    private val pictures = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 40
    }

    private fun send(request: Request): Pair<Int, String> = http.newCall(request).execute().use { it.code to it.body.string() }
    private fun form(path: String, vararg fields: Pair<String, String>): Pair<Int, JSONObject?> {
        val body = FormBody.Builder().add("client_id", DiscordCard.APP_ID).apply { fields.forEach { add(it.first, it.second) } }.build()
        val (code, text) = send(Request.Builder().url(base + path).post(body).build())
        return code to runCatching { JSONObject(text) }.getOrNull()
    }

    private fun tokens(o: JSONObject): DiscordTokens? = o.optString("access_token").takeIf { it.isNotEmpty() }
        ?.let { DiscordTokens(it, o.optString("refresh_token"), System.currentTimeMillis() + o.optLong("expires_in", 604_800L) * 1_000) }

    suspend fun code(): DiscordCode? = withContext(Dispatchers.IO) {
        val o = runCatching { form("/oauth2/device/authorize", "scope" to "openid sdk.social_layer_presence").second }.getOrNull() ?: return@withContext null
        val device = o.optString("device_code").takeIf { it.isNotEmpty() } ?: return@withContext null
        val user = o.optString("user_code")
        DiscordCode(
            user, o.optString("verification_uri_complete").ifEmpty { "https://discord.com/activate?user_code=$user" }, device,
            o.optInt("interval", 5).coerceAtLeast(1), System.currentTimeMillis() + o.optLong("expires_in", 300L) * 1_000
        )
    }

    /** Waits until the code is approved. Null when it was refused or ran out. */
    suspend fun approved(code: DiscordCode): DiscordTokens? {
        var gap = code.everySeconds
        // Asked once more after the time is over: this phone may have slept while Discord's page was open.
        var last = false
        while (!last) {
            delay(gap * 1_000L)
            last = System.currentTimeMillis() >= code.until
            val o = withContext(Dispatchers.IO) {
                runCatching { form("/oauth2/token", "grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "device_code" to code.device).second }.getOrNull()
            } ?: continue
            tokens(o)?.let { return it }
            when (o.optString("error")) {
                "slow_down" -> gap += 5
                "authorization_pending", "" -> Unit
                else -> return null
            }
        }
        return null
    }

    suspend fun renew(refresh: String): DiscordRenewal = withContext(Dispatchers.IO) {
        if (refresh.isEmpty()) return@withContext DiscordRenewal.Refused
        val (code, o) = runCatching { form("/oauth2/token", "grant_type" to "refresh_token", "refresh_token" to refresh) }.getOrElse { return@withContext DiscordRenewal.Later }
        o?.let(::tokens)?.let { return@withContext DiscordRenewal.Done(it) }
        if (code in 400..401 && o?.optString("error") == "invalid_grant") DiscordRenewal.Refused else DiscordRenewal.Later
    }

    suspend fun signOut(token: String) { withContext(Dispatchers.IO) { runCatching { form("/oauth2/token/revoke", "token" to token) } } }

    /** Discord's own copy of a public picture. */
    suspend fun picture(url: String, token: String): String? = withContext(Dispatchers.IO) {
        synchronized(pictures) { pictures[url] }?.let { return@withContext it }
        val body = JSONObject().put("urls", JSONArray().put(url)).toString().toRequestBody("application/json".toMediaType())
        val found = runCatching {
            val (code, text) = send(Request.Builder().url("$base/applications/${DiscordCard.APP_ID}/external-assets").header("Authorization", "Bearer $token").post(body).build())
            if (code in 200..299) JSONArray(text).optJSONObject(0)?.optString("external_asset_path")?.takeIf { it.isNotEmpty() }?.let { "mp:$it" } else null
        }.getOrNull()
        if (found != null) synchronized(pictures) { pictures[url] = found }
        found
    }
}
