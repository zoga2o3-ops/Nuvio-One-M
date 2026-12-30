package com.nuvio.app.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.nuvio.app.music.engine.data.model.artworkAt
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/** The cover that goes inside a saved song file. */
internal object SongCover {
    private const val SIZE = 800
    private const val MAX_BYTES = 8L * 1024 * 1024

    private val http by lazy {
        OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    }

    /** A square JPEG, or null when there is no cover or it can't be loaded: the song is saved without it. */
    fun jpeg(address: String?): ByteArray? {
        val web = address?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        return listOfNotNull(web.artworkAt(SIZE), web).distinct().firstNotNullOfOrNull { url ->
            runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { answer ->
                    if (!answer.isSuccessful) return@use null
                    val body = answer.body ?: return@use null
                    if (body.contentLength() > MAX_BYTES) return@use null
                    square(body.bytes())
                }
            }.getOrNull()
        }
    }

    internal fun square(picture: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
        val full = BitmapFactory.decodeByteArray(
            picture, 0, picture.size, BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val side = minOf(full.width, full.height)
        val cut = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
        val fit = if (side > SIZE) Bitmap.createScaledBitmap(cut, SIZE, SIZE, true) else cut
        return ByteArrayOutputStream().also { fit.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
    }
}
