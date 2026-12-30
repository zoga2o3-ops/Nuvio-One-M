package com.nuvio.app.music

/** No output capability probe on iOS yet; report not lossless-capable. */
internal fun ensureLosslessOutputWatcher() = Unit

internal fun currentLosslessOutputState(): MusicLosslessOutput.State =
    MusicLosslessOutput.State()
