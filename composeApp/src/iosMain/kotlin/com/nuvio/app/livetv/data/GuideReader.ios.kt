package com.nuvio.app.livetv.data

// Keep using the existing platform decoder.
internal actual fun openGuideReader(path: String, progress: ((Long) -> Unit)?): GuideReader? = null
