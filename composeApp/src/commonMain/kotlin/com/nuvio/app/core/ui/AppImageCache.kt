package com.nuvio.app.core.ui

import coil3.ImageLoader
import kotlin.concurrent.Volatile

/**
 * Holds the shared Coil loader so memory-pressure handling can release decoded artwork.
 * Used on 2 GB-class devices before Home redraws its rows after playback.
 */
internal object AppImageCache {
    @Volatile
    private var loader: ImageLoader? = null

    fun attach(imageLoader: ImageLoader) {
        loader = imageLoader
    }

    fun trimMemory() {
        runCatching { loader?.memoryCache?.clear() }
    }
}
