package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import com.nuvio.app.core.youtube.YtPlayerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.IO

/** The part of one format that decides whether its picture height can be played here. */
internal data class VideoFormatShape(
    val mimeType: String?,
    val height: Int,
    val isOtf: Boolean = false,
    val isSabr: Boolean = false,
)

/** The picture heights a video really comes in, tallest first. */
internal fun videoHeightsOf(formats: List<VideoFormatShape>): List<Int> =
    formats
        .asSequence()
        .filter { (it.mimeType ?: "").startsWith("video/") && it.height > 0 && !it.isOtf && !it.isSabr }
        .map { it.height }
        .distinct()
        .sortedDescending()
        .toList()

/** The heights [videoId] comes in on YouTube, tallest first, read from the shared iOS player client. */
@HideFromSwift
suspend fun availableVideoHeights(videoId: String): List<Int> = withContext(Dispatchers.IO) {
    if (videoId.isBlank() || videoId.contains(':')) return@withContext emptyList()
    runCatching {
        val result = YtPlayerClient.player(videoId).getOrNull() ?: return@runCatching emptyList()
        val shapes = (result.adaptiveFormats + result.formats).mapNotNull { format ->
            val height = format.height ?: return@mapNotNull null
            VideoFormatShape(
                mimeType = format.mimeType,
                height = height,
                isOtf = false,
                isSabr = false,
            )
        }
        videoHeightsOf(shapes)
    }.getOrDefault(emptyList())
}
