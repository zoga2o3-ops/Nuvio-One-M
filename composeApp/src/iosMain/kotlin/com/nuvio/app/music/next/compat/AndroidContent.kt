@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package android.content

import com.nuvio.app.music.next.compat.HideFromSwift

import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Environment
import kotlinx.cinterop.useContents
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIApplication
import platform.UIKit.UIPasteboard
import platform.UIKit.UIScreen
import com.nuvio.app.music.next.synchronized
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlin.reflect.KClass

private const val PREFS_SCOPE = "nuvio_music_next."

private fun documentsDirectory(): String {
    val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String
    return docs?.takeIf { it.isNotBlank() } ?: (NSHomeDirectory().trimEnd('/') + "/Documents")
}

private fun cachesDirectory(): String {
    val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String
    return caches?.takeIf { it.isNotBlank() } ?: (NSHomeDirectory().trimEnd('/') + "/Library/Caches")
}

private fun ensureDirectory(path: String) {
    runCatching {
        NSFileManager.defaultManager.createDirectoryAtPath(
            path = path,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
    }
}

private fun musicFilesDir(): File = File(documentsDirectory()).also { it.mkdirs() }

private fun musicCacheDir(): File = File(cachesDirectory(), "NuvioMusicCache").also { it.mkdirs() }

private fun encodePref(value: Any?): String? = when (value) {
    null -> null
    is String -> "s:$value"
    is Boolean -> if (value) "b:1" else "b:0"
    is Int -> "i:$value"
    is Long -> "l:$value"
    is Float -> "f:$value"
    is Double -> "d:$value"
    is Set<*> -> "set:" + JsonArray(value.mapNotNull { it?.let { item -> JsonPrimitive(item.toString()) } }).toString()
    else -> "s:${value}"
}

private fun decodePref(raw: String): Any? = when {
    raw.startsWith("s:") -> raw.substring(2)
    raw == "b:1" -> true
    raw == "b:0" -> false
    raw.startsWith("i:") -> raw.substring(2).toIntOrNull()
    raw.startsWith("l:") -> raw.substring(2).toLongOrNull()
    raw.startsWith("f:") -> raw.substring(2).toFloatOrNull()
    raw.startsWith("d:") -> raw.substring(2).toDoubleOrNull()
    raw.startsWith("set:") -> runCatching {
        (Json.parseToJsonElement(raw.substring(4)) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet()
    }.getOrNull()
    else -> raw
}

@HideFromSwift
interface SharedPreferences {
    fun getAll(): Map<String, *>
    val all: Map<String, *> get() = getAll()
    fun getString(key: String, defValue: String?): String?
    fun getStringSet(key: String, defValues: Set<String>?): Set<String>?
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getFloat(key: String, defValue: Float): Float
    fun getBoolean(key: String, defValue: Boolean): Boolean
    fun contains(key: String): Boolean
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putStringSet(key: String, values: Set<String>?): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun commit(): Boolean
        fun apply()
    }
}

private class IosSharedPreferences(private val name: String) : SharedPreferences {
    private val prefix = "$PREFS_SCOPE$name."
    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

    private fun allValues(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        val store = defaults()
        val map = store.dictionaryRepresentation()
        for (key in map.keys) {
            val full = key as? String ?: continue
            if (!full.startsWith(prefix)) continue
            val raw = store.stringForKey(full) ?: continue
            out[full.removePrefix(prefix)] = decodePref(raw)
        }
        return out
    }

    override fun getAll(): Map<String, *> = allValues()

    override fun getString(key: String, defValue: String?): String? =
        allValues()[key] as? String ?: defValue

    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? {
        val value = allValues()[key]
        return when (value) {
            is Set<*> -> value.filterIsInstance<String>().toSet()
            else -> defValues
        }
    }

    override fun getInt(key: String, defValue: Int): Int = (allValues()[key] as? Number)?.toInt() ?: defValue
    override fun getLong(key: String, defValue: Long): Long = (allValues()[key] as? Number)?.toLong() ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = (allValues()[key] as? Number)?.toFloat() ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = (allValues()[key] as? Boolean) ?: defValue
    override fun contains(key: String): Boolean = allValues().containsKey(key)

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    private inner class EditorImpl : SharedPreferences.Editor {
        private var clearAll = false
        private val changes = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()

        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            changes[key] = value
            removals.remove(key)
            return this
        }
        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor {
            changes[key] = values
            removals.remove(key)
            return this
        }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor { changes[key] = value; removals.remove(key); return this }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor { changes[key] = value; removals.remove(key); return this }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor { changes[key] = value; removals.remove(key); return this }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor { changes[key] = value; removals.remove(key); return this }
        override fun remove(key: String): SharedPreferences.Editor {
            changes.remove(key)
            removals.add(key)
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            clearAll = true
            changes.clear()
            removals.clear()
            return this
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            val store = defaults()
            if (clearAll) {
                for (key in store.dictionaryRepresentation().keys) {
                    val full = key as? String ?: continue
                    if (full.startsWith(prefix)) store.removeObjectForKey(full)
                }
            }
            for (key in removals) store.removeObjectForKey(prefix + key)
            for ((key, value) in changes) {
                val encoded = encodePref(value)
                if (encoded == null) store.removeObjectForKey(prefix + key)
                else store.setObject(encoded, forKey = prefix + key)
            }
            store.synchronize()
        }
    }
}

private val prefsByName = HashMap<String, IosSharedPreferences>()

internal fun iosSharedPreferences(name: String): SharedPreferences =
    synchronized(prefsByName) { prefsByName.getOrPut(name) { IosSharedPreferences(name) } }

@HideFromSwift
class DisplayMetrics {
    val widthPixels: Int
        get() = (UIScreen.mainScreen.bounds.useContents { size.width } * UIScreen.mainScreen.scale).toInt().coerceAtLeast(1)
    val heightPixels: Int
        get() = (UIScreen.mainScreen.bounds.useContents { size.height } * UIScreen.mainScreen.scale).toInt().coerceAtLeast(1)
    val density: Float get() = UIScreen.mainScreen.scale.toFloat()
    val densityDpi: Int get() = (density * 160f).toInt()
    val widthPixelsCompat: Int get() = widthPixels
}

@HideFromSwift
class Resources {
    val displayMetrics: DisplayMetrics = DisplayMetrics()
    fun getString(id: Int): String = ""
    fun getString(id: Int, vararg args: Any?): String = ""
    fun getDimension(id: Int): Float = 0f
}

@HideFromSwift
class AssetManager(private val context: Context) {
    fun open(fileName: String): InputStream {
        val bundle = NSBundle.mainBundle
        val name = fileName.substringAfterLast('/')
        val dir = fileName.substringBeforeLast('/', "")
        val path = bundle.pathForResource(name.substringBeforeLast('.', name), name.substringAfterLast('.', ""), dir.ifBlank { null })
        if (path != null) return runCatching { File(path).inputStream() }.getOrElse { ByteArrayInputStream(ByteArray(0)) }
        val local = File(File(context.filesDir, "assets"), fileName)
        if (local.exists) return local.inputStream()
        return ByteArrayInputStream(ByteArray(0))
    }
}

@HideFromSwift
class Cursor(private val values: List<Map<String, String>>) : java.io.Closeable {
    private var index = -1
    fun moveToFirst(): Boolean { index = 0; return values.isNotEmpty() }
    fun moveToNext(): Boolean { index++; return index in values.indices }
    fun getString(columnIndex: Int): String = getString(columns[columnIndex])
    fun getString(columnName: String): String = current()[columnName] ?: ""
    fun getColumnIndex(name: String): Int = columns.indexOf(name)
    private val columns: List<String> get() = values.firstOrNull()?.keys?.toList() ?: emptyList()
    private fun current(): Map<String, String> = values.getOrNull(index) ?: emptyMap()
    override fun close() {}
}

@HideFromSwift
class AssetFileDescriptor(private val lengthValue: Long) : java.io.Closeable {
    val length: Long get() = lengthValue
    override fun close() {}
}

@HideFromSwift
class ContentResolver(private val context: Context) {
    fun openInputStream(uri: Uri): InputStream? {
        val path = uri.path ?: return null
        val file = File(path)
        return if (file.exists) file.inputStream() else null
    }
    fun getType(uri: Uri): String? = java.net.URLConnection.guessContentTypeFromName(uri.path.orEmpty().substringAfterLast('/'))
    fun openAssetFileDescriptor(uri: Uri, mode: String): AssetFileDescriptor? {
        val path = uri.path ?: return null
        val file = File(path)
        return if (file.exists) AssetFileDescriptor(file.length()) else null
    }
    fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        val path = uri.path ?: return null
        val name = path.substringAfterLast('/')
        val column = projection?.firstOrNull() ?: "display_name"
        return Cursor(listOf(mapOf(column to name)))
    }
}

@HideFromSwift
class PackageManager {
    fun hasSystemFeature(name: String): Boolean = false
    fun getPackageInfo(packageName: String, flags: Int): Any? = null
    companion object {
        const val FEATURE_LEANBACK = "android.software.leanback"
        const val PERMISSION_GRANTED = 0
    }
}

@HideFromSwift
class Intent {
    var action: String? = null
    var data: Uri? = null
    var flags: Int = 0
    private val extras = HashMap<String, Any?>()

    constructor()
    constructor(action: String) { this.action = action }
    constructor(action: String, uri: Uri?) { this.action = action; data = uri }
    constructor(context: Context, cls: Any) { }
    constructor(context: Context, cls: KClass<*>) { }

    val dataString: String? get() = data?.toString()
    fun setData(uri: Uri?): Intent { data = uri; return this }
    fun addFlags(flags: Int): Intent { this.flags = this.flags or flags; return this }
    fun putExtra(key: String, value: Any?): Intent { extras[key] = value; return this }
    fun putExtra(key: String, value: String?): Intent { extras[key] = value; return this }
    fun putExtra(key: String, value: Boolean): Intent { extras[key] = value; return this }
    fun putExtra(key: String, value: Int): Intent { extras[key] = value; return this }
    fun putExtra(key: String, value: Long): Intent { extras[key] = value; return this }
    fun getStringExtra(key: String): String? = extras[key] as? String
    fun getBooleanExtra(key: String, defaultValue: Boolean): Boolean = extras[key] as? Boolean ?: defaultValue
    fun getIntExtra(key: String, defaultValue: Int): Int = extras[key] as? Int ?: defaultValue

    companion object {
        const val ACTION_VIEW = "android.intent.action.VIEW"
        const val ACTION_SEND = "android.intent.action.SEND"
        const val EXTRA_TEXT = "android.intent.extra.TEXT"
        const val FLAG_ACTIVITY_NEW_TASK = 0x10000000
        const val FLAG_ACTIVITY_CLEAR_TOP = 0x04000000
        fun createChooser(target: Intent, title: CharSequence?): Intent = target
    }
}

@HideFromSwift
class ClipData private constructor(private val items: List<Item>) {
    class Item(val text: String?) {
        fun coerceToText(context: Context): CharSequence? = text
        fun getText(): CharSequence? = text
    }
    val itemCount: Int get() = items.size
    fun getItemAt(index: Int): Item = items.getOrElse(index) { Item(null) }
    companion object {
        fun newPlainText(label: CharSequence?, text: CharSequence?): ClipData =
            ClipData(listOf(Item(text?.toString())))
    }
}

@HideFromSwift
class ClipboardManager {
    val primaryClip: ClipData?
        get() = UIPasteboard.generalPasteboard.string?.let {
            ClipData.newPlainText("", it)
        }
    fun setPrimaryClip(clip: ClipData) {
        UIPasteboard.generalPasteboard.string = clip.getItemAt(0).text
    }
    fun clearPrimaryClip() {
        UIPasteboard.generalPasteboard.string = ""
    }
}

@HideFromSwift
interface ComponentCallbacks {
    fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
    fun onLowMemory() {}
}

@HideFromSwift
open class Context internal constructor() {
    val applicationContext: Context get() = this
    val filesDir: File get() = musicFilesDir()
    val noBackupFilesDir: File get() = File(filesDir, "no_backup").also { it.mkdirs() }
    val cacheDir: File get() = musicCacheDir()
    val packageName: String get() = NSBundle.mainBundle.bundleIdentifier ?: "com.nuvio.app"
    val resources: Resources get() = Resources()
    val assets: AssetManager get() = AssetManager(this)
    val contentResolver: ContentResolver get() = ContentResolver(this)
    val packageManager: PackageManager get() = PackageManager()

    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = iosSharedPreferences(name)
    fun deleteSharedPreferences(name: String): Boolean {
        val prefs = iosSharedPreferences(name)
        prefs.edit().clear().commit()
        return true
    }
    fun getExternalFilesDir(type: String?): File {
        val dir = if (type == Environment.DIRECTORY_MUSIC) File(filesDir, "MusicDownloads") else File(filesDir, type ?: "external")
        dir.mkdirs()
        return dir
    }
    fun getExternalFilesDirs(type: String?): Array<File> = arrayOf(getExternalFilesDir(type))
    fun getExternalCacheDir(): File = File(cacheDir, "external").also { it.mkdirs() }
    fun getDir(name: String, mode: Int): File = File(filesDir, "app_$name").also { it.mkdirs() }
    fun getString(resId: Int): String = ""
    fun getString(resId: Int, vararg args: Any?): String = ""
    fun checkSelfPermission(permission: String): Int = PackageManager.PERMISSION_GRANTED
    fun startActivity(intent: Intent) {
        val url = intent.dataString
        if (!url.isNullOrBlank()) {
            runCatching { NSURL.URLWithString(url)?.let { UIApplication.sharedApplication.openURL(it) } }
        }
    }
    fun registerReceiver(receiver: Any?, filter: IntentFilter): Intent? = null
    fun unregisterReceiver(receiver: Any?) {}
    fun getSystemService(name: String): Any? = when (name) {
        AUDIO_SERVICE -> AudioManager()
        CLIPBOARD_SERVICE -> ClipboardManager()
        CONNECTIVITY_SERVICE -> ConnectivityManager(this)
        UI_MODE_SERVICE -> android.app.UiModeManager()
        WIFI_SERVICE -> WifiManager()
        else -> null
    }
    fun registerComponentCallbacks(callbacks: ComponentCallbacks) {}
    fun unregisterComponentCallbacks(callbacks: ComponentCallbacks) {}

    companion object {
        const val MODE_PRIVATE = 0
        const val MODE_APPEND = 0x8000
        const val AUDIO_SERVICE = "audio"
        const val CLIPBOARD_SERVICE = "clipboard"
        const val CONNECTIVITY_SERVICE = "connectivity"
        const val UI_MODE_SERVICE = "uimode"
        const val WIFI_SERVICE = "wifi"
        const val NOTIFICATION_SERVICE = "notification"
        const val VIBRATOR_SERVICE = "vibrator"
        const val POWER_SERVICE = "power"
        const val ACTIVITY_SERVICE = "activity"
        internal val instance = Context()
    }
}

@HideFromSwift
class IntentFilter

@HideFromSwift
fun musicAppContext(): Context = Context.instance

