package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

/**
 * Shows the last of [pages], and remembers how far the ones under it were scrolled: going back
 * lands where you were. A page that was closed starts at its top the next time it opens.
 */
@Composable
internal fun KeptPages(pages: List<String>, content: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    val kept = remember { mutableSetOf<String>() }
    // The front page is the empty path, every page on top of it adds its name.
    val path = pages.joinToString("/", prefix = "/")
    LaunchedEffect(path) {
        val under = pages.indices.mapTo(hashSetOf(path)) { pages.take(it).joinToString("/", prefix = "/") }
        kept.filter { it !in under }.forEach { holder.removeState(it); kept.remove(it) }
        kept += path
    }
    holder.SaveableStateProvider(path) { content() }
}
