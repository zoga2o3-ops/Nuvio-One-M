package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvPrefsData
import com.nuvio.app.livetv.platform.LiveTvPrefsDataStore
import com.nuvio.app.music.MusicPrefs
import java.io.File
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Playlists of servers that only send their channels to apps with a certain name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistAgentDownloadTest {
    private lateinit var prefs: LiveTvPreferences
    private lateinit var guideDb: EpgDatabase
    private lateinit var repository: LiveTvRepository
    private val file = "playlists/agents.m3u"

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        MusicPrefs.initialize(context)
        LiveTvFiles.dirPath()?.let { File(it).deleteRecursively() }
        val profile = LiveTvProfile()
        prefs = LiveTvPreferences(profile, InMemoryPrefsStore(), InMemoryPrefsStore())
        guideDb = EpgDatabase(context)
        repository = LiveTvRepository(prefs, guideDb, profile)
    }

    @After
    fun tearDown() {
        guideDb.close()
        LiveTvFiles.dirPath()?.let { File(it).deleteRecursively() }
    }

    private class InMemoryPrefsStore : LiveTvPrefsDataStore {
        private val lock = Any()
        private val state = MutableStateFlow(LiveTvPrefsData(emptyMap()))
        override val data: Flow<LiveTvPrefsData> = state
        override suspend fun edit(transform: (MutableMap<String, Any?>) -> Unit) {
            synchronized(lock) {
                val map = state.value.asMap.toMutableMap()
                transform(map)
                state.value = LiveTvPrefsData(map)
            }
        }
    }

    private suspend fun download(list: PlaylistSource): Boolean = suspendCoroutineUninterceptedOrReturn { continuation ->
        LiveTvRepository::class.java.declaredMethods.single { it.name == "downloadM3u" }.apply { isAccessible = true }
            .invoke(repository, list, file, continuation)
    }

    private fun saved(): String = java.util.zip.GZIPInputStream(LiveTvFiles.readBytes(file)!!.inputStream()).use { it.readBytes().decodeToString() }

    @Test
    fun `the name that works is found and remembered, and an empty answer never replaces the channels`() = runBlocking {
        MockWebServer().use { server ->
            val channels = "#EXTM3U\n#EXTINF:-1,One\nhttp://example.test/1.ts\n"
            var open = true
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setBody(if (open && request.getHeader("User-Agent").orEmpty().startsWith("okhttp/")) channels else "")
            }
            val list = PlaylistSource(id = "p", name = "P", url = server.url("/live").toString())
            prefs.updatePlaylists { listOf(list) }
            assertTrue(download(list))
            assertEquals(channels, saved())
            assertEquals("okhttp/4.12.0", prefs.currentPlaylists().single().fallbackUserAgent)
            open = false
            try {
                download(list)
                fail("An empty answer was saved")
            } catch (_: IllegalStateException) {
            }
            assertEquals(channels, saved())
        }
    }

    /** Only with an address in PLAYLIST_TRY: the real server, over this computer's own network. */
    @Test
    fun `a real address gives channels`() = runBlocking {
        val url = System.getenv("PLAYLIST_TRY").orEmpty()
        assumeTrue(url.isNotEmpty())
        assertTrue(download(PlaylistSource(id = "p", name = "P", url = url)))
        val count = Regex("#EXTINF").findAll(saved()).count()
        println("PLAYLIST_TRY channels: $count")
        assertTrue(count > 0)
    }
}
