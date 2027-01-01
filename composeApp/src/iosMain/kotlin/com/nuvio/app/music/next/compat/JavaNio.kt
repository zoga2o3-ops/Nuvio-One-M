package java.nio

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
enum class ByteOrder {
    BIG_ENDIAN, LITTLE_ENDIAN;
    companion object {
        val nativeOrder: ByteOrder = LITTLE_ENDIAN
    }
}

@HideFromSwift
class ShortBuffer internal constructor(private val bytes: ByteArray, private val order: ByteOrder) {
    private var index = 0
    fun remaining(): Int = bytes.size / 2 - index
    fun get(): Short {
        val at = index * 2
        if (at + 1 >= bytes.size) return 0
        val value = if (order == ByteOrder.LITTLE_ENDIAN) {
            (((bytes[at + 1].toInt() and 0xFF) shl 8) or (bytes[at].toInt() and 0xFF)).toShort()
        } else {
            (((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)).toShort()
        }
        index++
        return value
    }
    fun get(dst: ShortArray): ShortBuffer {
        for (i in dst.indices) {
            val at = index * 2
            if (at + 1 >= bytes.size) break
            dst[i] = if (order == ByteOrder.LITTLE_ENDIAN) {
                (((bytes[at + 1].toInt() and 0xFF) shl 8) or (bytes[at].toInt() and 0xFF)).toShort()
            } else {
                (((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)).toShort()
            }
            index++
        }
        return this
    }
}

@HideFromSwift
class ByteBuffer private constructor(private val bytes: ByteArray) {
    private var order: ByteOrder = ByteOrder.BIG_ENDIAN
    private var position: Int = 0

    fun order(order: ByteOrder): ByteBuffer {
        this.order = order
        return this
    }

    fun order(): ByteOrder = order

    fun putInt(value: Int): ByteBuffer {
        if (position + 4 > bytes.size) throw IndexOutOfBoundsException("ByteBuffer overflow")
        if (order == ByteOrder.LITTLE_ENDIAN) {
            bytes[position] = (value and 0xFF).toByte()
            bytes[position + 1] = ((value ushr 8) and 0xFF).toByte()
            bytes[position + 2] = ((value ushr 16) and 0xFF).toByte()
            bytes[position + 3] = ((value ushr 24) and 0xFF).toByte()
        } else {
            bytes[position] = ((value ushr 24) and 0xFF).toByte()
            bytes[position + 1] = ((value ushr 16) and 0xFF).toByte()
            bytes[position + 2] = ((value ushr 8) and 0xFF).toByte()
            bytes[position + 3] = (value and 0xFF).toByte()
        }
        position += 4
        return this
    }

    fun putShort(value: Short): ByteBuffer {
        if (position + 2 > bytes.size) throw IndexOutOfBoundsException("ByteBuffer overflow")
        if (order == ByteOrder.LITTLE_ENDIAN) {
            bytes[position] = (value.toInt() and 0xFF).toByte()
            bytes[position + 1] = ((value.toInt() ushr 8) and 0xFF).toByte()
        } else {
            bytes[position] = ((value.toInt() ushr 8) and 0xFF).toByte()
            bytes[position + 1] = (value.toInt() and 0xFF).toByte()
        }
        position += 2
        return this
    }

    fun putInt(index: Int, value: Int): ByteBuffer {
        val saved = position
        position = index
        putInt(value)
        position = saved
        return this
    }

    fun getInt(index: Int): Int {
        val p = index
        if (p < 0 || p + 4 > bytes.size) throw IndexOutOfBoundsException("ByteBuffer index $p")
        return if (order == ByteOrder.LITTLE_ENDIAN) {
            (bytes[p].toInt() and 0xFF) or ((bytes[p + 1].toInt() and 0xFF) shl 8) or
                ((bytes[p + 2].toInt() and 0xFF) shl 16) or ((bytes[p + 3].toInt() and 0xFF) shl 24)
        } else {
            ((bytes[p].toInt() and 0xFF) shl 24) or ((bytes[p + 1].toInt() and 0xFF) shl 16) or
                ((bytes[p + 2].toInt() and 0xFF) shl 8) or (bytes[p + 3].toInt() and 0xFF)
        }
    }

    fun getInt(): Int {
        val value = getInt(position)
        position += 4
        return value
    }

    fun getShort(): Short {
        val p = position
        if (p < 0 || p + 2 > bytes.size) throw IndexOutOfBoundsException("ByteBuffer index $p")
        val value = if (order == ByteOrder.LITTLE_ENDIAN) {
            (((bytes[p + 1].toInt() and 0xFF) shl 8) or (bytes[p].toInt() and 0xFF)).toShort()
        } else {
            (((bytes[p].toInt() and 0xFF) shl 8) or (bytes[p + 1].toInt() and 0xFF)).toShort()
        }
        position += 2
        return value
    }

    fun asShortBuffer(): ShortBuffer = ShortBuffer(bytes, order)

    fun array(): ByteArray = bytes

    fun position(): Int = position

    fun position(newPosition: Int): ByteBuffer {
        position = newPosition
        return this
    }

    fun remaining(): Int = bytes.size - position

    fun flip(): ByteBuffer {
        position = 0
        return this
    }

    fun rewind(): ByteBuffer {
        position = 0
        return this
    }

    companion object {
        fun wrap(bytes: ByteArray): ByteBuffer = ByteBuffer(bytes)
        fun allocate(capacity: Int): ByteBuffer = ByteBuffer(ByteArray(capacity))
    }
}
