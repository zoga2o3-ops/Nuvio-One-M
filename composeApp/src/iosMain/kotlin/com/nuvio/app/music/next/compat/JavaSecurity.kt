@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.security

import com.nuvio.app.music.next.compat.HideFromSwift

import com.nuvio.app.features.plugins.cryptointerop.CC_MD5
import com.nuvio.app.features.plugins.cryptointerop.CC_MD5_DIGEST_LENGTH
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA1
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA1_DIGEST_LENGTH
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA256
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA256_DIGEST_LENGTH
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.refTo
import kotlinx.cinterop.usePinned
import java.io.ByteArrayOutputStream

@HideFromSwift
class MessageDigest private constructor(private val algorithm: String) {
    private val buffer = ByteArrayOutputStream()
    private var finalized = false

    fun update(input: ByteArray) {
        buffer.write(input)
    }
    fun update(input: ByteArray, offset: Int, length: Int) {
        buffer.write(input, offset, length)
    }
    fun update(input: Byte) {
        buffer.write(input.toInt())
    }

    fun digest(): ByteArray = compute(buffer.toByteArray())
    fun digest(input: ByteArray): ByteArray = compute(input)

    private fun compute(data: ByteArray): ByteArray {
        val input = if (data.isEmpty()) ByteArray(1) else data
        val out: ByteArray = when (algorithm.uppercase().replace("-", "")) {
            "MD5" -> {
                val raw = UByteArray(CC_MD5_DIGEST_LENGTH.toInt())
                input.usePinned { CC_MD5(it.addressOf(0), data.size.toUInt(), raw.refTo(0)) }
                ByteArray(raw.size) { raw[it].toByte() }
            }
            "SHA1" -> {
                val raw = UByteArray(CC_SHA1_DIGEST_LENGTH.toInt())
                input.usePinned { CC_SHA1(it.addressOf(0), data.size.toUInt(), raw.refTo(0)) }
                ByteArray(raw.size) { raw[it].toByte() }
            }
            "SHA256" -> {
                val raw = UByteArray(CC_SHA256_DIGEST_LENGTH.toInt())
                input.usePinned { CC_SHA256(it.addressOf(0), data.size.toUInt(), raw.refTo(0)) }
                ByteArray(raw.size) { raw[it].toByte() }
            }
            else -> throw NoSuchAlgorithmException("Unsupported digest: $algorithm")
        }
        finalized = true
        return out
    }

    companion object {
        fun getInstance(algorithm: String): MessageDigest = MessageDigest(algorithm)
        fun isEqual(digestA: ByteArray, digestB: ByteArray): Boolean = digestA.contentEquals(digestB)
    }
}

@HideFromSwift
class NoSuchAlgorithmException(message: String? = null) : Exception(message)

@HideFromSwift
class SecureRandom {
    fun nextBytes(bytes: ByteArray) {
        val random = kotlin.random.Random.nextBytes(bytes.size)
        random.copyInto(bytes)
    }
    fun nextInt(): Int = kotlin.random.Random.nextInt()
    fun nextInt(bound: Int): Int = kotlin.random.Random.nextInt(bound)
}

@HideFromSwift
class KeyFactory private constructor(private val algorithm: String) {
    fun generatePublic(spec: java.security.spec.X509EncodedKeySpec): PublicKey = PublicKey(spec.encoded, algorithm)
    companion object {
        fun getInstance(algorithm: String): KeyFactory = KeyFactory(algorithm)
    }
}

@HideFromSwift
class PublicKey(val encoded: ByteArray, val algorithm: String)

@HideFromSwift
class Signature private constructor(private val algorithm: String) {
    private val data = ByteArrayOutputStream()
    private var key: PublicKey? = null
    fun initVerify(publicKey: PublicKey) { key = publicKey; data.reset() }
    fun update(input: ByteArray) { data.write(input) }
    fun update(input: ByteArray, offset: Int, length: Int) { data.write(input, offset, length) }
    fun verify(signature: ByteArray): Boolean = false
    companion object {
        fun getInstance(algorithm: String): Signature = Signature(algorithm)
    }
}
