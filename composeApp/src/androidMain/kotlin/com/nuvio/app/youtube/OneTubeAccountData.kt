package com.nuvio.app.youtube

import android.content.Context
import android.content.SharedPreferences
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.nuvio.app.music.MusicAccountData
import com.nuvio.app.music.MusicAccountRepository
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Which YouTube account's watch progress OneTube is showing.
 *
 * Progress used to follow Music's account, as both had the same one. Now it follows OneTube's own: every account keeps
 * the place it already had, and one that is new here gets its own. Signing out changes nothing until another signs in.
 */
internal object OneTubeAccountData {
    private const val PREFS = "onetube_account_data"
    private const val KEY_SLOT = "slot"
    private const val KEY_KNOWN = "known"

    private var prefs: SharedPreferences? = null

    @Volatile
    private var slot = ""
    private var known: Map<String, String>? = null
    private var looked = false
    private var lastKey: String? = null

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Another account is in use in OneTube, or nobody is any more. Not sent for the first look after a start. */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!store.contains(KEY_SLOT)) {
            MusicAccountData.init(context)
            store.edit().putString(KEY_SLOT, MusicAccountData.slot.value).commit()
        }
        slot = store.getString(KEY_SLOT, null).orEmpty()
        known = store.getString(KEY_KNOWN, null)
            ?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
        prefs = store
    }

    /** The preferences name that holds [base] for the account in use. */
    fun name(base: String): String = MusicAccountData.name(base, slot)

    /** [account] is the one in use, null when signed out. Moves the watch progress to it. Off the main thread. */
    fun follow(context: Context, account: Account?) {
        init(context)
        val identity = account?.let(::identityOf)
        if (identity != null && known == null) {
            // Asked before the lock is taken: Music's accounts have one of their own.
            val before = runCatching {
                MusicAccountRepository.init(context)
                MusicAccountRepository.accountSlots()
            }.getOrDefault(emptyMap())
            synchronized(this) { if (known == null) remember(before) }
        }
        val key = account?.let(YouTubeAccountScopes::keyOf)
        val changed = synchronized(this) {
            if (identity != null) {
                val map = known.orEmpty()
                val next = map[identity] ?: newSlot(map.values)
                if (identity !in map) remember(map + (identity to next))
                if (next != slot) {
                    slot = next
                    prefs?.edit()?.putString(KEY_SLOT, next)?.commit()
                    YouTubeProgress.accountChanged()
                }
            }
            (looked && key != lastKey).also {
                looked = true
                lastKey = key
            }
        }
        if (changed) _changes.tryEmit(Unit)
    }

    private fun remember(map: Map<String, String>) {
        known = map
        prefs?.edit()?.putString(KEY_KNOWN, Json.encodeToString(map))?.commit()
    }

    /** The first account ever keeps the plain names; every later one gets a place no other has. */
    internal fun newSlot(taken: Collection<String>): String =
        if (taken.isEmpty()) "" else generateSequence(1) { it + 1 }.map { "o$it" }.first { it !in taken }

    /** The same account after signing out and in again; null while its details have not arrived. Hashed, never readable. */
    internal fun identityOf(account: Account): String? = identityOf(
        page = (account as? YouTubeAccount)?.pageIdToken,
        email = account.email,
        name = account.name,
    )

    internal fun identityOf(page: String?, email: String?, name: String?): String? {
        fun String?.clean() = this?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
        val raw = page.clean()?.let { "page:$it" }
            ?: email.clean()?.let { "email:$it" }
            ?: name.clean()?.let { "name:$it" }
        return raw?.let(YouTubeAccountScopes::hash)
    }
}
