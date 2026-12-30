package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.StateFlow

/**
 * Audio on the device and on USB drives.
 *
 * Android asks MediaStore first and walks mounted volumes for files it misses. iOS scans the
 * app's Documents folder (reachable through the Files app and Finder file sharing), so no
 * runtime permission is requested there and [requiredPermission] is empty.
 */
