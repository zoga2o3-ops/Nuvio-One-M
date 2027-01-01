// shared playlist data as a collaborative sync server would send it: songs in order, who is in it, and the edits since a version
// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift
import kotlinx.serialization.Serializable

/** One song as it travels between devices: enough to find it again on any source. */
@Serializable
@HideFromSwift
data class MusicSharedTrack(
    val yt: String? = null,
    val title: String,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val durationMs: Long? = null,
    val isrc: String? = null,
    val thumb: String? = null,
)

@Serializable
@HideFromSwift
data class MusicSharedMember(
    val id: String,
    val handle: String,
    val name: String,
    val avatar: String? = null,
    val role: String = MusicSharedPlaylistRole.Editor,
)

@Serializable
@HideFromSwift
data class MusicSharedEntry(
    val entryId: String,
    val pos: String,
    val addedBy: String = "",
    val addedAt: Long = 0,
    val track: MusicSharedTrack,
)

@Serializable
@HideFromSwift
data class MusicSharedPlaylist(
    val id: String,
    val name: String,
    val description: String? = null,
    val cover: String? = null,
    val visibility: String = MusicSharedPlaylistVisibility.Unlisted,
    val version: Int,
    /** owner, editor, or null for someone who only has the link */
    val role: String? = null,
    val url: String,
    val members: List<MusicSharedMember> = emptyList(),
    val tracks: List<MusicSharedEntry> = emptyList(),
)

/** One step of the edit log: add, remove, move, a fresh set of positions, or new details. */
@Serializable
@HideFromSwift
data class MusicSharedChange(
    val version: Int = 0,
    val op: String,
    val entryId: String? = null,
    val pos: String? = null,
    val track: MusicSharedTrack? = null,
    val addedBy: String? = null,
    val entries: List<List<String>>? = null,
    val name: String? = null,
    val description: String? = null,
    val cover: String? = null,
    val visibility: String? = null,
)

/** What changed since a version; a device too far behind gets [reset] and the whole [playlist] instead. */
@Serializable
@HideFromSwift
data class MusicSharedChangesReply(
    val version: Int,
    val changes: List<MusicSharedChange> = emptyList(),
    val reset: Boolean = false,
    val playlist: MusicSharedPlaylist? = null,
)

@Serializable
@HideFromSwift
data class MusicSharedInviteReply(
    val code: String,
    val expiresAt: Long,
    val url: String,
)

@Serializable
@HideFromSwift
data class MusicSharedPlaylistSummary(
    val id: String,
    val name: String,
    val version: Int,
    val updated: Long = 0,
    val visibility: String = MusicSharedPlaylistVisibility.Unlisted,
    val role: String = MusicSharedPlaylistRole.Editor,
)

/** Role strings the sync server uses for a playlist on this device. */
@HideFromSwift
object MusicSharedPlaylistRole {
    const val Owner = "owner"
    const val Editor = "editor"
    const val Follower = "follower"
}

@HideFromSwift
object MusicSharedPlaylistVisibility {
    const val Unlisted = "unlisted"
}

/** Edit-log operation names as they appear on the wire. */
@HideFromSwift
object MusicSharedChangeOp {
    const val Add = "add"
    const val Remove = "remove"
    const val Move = "move"
    const val Positions = "positions"
    const val Meta = "meta"
}

/** Result of a sync-related call, without any network types leaking into the rest of the app. */
@HideFromSwift
sealed interface MusicSharedChangesCheck {
    data class Changed(val reply: MusicSharedChangesReply, val etag: String?) : MusicSharedChangesCheck
    data class NotModified(val etag: String?) : MusicSharedChangesCheck
}
