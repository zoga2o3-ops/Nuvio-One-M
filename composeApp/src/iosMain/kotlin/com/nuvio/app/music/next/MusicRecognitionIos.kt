@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID

private const val RECORD_SAMPLE_RATE = 44_100
private const val RECORD_DURATION_MS = 8_000L
private const val RECOGNITION_ENDPOINT = "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/"
private const val RECOGNITION_USER_AGENT = "Nuvio/1.0 (iOS; music recognition)"

/** Records a short clip from the microphone, fingerprints it on-device and asks the discovery endpoint. */
internal object MusicRecognitionService {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun hasRecordPermission(context: Context): Boolean =
        AVAudioSession.sharedInstance().recordPermission != AVAudioSessionRecordPermissionDenied

    suspend fun recognize(context: Context): MusicRecognitionOutcome {
        if (!awaitPermission()) return MusicRecognitionOutcome.MicDenied
        val pcm = recordPcm() ?: return MusicRecognitionOutcome.MicUnavailable
        val (signature, durationMs) = withContext(Dispatchers.Default) {
            val shorts = ShortArray(pcm.size / 2)
            ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
            val resampled = MusicRecognitionResampler.resample(
                input = shorts,
                inputRate = RECORD_SAMPLE_RATE,
                outputRate = MusicRecognitionSignature.SAMPLE_RATE,
            )
            val duration = resampled.size * 1000L / MusicRecognitionSignature.SAMPLE_RATE
            MusicRecognitionSignature.fromPcm16(resampled) to duration
        }
        return sendForMatch(signature, durationMs)
    }

    private suspend fun awaitPermission(): Boolean {
        val session = AVAudioSession.sharedInstance()
        when (session.recordPermission) {
            AVAudioSessionRecordPermissionGranted -> return true
            AVAudioSessionRecordPermissionDenied -> return false
        }
        return suspendCancellableCoroutine { continuation ->
            session.requestRecordPermission { granted ->
                if (continuation.isActive) continuation.resume(granted)
            }
        }
    }

    private suspend fun recordPcm(): ByteArray? {
        val session = AVAudioSession.sharedInstance()
        val path = NSTemporaryDirectory() + "nuvio_rec_" + NSUUID().UUIDString + ".wav"
        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatLinearPCM,
            AVSampleRateKey to RECORD_SAMPLE_RATE.toDouble(),
            AVNumberOfChannelsKey to 1,
            AVLinearPCMBitDepthKey to 16,
            AVLinearPCMIsFloatKey to false,
            AVLinearPCMIsBigEndianKey to false,
        )
        var recorder: AVAudioRecorder? = null
        val started = runCatching {
            session.setCategory(AVAudioSessionCategoryRecord, null)
            session.setActive(true, null)
            val r = AVAudioRecorder(uRL = NSURL.fileURLWithPath(path), settings = settings, error = null)
            recorder = r
            r.prepareToRecord() && r.record()
        }.getOrDefault(false)
        if (!started) {
            runCatching { session.setActive(false, null) }
            runCatching { File(path).delete() }
            return null
        }
        delay(RECORD_DURATION_MS)
        runCatching { recorder?.stop() }
        val bytes = runCatching { File(path).readBytes() }.getOrNull()
        runCatching { File(path).delete() }
        runCatching { session.setActive(false, null) }
        if (bytes == null || bytes.size < 44) return null
        return wavData(bytes)
    }

    private fun wavData(wav: ByteArray): ByteArray? {
        var i = 12
        while (i + 8 <= wav.size) {
            val isData = wav[i] == 'd'.code.toByte() && wav[i + 1] == 'a'.code.toByte() &&
                wav[i + 2] == 't'.code.toByte() && wav[i + 3] == 'a'.code.toByte()
            val size = (wav[i + 4].toInt() and 0xFF) or
                ((wav[i + 5].toInt() and 0xFF) shl 8) or
                ((wav[i + 6].toInt() and 0xFF) shl 16) or
                ((wav[i + 7].toInt() and 0xFF) shl 24)
            if (isData) {
                val start = i + 8
                var length = min(size, wav.size - start)
                if (length <= 0) return null
                if (length % 2 != 0) length -= 1
                if (length <= 0) return null
                return wav.copyOfRange(start, start + length)
            }
            if (size < 0) break
            i += 8 + size + (size and 1)
        }
        return wav.copyOfRange(44, wav.size).let { if (it.size % 2 == 0) it else it.copyOf(it.size - 1) }
    }

    private suspend fun sendForMatch(signature: String, durationMs: Long): MusicRecognitionOutcome =
        withContext(Dispatchers.IO) {
            val timestamp = System.currentTimeMillis() / 1000
            val url = (RECOGNITION_ENDPOINT + "${UUID.randomUUID().toString().uppercase()}/${UUID.randomUUID()}")
                .toHttpUrl()
                .newBuilder()
                .addQueryParameter("sync", "true")
                .addQueryParameter("webv3", "true")
                .addQueryParameter("sampling", "true")
                .addQueryParameter("connected", "")
                .addQueryParameter("shazamapiversion", "v3")
                .addQueryParameter("sharehub", "true")
                .addQueryParameter("video", "v3")
                .build()
            val body = buildMusicRecognitionRequestBody(
                signature = signature,
                sampleDurationMs = durationMs,
                timestampSeconds = timestamp,
                timezone = TimeZone.getDefault().getID(),
            ).toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", RECOGNITION_USER_AGENT)
                .header("Content-Language", "en_US")
                .post(body)
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val code = response.code
                    when {
                        code == 404 -> MusicRecognitionOutcome.NoMatch
                        code == 429 -> MusicRecognitionOutcome.ServiceBusy
                        code in 500..599 -> MusicRecognitionOutcome.ServiceUnavailable
                        !response.isSuccessful -> MusicRecognitionOutcome.Failed
                        else -> parseMusicRecognitionResponse(response.body?.string().orEmpty())
                            ?.let { MusicRecognitionOutcome.Found(it) }
                            ?: MusicRecognitionOutcome.NoMatch
                    }
                }
            } catch (_: IOException) {
                MusicRecognitionOutcome.NoNetwork
            }
        }
}

internal fun buildMusicRecognitionRequestBody(
    signature: String,
    sampleDurationMs: Long,
    timestampSeconds: Long,
    timezone: String,
): String = buildJsonObject {
    put("signature", buildJsonObject {
        put("samplems", sampleDurationMs)
        put("timestamp", timestampSeconds)
        put("uri", signature)
    })
    put("timestamp", timestampSeconds)
    put("timezone", timezone)
}.toString()

internal fun parseMusicRecognitionResponse(body: String): MusicRecognitionMatch? {
    val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val track = root["track"] as? JsonObject ?: return null
    val title = track.stringValue("title") ?: return null
    val artist = track.stringValue("subtitle").orEmpty()
    val images = track["images"] as? JsonObject
    val cover = (images?.stringValue("coverarthq") ?: images?.stringValue("coverart"))
        ?.takeIf { it.startsWith("https://") }
    return MusicRecognitionMatch(title = title, artist = artist, coverUrl = cover)
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
