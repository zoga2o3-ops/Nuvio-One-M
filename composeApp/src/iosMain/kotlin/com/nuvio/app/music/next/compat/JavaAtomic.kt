package java.util.concurrent.atomic

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
class AtomicBoolean(initial: Boolean = false) {
    private var value = initial
    fun get(): Boolean = value
    fun set(newValue: Boolean) { value = newValue }
    fun lazySet(newValue: Boolean) { value = newValue }
    fun compareAndSet(expect: Boolean, update: Boolean): Boolean {
        if (value == expect) { value = update; return true }
        return false
    }
    fun getAndSet(newValue: Boolean): Boolean { val old = value; value = newValue; return old }
    override fun toString(): String = value.toString()
}

@HideFromSwift
class AtomicInteger(initial: Int = 0) {
    private var value = initial
    fun get(): Int = value
    fun set(newValue: Int) { value = newValue }
    fun lazySet(newValue: Int) { value = newValue }
    fun compareAndSet(expect: Int, update: Int): Boolean {
        if (value == expect) { value = update; return true }
        return false
    }
    fun getAndSet(newValue: Int): Int { val old = value; value = newValue; return old }
    fun incrementAndGet(): Int = ++value
    fun getAndIncrement(): Int = value++
    fun decrementAndGet(): Int = --value
    fun getAndDecrement(): Int = value--
    fun addAndGet(delta: Int): Int { value += delta; return value }
    fun getAndAdd(delta: Int): Int { val old = value; value += delta; return old }
    override fun toString(): String = value.toString()
}

@HideFromSwift
class AtomicLong(initial: Long = 0L) {
    private var value = initial
    fun get(): Long = value
    fun set(newValue: Long) { value = newValue }
    fun lazySet(newValue: Long) { value = newValue }
    fun compareAndSet(expect: Long, update: Long): Boolean {
        if (value == expect) { value = update; return true }
        return false
    }
    fun getAndSet(newValue: Long): Long { val old = value; value = newValue; return old }
    fun incrementAndGet(): Long = ++value
    fun getAndIncrement(): Long = value++
    fun decrementAndGet(): Long = --value
    fun getAndDecrement(): Long = value--
    fun addAndGet(delta: Long): Long { value += delta; return value }
    fun getAndAdd(delta: Long): Long { val old = value; value += delta; return old }
    override fun toString(): String = value.toString()
}

@HideFromSwift
class AtomicReference<T>(private var value: T? = null) {
    fun get(): T? = value
    fun set(newValue: T?) { value = newValue }
    fun lazySet(newValue: T?) { value = newValue }
    fun compareAndSet(expect: T?, update: T?): Boolean {
        if (value == expect) { value = update; return true }
        return false
    }
    fun getAndSet(newValue: T?): T? { val old = value; value = newValue; return old }
}

@HideFromSwift
class AtomicReferenceArray<T>(private val array: Array<T?>) {
    constructor(length: Int) : this(arrayOfNulls(length))
    fun length(): Int = array.size
    fun get(index: Int): T? = array[index]
    fun set(index: Int, value: T?) { array[index] = value }
    fun lazySet(index: Int, value: T?) { array[index] = value }
    fun compareAndSet(index: Int, expect: T?, update: T?): Boolean {
        if (array[index] == expect) { array[index] = update; return true }
        return false
    }
    fun getAndSet(index: Int, value: T?): T? { val old = array[index]; array[index] = value; return old }
}
