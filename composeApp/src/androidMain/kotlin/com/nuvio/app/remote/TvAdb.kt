package com.nuvio.app.remote

import kotlinx.coroutines.*
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.net.SocketFactory

/** The key this phone shows a TV's ADB Debugging, so "Always allow" is remembered. */
internal class AdbKey(private val key: RSAPrivateKey) {
    /** Signs the TV's 20 random bytes, which stand in for a SHA-1. */
    fun sign(token: ByteArray): ByteArray = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.ENCRYPT_MODE, key)
        doFinal(SHA1 + token)
    }

    /** The public half the way ADB wants it: sizes and numbers for its own arithmetic, lowest byte first. */
    fun public(name: String): ByteArray {
        val word = BigInteger.ONE.shiftLeft(32)
        val b = ByteBuffer.allocate(4 + 4 + BYTES + BYTES + 4).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(BYTES / 4)
        b.putInt(word.subtract(key.modulus.mod(word).modInverse(word)).toInt())
        b.put(low(key.modulus))
        b.put(low(BigInteger.ONE.shiftLeft(BYTES * 8 * 2).mod(key.modulus)))
        b.putInt(EXPONENT.toInt())
        return (Base64.getEncoder().encodeToString(b.array()) + " " + name + "\u0000").encodeToByteArray()
    }

    private fun low(n: BigInteger): ByteArray {
        val big = n.toByteArray()
        return ByteArray(BYTES) { i -> big.getOrElse(big.size - 1 - i) { 0 } }
    }

    companion object {
        private const val BYTES = 256
        /** The usual one, and set below. Android doesn't give it back with a key it has read. */
        private val EXPONENT = RSAKeyGenParameterSpec.F4
        private val SHA1 = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

        /** Reads the key kept in [file], or makes one. */
        fun load(file: File): AdbKey {
            val kept = runCatching {
                KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(file.readBytes())) as RSAPrivateKey
            }.getOrNull()
            return AdbKey(kept ?: make().also { file.writeBytes(it.encoded) })
        }

        fun make(): RSAPrivateKey =
            KeyPairGenerator.getInstance("RSA").apply { initialize(RSAKeyGenParameterSpec(BYTES * 8, EXPONENT)) }.generateKeyPair().private as RSAPrivateKey
    }
}

/** The TV hung up before saying anything. Older ones take one connection at a time, so something else has it. */
internal class TvBusy : IOException("Already connected to something else")

/** A connection to a TV's ADB Debugging, for one short job. */
internal class TvAdb private constructor(private val socket: Socket) {
    private class Packet(val command: Int, val a: Int, val b: Int, val data: ByteArray)

    private val input = DataInputStream(socket.getInputStream().buffered())
    private var streams = 0

    private fun write(command: Int, a: Int, b: Int, data: ByteArray = byteArrayOf()) {
        val head = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        head.putInt(command).putInt(a).putInt(b).putInt(data.size).putInt(data.sumOf { it.toInt() and 0xff }).putInt(command.inv()).put(data)
        socket.getOutputStream().run { write(head.array()); flush() }
    }

    private fun read(): Packet {
        val head = ByteArray(24).also(input::readFully).let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }
        val command = head.getInt()
        val a = head.getInt()
        val b = head.getInt()
        val size = head.getInt()
        head.getInt()
        if (head.getInt() != command.inv() || size !in 0..MAX_DATA) throw IOException(NOT_ADB)
        return Packet(command, a, b, ByteArray(size).also(input::readFully))
    }

    private fun greet(key: AdbKey, asking: () -> Unit) {
        write(CNXN, VERSION, MAX_DATA, "host::\u0000".encodeToByteArray())
        var signed = false
        var heard = false
        while (true) {
            val p = try { read() } catch (e: IOException) {
                // Not answering at all is something else than hanging up at once.
                if (heard || e is java.net.SocketTimeoutException || e.message == NOT_ADB) throw e
                throw TvBusy()
            }
            heard = true
            when {
                p.command == CNXN -> return
                p.command == AUTH && p.a == TOKEN && !signed -> { signed = true; write(AUTH, SIGNATURE, 0, key.sign(p.data)) }
                p.command == AUTH && p.a == TOKEN -> {
                    // The TV hasn't seen this phone before, so it asks the person in front of it.
                    write(AUTH, PUBLIC_KEY, 0, key.public("NuvioOne@phone"))
                    socket.soTimeout = ALLOW_MS
                    asking()
                }
                else -> throw IOException("Not a kind of ADB this knows")
            }
        }
    }

    /** Runs [command] on the TV and gives back what it printed. */
    fun shell(command: String): String {
        socket.soTimeout = ANSWER_MS
        val mine = ++streams
        write(OPEN, mine, 0, "shell:$command\u0000".encodeToByteArray())
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val p = read()
            if (p.b != mine) continue
            when (p.command) {
                WRTE -> {
                    if (out.size() + p.data.size > MAX_OUT) throw IOException("Too much")
                    out.write(p.data)
                    write(OKAY, mine, p.a)
                }
                CLSE -> {
                    write(CLSE, mine, p.a)
                    return out.toByteArray().decodeToString().replace("\r", "")
                }
            }
        }
    }

    companion object {
        const val PORT = 5555
        private const val NOT_ADB = "Not ADB"
        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRTE = 0x45545257
        private const val CLSE = 0x45534c43
        private const val TOKEN = 1
        private const val SIGNATURE = 2
        private const val PUBLIC_KEY = 3
        private const val VERSION = 0x01000000
        private const val MAX_DATA = 4096
        private const val MAX_OUT = 4 shl 20
        private const val ANSWER_MS = 15_000
        private const val ALLOW_MS = 60_000

        /** Connects, does [block], and always closes again. [asking] is called when the TV shows its question. */
        suspend fun <T> use(host: String, key: AdbKey, sockets: SocketFactory = SocketFactory.getDefault(), port: Int = PORT, asking: () -> Unit = {}, block: (TvAdb) -> T): T = coroutineScope {
            val socket = withContext(Dispatchers.IO) { sockets.createSocket() }
            // Reading can't be interrupted, only cut off.
            val guard = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { runCatching { socket.close() } } }
            try {
                withContext(Dispatchers.IO) {
                    socket.connect(InetSocketAddress(host, port), 4_000)
                    socket.soTimeout = ANSWER_MS
                    val adb = TvAdb(socket)
                    adb.greet(key, asking)
                    block(adb)
                }
            } catch (e: IOException) {
                // Cancelled: the closed socket is only how that looks from here.
                currentCoroutineContext().ensureActive()
                throw e
            } finally {
                guard.cancel()
            }
        }
    }
}
