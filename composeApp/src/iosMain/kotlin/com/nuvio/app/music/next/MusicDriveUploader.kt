package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

typealias MusicDriveSignIn = com.nuvio.app.music.MusicDriveSignIn
typealias MusicDriveState = com.nuvio.app.music.MusicDriveState

/**
 * iOS facade over the existing Google Drive uploader in the original Music stack.
 *
 * The iOS implementation already stores its tokens in NSUserDefaults under the same keys as
 * Android, runs the device-code OAuth flow through [com.nuvio.app.core.drive.GoogleDriveClient]
 * and uploads the tracks of [LocalMusicRepository]. The new Music screens only need the
 * context-taking API of the Android uploader, which this object adapts.
 */
@HideFromSwift
object MusicDriveUploader {
    val state: StateFlow<MusicDriveState> get() = com.nuvio.app.music.MusicDriveUploader.state

    fun init(context: Context) {
        com.nuvio.app.music.MusicDriveUploader.init()
    }

    fun connect(context: Context) {
        com.nuvio.app.music.MusicDriveUploader.connect()
    }

    fun cancelSignIn() {
        com.nuvio.app.music.MusicDriveUploader.cancelSignIn()
    }

    fun disconnect() {
        com.nuvio.app.music.MusicDriveUploader.disconnect()
    }

    fun uploadAll(context: Context) {
        com.nuvio.app.music.MusicDriveUploader.uploadAll()
    }
}
