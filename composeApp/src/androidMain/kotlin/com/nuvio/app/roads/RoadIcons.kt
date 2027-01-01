package com.nuvio.app.roads

import android.content.Context
import android.util.Log
import com.nuvio.app.core.network.SharedOkHttpClient
import com.nuvio.app.features.settings.CommunityConfig
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** One icon of the collection, and who drew it. */
@Immutable
data class RoadIcon(val id: String, val by: String, val tags: Set<String>) {
    val name: String = id.substringBefore("-by-").trimEnd { it.isDigit() }.trim('-').ifEmpty { id }.replace('-', ' ')
    internal val words: List<String> = name.split(' ')
}

/** What the collection can be looked through by. [MIXED] is a bit of everything. */
enum class RoadIconGroup(vararg val tags: String) {
    MIXED,
    SPACE("space", "science-fiction", "robot"),
    WEAPONS("weapon", "blade", "gun", "armor", "shield"),
    MONSTERS("creature", "zombie", "vampire", "tentacle"),
    ANIMALS("animal", "mammal", "bird", "reptile", "insect", "fish"),
    SPOOKY("skull", "death", "bone", "poison"),
    MAGIC("medieval-fantasy", "energy", "lightning", "explosion"),
    FACES("mask", "head", "hat"),
    CRIME("police", "ninja", "pirate", "western"),
    VEHICLES("vehicle", "machine"),
    NATURE("nature", "plant", "fire", "sky", "ice", "sea"),
    STAGE("musical-instrument", "cinema", "sound")
}

/** The list of the whole collection: names, artists and tags, without the pictures. */
class RoadIconLibrary internal constructor(val icons: List<RoadIcon>, private val mixed: List<RoadIcon>) {
    private val byId by lazy { icons.associateBy { it.id } }

    operator fun get(id: String): RoadIcon? = byId[id]

    fun of(group: RoadIconGroup): List<RoadIcon> =
        if (group == RoadIconGroup.MIXED) mixed else icons.filter { x -> group.tags.any { it in x.tags } }

    /** Every word has to fit the icon's name or one of its tags; the closest names come first. */
    fun search(query: String): List<RoadIcon> {
        val words = query.lowercase(Locale.ROOT).split(notWord).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return icons.mapNotNull { x ->
            var score = 0
            for (w in words) score += fit(x, w).also { if (it == 0) return@mapNotNull null }
            x to score * 100 - x.name.length
        }.sortedByDescending { it.second }.map { it.first }
    }

    private fun fit(x: RoadIcon, word: String): Int {
        val one = if (word.length > 3 && word.endsWith('s')) word.dropLast(1) else word
        return when {
            x.words.any { it == word || it == one } -> 3
            x.words.any { it.startsWith(one) } -> 2
            x.tags.any { t -> t.split('-').any { it.startsWith(one) } } -> 1
            else -> 0
        }
    }

    companion object {
        private val notWord = Regex("[^\\p{L}\\p{N}]+")

        /** Throws when this isn't the list. An icon that isn't valid is left out. */
        fun parse(text: String): RoadIconLibrary {
            val o = JSONObject(text)
            require(o.getInt("format") == 1)
            val by = o.getJSONArray("by").strings()
            val tags = o.getJSONArray("tags").strings()
            val a = o.getJSONArray("icons")
            val all = (0 until a.length()).map { i ->
                runCatching {
                    val x = a.getJSONArray(i)
                    val t = x.getJSONArray(2)
                    RoadIcon(x.getString(0).also { require(FranchisePackParser.slug.matches(it)) }, by[x.getInt(1)], (0 until t.length()).mapTo(HashSet()) { tags[t.getInt(it)] })
                }.getOrNull()
            }
            require(all.any { it != null })
            val m = o.optJSONArray("mix") ?: JSONArray()
            val icons = all.filterNotNull()
            return RoadIconLibrary(icons, (0 until m.length()).mapNotNull { all.getOrNull(m.optInt(it, -1)) }.ifEmpty { icons })
        }

        private fun JSONArray.strings() = (0 until length()).map(::getString)
    }
}

/**
 * The icons that don't come with the app. They are kept by our own small service (road-maps-server),
 * and one that a road map uses is saved on this phone the first time it is needed.
 */
class RoadIcons internal constructor(private val dir: File, base: String, client: () -> OkHttpClient) {
    constructor(context: Context) : this(
        File(context.filesDir, "road-icons"), CommunityConfig.ROAD_MAPS_URL,
        { SharedOkHttpClient.base.newBuilder().callTimeout(25, TimeUnit.SECONDS).build() }
    )

    private val base = base.trimEnd('/').takeIf { it.isNotEmpty() }?.let { "$it/icons" }
    private val http by lazy(client)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saved = ConcurrentHashMap<String, String>()
    private val saving = ConcurrentHashMap.newKeySet<String>()

    /** Where [id]'s picture is: on this phone when it was saved, the service's otherwise. Null when it can't have one. */
    fun url(id: String): String? {
        saved[id]?.let { return it }
        if (base == null || !FranchisePackParser.slug.matches(id)) return null
        val f = File(dir, "$id.svg")
        if (f.exists()) return ("file://" + f.absolutePath).also { saved[id] = it }
        return "$base/$id.svg"
    }

    /** Saves [id] on this phone, so it also shows without internet. Tried once each time the app runs. */
    fun keep(id: String) {
        val from = url(id) ?: return
        if (from.startsWith("file:") || !saving.add(id)) return
        scope.launch {
            try {
                val svg = get("$id.svg", MAX_ICON)
                require(svg.contains("<svg"))
                write("$id.svg", svg)
            } catch (e: Exception) {
                Log.w(TAG, "An icon wasn't saved: ${e.javaClass.simpleName}")
            }
        }
    }

    /** The saved list, when there is one that is new enough to go by. */
    suspend fun savedLibrary(): RoadIconLibrary? = withContext(Dispatchers.IO) {
        val f = File(dir, LIST)
        if (System.currentTimeMillis() - f.lastModified() !in 0..KEEP_MS) null else runCatching { RoadIconLibrary.parse(f.readText()) }.getOrNull()
    }

    /** The newest list, or the saved one when the service can't be reached. Null without either. */
    suspend fun library(): RoadIconLibrary? = savedLibrary() ?: withContext(Dispatchers.IO) {
        try {
            val text = get(LIST, MAX_LIST)
            RoadIconLibrary.parse(text).also { runCatching { write(LIST, text) } }
        } catch (e: IOException) {
            runCatching { RoadIconLibrary.parse(File(dir, LIST).readText()) }.getOrNull()
        } catch (e: org.json.JSONException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun get(name: String, max: Long): String = http.newCall(Request.Builder().url("$base/$name").build()).execute().use { r ->
        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
        val source = r.body.source()
        if (source.request(max + 1)) throw IOException("Too large")
        source.readUtf8()
    }

    private fun write(name: String, text: String) {
        dir.mkdirs()
        val part = File.createTempFile("part", null, dir)
        part.writeText(text)
        val to = File(dir, name)
        if (!part.renameTo(to)) {
            to.delete()
            if (!part.renameTo(to)) part.delete()
        }
    }

    private companion object {
        const val TAG = "RoadIcons"
        const val LIST = "index.json"
        const val MAX_ICON = 200_000L
        const val MAX_LIST = 2_000_000L
        const val KEEP_MS = 7 * 24 * 60 * 60 * 1000L
    }
}
