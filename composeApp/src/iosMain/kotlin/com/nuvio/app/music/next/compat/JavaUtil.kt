@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.util

import com.nuvio.app.music.next.Runnable
import com.nuvio.app.music.next.System
import com.nuvio.app.music.next.Thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.languageCode
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.NSUUID
import platform.Foundation.UUIDString
import platform.posix.usleep
import kotlin.io.encoding.Base64 as KotlinBase64
import kotlin.io.encoding.ExperimentalEncodingApi

class Locale private constructor(val language: String, private val tag: String) {
    val languageTag: String get() = tag
    fun toLanguageTag(): String = tag
    override fun toString(): String = tag
    override fun equals(other: Any?): Boolean = other is Locale && other.tag == tag
    override fun hashCode(): Int = tag.hashCode()

    companion object {
        val ROOT = Locale("", "")
        val US = Locale("en", "en-US")
        val UK = Locale("en", "en-GB")
        val ENGLISH = Locale("en", "en")
        fun getDefault(): Locale {
            val locale = NSLocale.currentLocale
            val code = locale.languageCode ?: "en"
            return Locale(code, code)
        }
        fun forLanguageTag(tag: String): Locale {
            val clean = tag.trim().replace('_', '-')
            return Locale(clean.substringBefore('-'), clean)
        }
    }
}

class UUID private constructor(private val value: String) {
    override fun toString(): String = value
    override fun equals(other: Any?): Boolean = other is UUID && other.value == value
    override fun hashCode(): Int = value.hashCode()
    companion object {
        fun randomUUID(): UUID = UUID(NSUUID().UUIDString.lowercase())
        fun fromString(value: String): UUID = UUID(value)
    }
}

class Date(private val millis: Long = System.currentTimeMillis()) {
    fun getTime(): Long = millis
    fun toInstant(): java.time.Instant = java.time.Instant.ofEpochMilli(millis)
    override fun toString(): String = millis.toString()
}

object Collections {
    fun <K, V> synchronizedMap(map: MutableMap<K, V>): MutableMap<K, V> = map
    fun <T> synchronizedSet(set: MutableSet<T>): MutableSet<T> = set
    fun <T> synchronizedList(list: MutableList<T>): MutableList<T> = list
    fun <T> synchronizedCollection(list: MutableCollection<T>): MutableCollection<T> = list
}

class ConcurrentHashMap<K, V> : MutableMap<K, V> by LinkedHashMap() {
    fun computeIfAbsent(key: K, mappingFunction: (K) -> V): V {
        val existing = this[key]
        if (existing != null) return existing
        val value = mappingFunction(key)
        this[key] = value
        return value
    }
    fun putIfAbsent(key: K, value: V): V? {
        val existing = this[key]
        if (existing == null) this[key] = value
        return existing
    }
    companion object {
        fun <K> newKeySet(): MutableSet<K> = LinkedHashSet()
    }
}

class CopyOnWriteArrayList<E> : MutableList<E> by ArrayList() {
    fun addIfAbsent(element: E): Boolean = if (contains(element)) false else add(element)
}

object Executors {
    fun newSingleThreadScheduledExecutor(threadFactory: ((Runnable) -> Thread)? = null): ScheduledExecutorService =
        ScheduledExecutorService(threadFactory)
}

class ScheduledFuture<V>(private val job: Job) {
    var isDone: Boolean = false
        internal set
    var isCancelled: Boolean = false
        private set
    fun cancel(mayInterruptIfRunning: Boolean): Boolean {
        if (isDone || isCancelled) return false
        isCancelled = true
        job.cancel()
        return true
    }
    fun get(): V? = null
}

class ScheduledExecutorService(private val threadFactory: ((Runnable) -> Thread)?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    fun execute(command: Runnable) {
        val thread = threadFactory?.invoke(command)
        if (thread != null) thread.start() else scope.launch { command.run() }
    }
    fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
        val futureRef = arrayOfNulls<ScheduledFuture<*>>(1)
        val job = scope.launch {
            delay(unit.toMillis(delay))
            try {
                command.run()
            } finally {
                futureRef[0]?.isDone = true
            }
        }
        val future = ScheduledFuture<Any?>(job)
        futureRef[0] = future
        return future
    }
    fun shutdownNow(): MutableList<Runnable> = ArrayList()
}

enum class TimeUnit {
    NANOSECONDS, MICROSECONDS, MILLISECONDS, SECONDS, MINUTES, HOURS, DAYS;
    fun toMillis(duration: Long): Long = when (this) {
        NANOSECONDS -> duration / 1_000_000L
        MICROSECONDS -> duration / 1_000L
        MILLISECONDS -> duration
        SECONDS -> duration * 1_000L
        MINUTES -> duration * 60_000L
        HOURS -> duration * 3_600_000L
        DAYS -> duration * 86_400_000L
    }
    fun toSeconds(duration: Long): Long = when (this) {
        NANOSECONDS -> duration / 1_000_000_000L
        MICROSECONDS -> duration / 1_000_000L
        MILLISECONDS -> duration / 1_000L
        SECONDS -> duration
        MINUTES -> duration * 60L
        HOURS -> duration * 3_600L
        DAYS -> duration * 86_400L
    }
    fun sleep(timeout: Long) {
        Thread.sleep(toMillis(timeout))
    }
}

class CountDownLatch(count: Int) {
    private var count = count
    private val lock = Any()
    fun countDown() = synchronized(lock) {
        if (count > 0) count--
    }
    fun getCount(): Long = synchronized(lock) { count.toLong() }
    fun await(): Unit {
        while (getCount() > 0L) Thread.sleep(2)
    }
    fun await(timeout: Long, unit: TimeUnit): Boolean {
        val deadline = System.currentTimeMillis() + unit.toMillis(timeout)
        while (getCount() > 0L) {
            if (System.currentTimeMillis() >= deadline) return false
            Thread.sleep(2)
        }
        return true
    }
}

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8

    @OptIn(ExperimentalEncodingApi::class)
    fun encodeToString(input: ByteArray, flags: Int): String {
        val padded = flags and NO_PADDING == 0
        val url = flags and URL_SAFE != 0
        val encoder = if (url) KotlinBase64.UrlSafe else KotlinBase64.Default
        val raw = encoder.encode(input)
        return if (padded) raw else raw.trimEnd('=')
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun decode(str: String, flags: Int): ByteArray {
        val url = flags and URL_SAFE != 0
        val encoder = if (url) KotlinBase64.UrlSafe else KotlinBase64.Default
        val normalized = str.trim().let { s ->
            val pad = (4 - s.length % 4) % 4
            s + "=".repeat(pad)
        }
        return encoder.decode(normalized)
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun encode(input: ByteArray, flags: Int): String = encodeToString(input, flags)

    fun getEncoder(): Encoder = Encoder()
    fun getUrlEncoder(): Encoder = Encoder()
    fun getDecoder(): Decoder = Decoder()
    fun getUrlDecoder(): Decoder = Decoder()

    class Encoder {
        @OptIn(ExperimentalEncodingApi::class)
        fun encodeToString(input: ByteArray): String = KotlinBase64.Default.encode(input)
        @OptIn(ExperimentalEncodingApi::class)
        fun encode(input: ByteArray): ByteArray = KotlinBase64.Default.encode(input)
        fun withoutPadding(): Encoder = this
    }

    class Decoder {
        @OptIn(ExperimentalEncodingApi::class)
        fun decode(input: String): ByteArray = KotlinBase64.Default.decode(input)
        fun decode(input: ByteArray): ByteArray = decode(input.decodeToString())
    }

    object UrlSafe {
        @OptIn(ExperimentalEncodingApi::class)
        fun encode(input: ByteArray): String = KotlinBase64.UrlSafe.encode(input)
        @OptIn(ExperimentalEncodingApi::class)
        fun decode(input: String): ByteArray = KotlinBase64.UrlSafe.decode(input)
    }
}

