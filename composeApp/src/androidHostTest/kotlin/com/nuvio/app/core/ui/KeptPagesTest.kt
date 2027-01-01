package com.nuvio.app.core.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeptPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private var pages by mutableStateOf(emptyList<String>())
    private lateinit var list: LazyListState

    private fun scrollTo(row: Int) {
        compose.runOnIdle { runBlocking { list.scrollToItem(row) } }
        compose.waitForIdle()
    }

    private fun go(vararg to: String): Int {
        compose.runOnIdle { pages = to.toList() }
        compose.waitForIdle()
        return compose.runOnIdle { list.firstVisibleItemIndex }
    }

    @Test
    fun goingBackLandsWhereYouWere() {
        compose.setContent {
            KeptPages(pages) {
                list = rememberLazyListState()
                LazyColumn(Modifier.height(200.dp), list) { items(100) { Box(Modifier.height(40.dp)) } }
            }
        }
        compose.waitForIdle()
        scrollTo(40)
        assertEquals(0, go("list"))
        scrollTo(25)
        assertEquals(0, go("list", "guide"))
        assertEquals(25, go("list"))
        assertEquals(40, go())
        // Opened again: from the top, and the front page still has its place.
        assertEquals(0, go("list"))
        assertEquals(40, go())
    }
}
