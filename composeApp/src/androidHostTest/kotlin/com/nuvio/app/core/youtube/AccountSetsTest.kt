package com.nuvio.app.youtube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** OneTube and Music each keep their own sign-in, whatever the shared engine holds. */
class AccountSetsTest {
    private val saved = HashMap<String, String>()
    private var held = NONE
    private val store = object : AccountSets.Store {
        override fun get(key: String) = saved[key]
        override fun put(vararg values: Pair<String, String>) { saved.putAll(values) }
    }
    private val engine = object : AccountSets.Engine {
        override fun export() = held
        override fun import(blob: String) { held = blob }
        override fun clear() { held = NONE }
        override fun selectFirstIfNone() = Unit
    }

    private fun launch() = AccountSets(store, engine)

    @Test
    fun whoWasSignedInBeforeStaysSignedInToBoth() {
        held = "shared"
        val sets = launch()
        sets.ensure(ONETUBE)
        assertEquals("shared", held)
        sets.ensure(MUSIC)
        assertEquals("shared", held)
    }

    @Test
    fun signingInOrOutOfOneLeavesTheOther() {
        held = "shared"
        val sets = launch()
        sets.changing(MUSIC) { held = "music" }
        sets.ensure(ONETUBE)
        assertEquals("shared", held)
        sets.changing(ONETUBE) { held = NONE }
        sets.ensure(MUSIC)
        assertEquals("music", held)
        sets.ensure(ONETUBE)
        assertEquals(NONE, held)
    }

    @Test
    fun anEngineThatHasNotLoadedYetNeverSignsAnybodyOut() {
        saved += mapOf("active" to MUSIC, "blob_music" to "music", "blob_onetube" to "onetube")
        launch().ensure(ONETUBE)
        assertEquals("onetube", held)
        assertEquals("music", saved["blob_music"])

        held = NONE
        val sets = launch()
        sets.ensure(ONETUBE)
        assertEquals("onetube", held)
        held = NONE
        sets.save(ONETUBE)
        assertEquals("onetube", saved["blob_onetube"])
        assertTrue(sets.restore(ONETUBE))
        assertEquals("onetube", held)
    }

    @Test
    fun nothingSavedMeansNothingToRestore() {
        assertFalse(launch().restore(MUSIC))
    }

    @Test
    fun aReadThatTheOtherPartInterruptedIsDoneAgain() {
        saved += mapOf("active" to MUSIC, "blob_music" to "music", "blob_onetube" to "onetube")
        held = "music"
        val sets = launch()
        var tries = 0
        val seen = sets.reading(MUSIC) {
            if (tries++ == 0) sets.ensure(ONETUBE)
            held
        }
        assertEquals("music", seen)
        assertEquals(2, tries)
        assertFailsWith<IllegalStateException> {
            sets.reading(MUSIC) { sets.ensure(ONETUBE); held }
        }
    }

    @Test
    fun switchingThereAndBackIsNoticed() {
        val sets = launch()
        val mark = sets.mark(MUSIC)
        assertTrue(sets.stillHeld(mark))
        sets.ensure(ONETUBE)
        sets.ensure(MUSIC)
        assertFalse(sets.stillHeld(mark))
    }

    @Test
    fun watchProgressPlaces() {
        assertEquals("", OneTubeAccountData.newSlot(emptyList()))
        assertEquals("o1", OneTubeAccountData.newSlot(listOf("", "a2")))
        assertEquals("o2", OneTubeAccountData.newSlot(listOf("", "o1")))
        val main = OneTubeAccountData.identityOf(null, "A@x.test", "Sam")
        assertEquals(main, OneTubeAccountData.identityOf("", " a@x.test ", "Renamed"))
        assertNotEquals(main, OneTubeAccountData.identityOf("page", "a@x.test", "Sam"))
        assertEquals(null, OneTubeAccountData.identityOf(null, null, " "))
    }

    private companion object {
        const val NONE = " "
        const val ONETUBE = "onetube"
        const val MUSIC = "music"
    }
}
