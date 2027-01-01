@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package javax.crypto

import com.nuvio.app.music.next.compat.HideFromSwift

import com.nuvio.app.features.plugins.cryptointerop.CCHmac
import com.nuvio.app.features.plugins.cryptointerop.kCCHmacAlgMD5
import com.nuvio.app.features.plugins.cryptointerop.kCCHmacAlgSHA1
import com.nuvio.app.features.plugins.cryptointerop.kCCHmacAlgSHA256
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned

@HideFromSwift
class Mac private constructor(private val algorithm: String) {
    private var key: ByteArray = ByteArray(0)
    fun init(key: javax.crypto.spec.SecretKeySpec) {
        this.key = key.encoded
    }
    fun doFinal(data: ByteArray): ByteArray {
        val normalized = algorithm.uppercase().replace("-", "")
        val alg = when (normalized) {
            "HMACSHA1" -> kCCHmacAlgSHA1
            "HMACSHA256" -> kCCHmacAlgSHA256
            "HMACMD5" -> kCCHmacAlgMD5
            else -> kCCHmacAlgSHA1
        }
        val outSize = when (normalized) {
            "HMACMD5" -> 16
            "HMACSHA256" -> 32
            else -> 20
        }
        val output = ByteArray(outSize)
        val keyData = if (key.isEmpty()) ByteArray(1) else key
        val input = if (data.isEmpty()) ByteArray(1) else data
        keyData.usePinned { pinnedKey ->
            input.usePinned { pinnedInput ->
                output.usePinned { pinnedOutput ->
                    CCHmac(
                        alg,
                        pinnedKey.addressOf(0),
                        key.size.toULong(),
                        pinnedInput.addressOf(0),
                        data.size.toULong(),
                        pinnedOutput.addressOf(0).reinterpret<UByteVar>(),
                    )
                }
            }
        }
        return output
    }
    companion object {
        fun getInstance(algorithm: String): Mac = Mac(algorithm)
    }
}
