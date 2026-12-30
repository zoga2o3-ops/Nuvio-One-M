package com.nuvio.app.features.usenet

import android.app.Application
import android.content.Context
import com.nuvio.app.livetv.sync.mergeLiveTvSetups
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Two devices and one saved copy, with the app's own merge between them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class UsenetSyncTest {
    private var saved: JSONObject? = null

    private fun kotlinx(setup: JSONObject) = Json.parseToJsonElement(setup.toString()) as JsonObject

    private fun merge(base: JSONObject?, local: JSONObject, remote: JSONObject, removed: Set<String>) = JSONObject(
        mergeLiveTvSetups(base?.let(::kotlinx), kotlinx(local), kotlinx(remote), localWinsWithoutBase = true, removedHere = removed).toString()
    )

    private inner class Device(name: String, val profiles: List<Int> = listOf(1)) {
        val sources = HashMap<Int, UsenetSourceConfiguration>()
        var base: JSONObject? = null
        var broken = false
        val state = UsenetSyncState(RuntimeEnvironment.getApplication().getSharedPreferences(name, Context.MODE_PRIVATE))
        val sync = UsenetSync(state, object : UsenetSync.Store {
            override fun read(profileId: Int) = if (broken) error("locked") else sources[profileId] ?: UsenetSourceConfiguration()
            override fun write(profileId: Int, value: UsenetSourceConfiguration) { value.validate(); sources[profileId] = value }
        })

        fun edit(profile: Int = 1, change: (UsenetSourceConfiguration) -> UsenetSourceConfiguration) {
            val before = sources[profile] ?: UsenetSourceConfiguration()
            val after = change(before).normalized()
            sources[profile] = after
            state.edited(profile, before, after)
        }

        fun export() = JSONObject().put("other", JSONObject().put("t", "b").put("v", true)).also { sync.export(it, profiles) }

        /** What the Drive sync does when it saves. */
        fun push(meanwhile: () -> Unit = {}) {
            var data = export()
            val exported = data
            val removed = sync.removed(profiles)
            saved?.let { remote ->
                if (remote.toString() != base?.toString() || sync.needsFirstRead(remote, profiles)) {
                    val merged = merge(base, data, remote, removed)
                    meanwhile()
                    sync.import(merged, profiles, exported)
                    data = merged
                }
                data = sync.carry(data, remote, removed)
            }
            saved = JSONObject(data.toString()); base = JSONObject(data.toString())
            sync.forgetRemoved(removed)
        }

        fun hosts(profile: Int = 1) = sources[profile]?.providers.orEmpty().map { it.host }
        fun keys(profile: Int = 1) = sources[profile]?.indexers.orEmpty().map { it.apiKey }
    }

    private fun server(host: String, user: String = "ada", connections: Int = 20, id: String? = null) =
        UsenetProvider(name = host, host = host, username = user, password = "pw", connections = connections)
            .let { if (id == null) it else it.copy(id = id) }

    private fun indexer(host: String, key: String = "k-$host") =
        UsenetIndexer(name = host, apiUrl = "https://$host", apiKey = key, apiPath = "/api")

    private lateinit var tv: Device
    private lateinit var phone: Device

    @Before
    fun twoDevices() {
        tv = Device("tv"); phone = Device("phone")
        tv.sync.setOn(true); phone.sync.setOn(true)
    }

    @Test
    fun serversAndIndexersReachTheOtherDevice() {
        tv.edit { it.copy(enabled = true, providers = listOf(server("a.example", connections = 30)), indexers = listOf(indexer("i.example"))) }
        tv.push(); phone.push()
        assertEquals(listOf("a.example"), phone.hosts())
        assertEquals("pw", phone.sources[1]!!.providers.single().password)
        assertEquals(30, phone.sources[1]!!.providers.single().connections)
        assertEquals(listOf("k-i.example"), phone.keys())
        assertEquals("/api", phone.sources[1]!!.indexers.single().apiPath)
        // Whether Usenet is on is each device's own.
        assertFalse(phone.sources[1]!!.enabled)
        val settled = saved.toString()
        tv.push(); phone.push(); tv.push()
        assertEquals(settled, saved.toString())
    }

    @Test
    fun additionsOnBothAreKeptAndARemovalGoesEverywhere() {
        tv.edit { it.copy(providers = listOf(server("a.example"))) }
        tv.push(); phone.push()
        tv.edit { it.copy(providers = it.providers + server("b.example")) }
        phone.edit { it.copy(providers = it.providers + server("c.example")) }
        tv.push(); phone.push(); tv.push()
        assertEquals(setOf("a.example", "b.example", "c.example"), tv.hosts().toSet())
        assertEquals(tv.hosts().toSet(), phone.hosts().toSet())
        phone.edit { it.copy(providers = it.providers.filter { server -> server.host != "a.example" }) }
        phone.push(); tv.push(); phone.push()
        assertEquals(setOf("b.example", "c.example"), tv.hosts().toSet())
        assertEquals(setOf("b.example", "c.example"), phone.hosts().toSet())
        tv.edit { it.copy(providers = emptyList()) }
        tv.push(); phone.push(); tv.push()
        assertEquals(emptyList<String>(), phone.hosts())
        assertEquals(emptyList<String>(), tv.hosts())
    }

    @Test
    fun theSameAccountEnteredOnBothIsOneServerWithItsOwnConnections() {
        tv.edit { it.copy(providers = listOf(server("News.example", connections = 40, id = "tv-id"))) }
        phone.edit { it.copy(providers = listOf(server("news.example ".trim(), connections = 8, id = "phone-id"))) }
        tv.push(); phone.push(); tv.push(); phone.push()
        assertEquals(40, tv.sources[1]!!.providers.single().connections)
        assertEquals(8, phone.sources[1]!!.providers.single().connections)
        assertEquals("tv-id", tv.sources[1]!!.providers.single().id)
        assertEquals("phone-id", phone.sources[1]!!.providers.single().id)
        val settled = saved.toString()
        tv.push(); phone.push()
        assertEquals(settled, saved.toString())
    }

    @Test
    fun aNewPasswordReachesTheOtherDevice() {
        tv.edit { it.copy(providers = listOf(server("a.example"))) }
        tv.push(); phone.push()
        phone.edit { it.copy(providers = it.providers.map { server -> server.copy(password = "new") }) }
        phone.push(); tv.push()
        assertEquals("new", tv.sources[1]!!.providers.single().password)
    }

    @Test
    fun aDeviceWithTheSwitchOffChangesNothing() {
        tv.edit { it.copy(providers = listOf(server("a.example")), indexers = listOf(indexer("i.example"))) }
        tv.push()
        phone.sync.setOn(false)
        phone.edit { it.copy(providers = listOf(server("mine.example"))) }
        phone.push(); phone.push()
        assertEquals(listOf("mine.example"), phone.hosts())
        assertTrue("a.example" in saved.toString() && "mine.example" !in saved.toString())
        // Turned on with the same saved copy as last time: it is read now, and both sides are kept.
        phone.sync.setOn(true)
        phone.push(); tv.push()
        assertEquals(setOf("a.example", "mine.example"), phone.hosts().toSet())
        assertEquals(setOf("a.example", "mine.example"), tv.hosts().toSet())
    }

    @Test
    fun unreadableSourcesAndUnknownProfilesStayInTheSavedCopy() {
        val family = Device("family", listOf(1, 2)).apply { sync.setOn(true) }
        family.edit(1) { it.copy(providers = listOf(server("one.example"))) }
        family.edit(2) { it.copy(providers = listOf(server("two.example"))) }
        family.push()
        phone.broken = true
        phone.push(); phone.push()
        assertTrue("one.example" in saved.toString() && "two.example" in saved.toString())
        assertTrue(saved!!.has("usenet_servers_p2"))
        phone.broken = false
        phone.push()
        assertEquals(listOf("one.example"), phone.hosts())
        assertEquals(null, phone.sources[2])
        assertTrue("two.example" in saved.toString())
    }

    @Test
    fun whatIsAddedOrRemovedDuringASyncIsKept() {
        tv.edit { it.copy(providers = listOf(server("a.example"), server("b.example"))) }
        tv.push(); phone.push()
        tv.edit { it.copy(providers = it.providers + server("c.example")) }
        tv.push()
        phone.push(meanwhile = {
            phone.edit { it.copy(providers = it.providers.filter { server -> server.host != "a.example" } + server("late.example")) }
        })
        assertEquals(setOf("b.example", "c.example", "late.example"), phone.hosts().toSet())
        phone.push(); tv.push()
        assertEquals(setOf("b.example", "c.example", "late.example"), tv.hosts().toSet())
    }

    @Test
    fun aRestoreTakesTheSavedCopy() {
        tv.edit { it.copy(providers = listOf(server("a.example"))) }
        tv.push(); phone.push()
        phone.edit { it.copy(providers = listOf(server("other.example"))) }
        phone.sync.import(saved!!, listOf(1), null)
        assertEquals(listOf("a.example"), phone.hosts())
        assertEquals(emptySet<String>(), phone.sync.removed(listOf(1)))
        // A copy without any Usenet in it leaves them alone.
        assertFalse(phone.sync.import(JSONObject(), listOf(1), null))
        assertEquals(listOf("a.example"), phone.hosts())
    }

    @Test
    fun theSavedFormIsTheSameInBothApps() {
        val list = listOf(server("News.Example", "ada"), server("news.example", "ada"), server("news.example", "bob"))
        assertEquals(listOf("server-c9c9eab7e7e6805a2ce75ce0", "server-c9c9eab7e7e6805a2ce75ce0-2", "server-1043c391a6e3f89ba378e0a9"), UsenetSync.serverIds(list))
        val whole = UsenetIndexer(name = "x", apiUrl = "https://I.example/api", apiKey = "k")
        assertEquals("indexer-90257be376023f33753f22d0", UsenetSync.indexerIds(listOf(whole)).single())
        assertEquals(UsenetSync.indexerIds(listOf(whole)), UsenetSync.indexerIds(listOf(indexer("i.example", "k"))))
        tv.edit { it.copy(providers = listOf(server("a.example")), indexers = listOf(indexer("i.example"))) }
        val out = tv.export()
        assertEquals(setOf("id", "name", "host", "port", "tls", "user", "pass", "on", "priority", "connections"), fields(out, "usenet_servers"))
        assertEquals(setOf("id", "name", "url", "path", "key", "on", "priority"), fields(out, "usenet_indexers"))
    }

    private fun fields(setup: JSONObject, key: String) =
        JSONArray(setup.getJSONObject(key).getString("v")).getJSONObject(0).keys().asSequence().toSet()
}
