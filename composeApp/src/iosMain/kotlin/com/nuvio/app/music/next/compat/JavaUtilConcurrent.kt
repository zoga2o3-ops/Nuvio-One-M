@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.util.concurrent

import com.nuvio.app.music.next.compat.HideFromSwift

import com.nuvio.app.music.next.Runnable
import com.nuvio.app.music.next.System
import com.nuvio.app.music.next.Thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@HideFromSwift
class ConcurrentHashMap<K, V> : MutableMap<K, V> by LinkedHashMap<K, V>() {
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
    fun remove(key: K, value: V): Boolean {
        val existing = this[key]
        if (existing != value) return false
        this.remove(key)
        return true
    }
    fun compute(key: K, remappingFunction: (K, V?) -> V?): V? {
        val next = remappingFunction(key, this[key])
        if (next == null) this.remove(key) else this[key] = next
        return next
    }
    fun merge(key: K, value: V, remappingFunction: (V, V) -> V): V {
        val next = this[key]?.let { remappingFunction(it, value) } ?: value
        this[key] = next
        return next
    }
    companion object {
        fun <K> newKeySet(): MutableSet<K> = LinkedHashSet()
    }
}

@HideFromSwift
class CopyOnWriteArrayList<E> : MutableList<E> by ArrayList<E>() {
    fun addIfAbsent(element: E): Boolean = if (contains(element)) false else add(element)
}

@HideFromSwift
object Executors {
    fun newSingleThreadScheduledExecutor(threadFactory: ((Runnable) -> Thread)? = null): ScheduledExecutorService =
        ScheduledExecutorService(threadFactory)
    fun newSingleThreadExecutor(threadFactory: ((Runnable) -> Thread)? = null): ScheduledExecutorService =
        ScheduledExecutorService(threadFactory)
    fun newFixedThreadPool(threads: Int): ScheduledExecutorService = ScheduledExecutorService(null)
}

@HideFromSwift
class ScheduledFuture<V>(private val job: Job) {
    var isDone: Boolean = false
        internal set
    var isCancelled: Boolean = false
        private set
    fun cancel(mayInterruptIfRunning: Boolean = false): Boolean {
        if (isDone || isCancelled) return false
        isCancelled = true
        job.cancel()
        return true
    }
    fun get(): V? = null
}

@HideFromSwift
class ScheduledExecutorService(private val threadFactory: ((Runnable) -> Thread)? = null) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    fun execute(command: Runnable) {
        val thread = threadFactory?.invoke(command)
        if (thread != null) thread.start() else scope.launch { command.run() }
    }
    fun submit(command: Runnable): ScheduledFuture<*> {
        val job = scope.launch { command.run() }
        return ScheduledFuture<Any?>(job)
    }
    fun schedule(command: Runnable, delayMs: Long, unit: TimeUnit): ScheduledFuture<*> {
        val futureRef = arrayOfNulls<ScheduledFuture<*>>(1)
        val job = scope.launch {
            delay(unit.toMillis(delayMs))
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
    fun shutdown() {}
    fun shutdownNow(): MutableList<Runnable> = ArrayList()
}

@HideFromSwift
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

@HideFromSwift
class CountDownLatch(count: Int) {
    private var count = count
    private val lock = Any()
    fun countDown() {
        if (this.count > 0) this.count--
    }
    fun getCount(): Long = count.toLong()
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
