package com.nuvio.app.features.curio

import com.nuvio.app.core.storage.ProfileScopedKey
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual object CurioStorage {
    private const val stateKey = "state"
    private const val legacyDismissedKey = "dismissed"

    actual fun load(profileId: Int): String? {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.stringForKey(ProfileScopedKey.of(stateKey, profileId))?.let { return it }
        val legacy = defaults.stringForKey(ProfileScopedKey.of(legacyDismissedKey, profileId)) ?: return null
        return """{"dismissed":$legacy}"""
    }

    actual fun save(profileId: Int, payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(
            payload,
            forKey = ProfileScopedKey.of(stateKey, profileId),
        )
    }

    actual fun readFile(name: String): String? =
        NSString.stringWithContentsOfFile("$folder/$name", encoding = NSUTF8StringEncoding, error = null)

    actual fun writeFile(name: String, text: String) {
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = folder,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        NSString.create(string = text).writeToFile("$folder/$name", true, NSUTF8StringEncoding, null)
    }

    actual fun deleteFile(name: String) {
        NSFileManager.defaultManager.removeItemAtPath("$folder/$name", error = null)
    }

    private val folder: String get() = "${NSHomeDirectory()}/Library/Application Support/curio"
}
