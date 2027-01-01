package com.nuvio.app.core.ui

import com.nuvio.app.features.player.PlayerPictureInPictureManager

/** Back on the first page leaves the app as the Home button does: a video that plays goes on in Android's small window. */
actual fun platformExitApp() = PlayerPictureInPictureManager.leaveApp()
