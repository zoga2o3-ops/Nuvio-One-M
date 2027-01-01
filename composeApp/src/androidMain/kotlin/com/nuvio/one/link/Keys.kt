package com.nuvio.one.link

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * How a remote and the TV agree on a key. The key itself never crosses the network: each side makes it from the
 * other's public half, and the code on the TV's screen proves both ends are the ones in the room. After that,
 * connecting only proves that each side still has the key.
 */
object Keys {
    private val random = SecureRandom()
    fun nonce(): String = text(ByteArray(24).also(random::nextBytes))
    fun code(): String = "%04d".format(java.util.Locale.ROOT, random.nextInt(10_000))
    fun fresh(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
    fun public(k: KeyPair): String = text(k.public.encoded)

    /** Null when the other side's half isn't a proper key on the same curve. */
    fun shared(mine: KeyPair, theirs: String, remotePub: String, tvPub: String): String? = runCatching {
        val other = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes(theirs))) as ECPublicKey
        require(other.params.curve == (mine.public as ECPublicKey).params.curve)
        val secret = KeyAgreement.getInstance("ECDH").run { init(mine.private); doPhase(other, true); generateSecret() }
        text(MessageDigest.getInstance("SHA-256").run { update("nuvio-one-link".toByteArray()); update(secret); update(bytes(remotePub)); update(bytes(tvPub)); digest() })
    }.getOrNull()

    fun proof(key: String, vararg parts: String): String =
        text(Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(bytes(key), "HmacSHA256")); doFinal(parts.joinToString("|").toByteArray()) })
    /**
     * [words] so only the other end of this pairing can read it. [once] came from the TV and counts for one message, so
     * a copy of it sent again opens nothing.
     */
    fun seal(key: String, once: String, words: String): String = ByteArray(12).also(random::nextBytes).let { iv ->
        text(iv + cipher(javax.crypto.Cipher.ENCRYPT_MODE, key, once, iv).doFinal(words.toByteArray()))
    }
    fun open(key: String, once: String, sealed: String): String? = runCatching {
        val all = bytes(sealed)
        String(cipher(javax.crypto.Cipher.DECRYPT_MODE, key, once, all.copyOf(12)).doFinal(all, 12, all.size - 12))
    }.getOrNull()
    private fun cipher(mode: Int, key: String, once: String, iv: ByteArray) = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply {
        // A key of its own, not the one that proves who is there.
        val own = MessageDigest.getInstance("SHA-256").digest("nuvio seal $key".toByteArray())
        init(mode, javax.crypto.spec.SecretKeySpec(own, "AES"), javax.crypto.spec.GCMParameterSpec(128, iv))
        updateAAD(once.toByteArray())
    }
    fun same(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private fun text(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    private fun bytes(s: String): ByteArray = Base64.getUrlDecoder().decode(s)
}
