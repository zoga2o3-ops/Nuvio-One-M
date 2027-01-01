package com.nuvio.app.music.next

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject

internal data class MusicRecognitionMatch(
    val title: String,
    val artist: String,
    val coverUrl: String?,
)

internal sealed interface MusicRecognitionOutcome {
    data class Found(val match: MusicRecognitionMatch) : MusicRecognitionOutcome
    data object MicDenied : MusicRecognitionOutcome
    data object MicUnavailable : MusicRecognitionOutcome
    data object NoNetwork : MusicRecognitionOutcome
    data object NoMatch : MusicRecognitionOutcome
    data object ServiceBusy : MusicRecognitionOutcome
    data object ServiceUnavailable : MusicRecognitionOutcome
    data object Failed : MusicRecognitionOutcome
}

internal class SpotifyLoginActivity

internal typealias MusicBuildConfig = com.nuvio.app.music.MusicBuildConfig

internal object MusicPartyService {
    fun start(context: Context) = Unit
    fun stop(context: Context) = Unit
}

internal const val MusicVideoFirstFrameMs = 15_000L

internal data class MusicVideoStream(
    val videoId: String,
    val url: String,
    val audioUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val height: Int? = null,
)

internal enum class MusicVideoSourceKind { SEPARATE_TRACKS, HLS, PROGRESSIVE }

internal fun musicVideoUrlPlayable(url: String?): Boolean = url != null && url.startsWith("http", ignoreCase = true)
internal fun musicVideoIsHls(url: String): Boolean = url.contains(".m3u8", ignoreCase = true)

internal fun musicVideoSourceKind(stream: MusicVideoStream): MusicVideoSourceKind? {
    if (!musicVideoUrlPlayable(stream.url)) return null
    val audio = stream.audioUrl
    return when {
        audio != null -> when {
            !musicVideoUrlPlayable(audio) -> null
            musicVideoIsHls(stream.url) -> null
            else -> MusicVideoSourceKind.SEPARATE_TRACKS
        }
        musicVideoIsHls(stream.url) -> MusicVideoSourceKind.HLS
        else -> MusicVideoSourceKind.PROGRESSIVE
    }
}

internal data class SkinShaderSource(
    val file: String,
    val uniforms: Map<String, Float>,
    val bindings: Map<String, String>,
)

internal data class SkinShaderBlock(
    val source: SkinShaderSource,
    val widthDp: Float?,
    val heightDp: Float,
    val cornerDp: Float,
    val fallback: SkinColor?,
    override val place: SkinPlace = SkinPlace(),
) : SkinBlock

/** AGSL runtime shaders are Android-only; unknown shader blocks are left to the parser's normal fallback. */
internal fun parseSkinShaderBlock(o: JsonObject, place: SkinPlace): SkinShaderBlock? = null

@Composable
internal fun SkinShaderBlockContent(block: SkinShaderBlock, env: SkinEnv, modifier: Modifier) {
    val fallbackColor = block.fallback?.resolve(env, androidx.compose.ui.graphics.Color.Transparent)
        ?: androidx.compose.ui.graphics.Color.Transparent
    val width = block.widthDp
    Box(
        modifier
            .then(if (width != null) Modifier.width(width.dp) else Modifier.fillMaxWidth())
            .height(block.heightDp.dp)
            .clip(RoundedCornerShape(block.cornerDp.dp))
            .background(fallbackColor)
    )
}

internal fun signedDb(db: Int): String = if (db > 0) "+$db" else "$db"
