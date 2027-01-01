package com.nuvio.app.roads

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class RoadIconsTest {
    @get:Rule val folder = TemporaryFolder()
    private val list = """{"format":1,"by":["Lorc","Skoll"],"tags":["blade","space","weapon"],"icons":[
        ["broadsword",0,[0,2]],["cat",1,[]],["catapult",0,[2]],["bat-by-skoll",1,[]],["snowflake-1",0,[]],["../bad",0,[]],["ringed-planet",0,[1]],["sword-hilt",0,[0]]],"mix":[6,1,5,99]}"""
    @Volatile private var asked = 0
    private var online = true

    private fun icons(body: (String) -> String?) = RoadIcons(folder.root, "https://icons.example/", { OkHttpClient.Builder().addInterceptor(Interceptor { c ->
        synchronized(folder) { asked++ }
        if (!online) throw IOException("offline")
        val b = body(c.request().url.encodedPath)
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (b == null) 404 else 200).message("x").body(b.orEmpty().toResponseBody()).build()
    }).build() })

    private fun waitFor(what: () -> Boolean) { repeat(100) { if (what()) return; Thread.sleep(20) }; assertTrue("too slow", what()) }

    @Test fun readsTheListAndLeavesOutWhatIsNotValid() {
        val l = RoadIconLibrary.parse(list)
        assertEquals(7, l.icons.size)
        assertEquals(listOf("ringed-planet", "cat"), l.of(RoadIconGroup.MIXED).map { it.id })
        assertEquals(listOf("broadsword", "catapult", "sword-hilt"), l.of(RoadIconGroup.WEAPONS).map { it.id })
        assertEquals("bat", l["bat-by-skoll"]!!.name)
        assertEquals("snowflake", l["snowflake-1"]!!.name)
        assertEquals("Skoll", l["cat"]!!.by)
    }

    @Test fun searchPutsTheClosestNamesFirst() {
        val l = RoadIconLibrary.parse(list)
        assertEquals(listOf("cat", "catapult"), l.search("Cats").map { it.id })
        assertEquals(listOf("sword-hilt"), l.search("swords").map { it.id })
        assertEquals(listOf("sword-hilt"), l.search("sword blade").map { it.id })
        assertTrue(l.search("zebra").isEmpty())
        assertTrue(l.search("  ").isEmpty())
    }

    @Test fun anIconIsSavedOnceAndThenUsedFromHere() {
        val i = icons { if (it == "/icons/cat.svg") "<svg/>" else null }
        assertEquals("https://icons.example/icons/cat.svg", i.url("cat"))
        i.keep("cat")
        i.keep("cat")
        waitFor { File(folder.root, "cat.svg").exists() }
        assertTrue(i.url("cat")!!.startsWith("file://"))
        assertEquals(1, asked)
        assertNull(i.url("../cat"))
    }

    @Test fun somethingElseIsNeverSavedAsAnIcon() {
        val i = icons { if (it.endsWith("page.svg")) "<html>" else null }
        i.keep("page")
        i.keep("gone")
        waitFor { asked == 2 }
        Thread.sleep(100)
        assertEquals("https://icons.example/icons/page.svg", i.url("page"))
        assertFalse(File(folder.root, "gone.svg").exists())
    }

    @Test fun anOldListStillWorksWithoutInternet() = runBlocking {
        val i = icons { list }
        assertNotNull(i.library())
        assertNotNull(i.library())
        assertEquals(1, asked)
        online = false
        File(folder.root, "index.json").setLastModified(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)
        assertNotNull(i.library())
        File(folder.root, "index.json").delete()
        assertNull(i.library())
    }

    @Test fun everyIconInTheBuilderComesWithTheApp() {
        assertEquals(72, RoadDraft.ICONS.toSet().size)
        for (e in RoadDraft.ICONS) assertTrue(e, File("src/androidMain/assets/franchises/emblems/$e.svg").exists())
    }
}
