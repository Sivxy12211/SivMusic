package com.sivmusic.android.data.live

import org.json.JSONArray
import org.json.JSONObject

/** Wire models for the SivMusic Listen Together protocol (JSON over WebSocket). */

data class RoomTrack(
    val id: String,
    val title: String,
    val artist: String,
    val thumbnail: String? = null,
    val durationMs: Long = 0L,
    val queuedBy: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        if (thumbnail != null) put("thumbnail", thumbnail) else put("thumbnail", JSONObject.NULL)
        put("duration_ms", durationMs)
        if (queuedBy != null) put("queued_by", queuedBy)
    }

    companion object {
        fun fromJson(o: JSONObject): RoomTrack? {
            val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return null
            return RoomTrack(
                id = id,
                title = o.optString("title"),
                artist = o.optString("artist"),
                thumbnail = o.optString("thumbnail").takeIf { it.isNotEmpty() && !o.isNull("thumbnail") },
                durationMs = o.optLong("duration_ms", 0L),
                queuedBy = o.optString("queued_by").takeIf { it.isNotEmpty() && !o.isNull("queued_by") },
            )
        }
    }
}

data class RoomUser(
    val userId: String,
    val username: String,
    val isHost: Boolean,
    val isConnected: Boolean,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("user_id", userId)
        put("username", username)
        put("is_host", isHost)
        put("is_connected", isConnected)
    }

    companion object {
        fun fromJson(o: JSONObject): RoomUser = RoomUser(
            userId = o.optString("user_id"),
            username = o.optString("username"),
            isHost = o.optBoolean("is_host", false),
            isConnected = o.optBoolean("is_connected", true),
        )
    }
}

data class RoomState(
    val roomCode: String = "",
    val hostId: String = "",
    val users: List<RoomUser> = emptyList(),
    val currentTrack: RoomTrack? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val lastUpdateMs: Long = 0L,
    val volume: Double = 1.0,
    val queue: List<RoomTrack> = emptyList(),
    val guestControl: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: String = "off",
) {
    /** Extrapolated live position at [nowMs] when playing. */
    fun livePositionMs(nowMs: Long): Long {
        var p = positionMs
        if (isPlaying && lastUpdateMs > 0L) {
            val elapsed = nowMs - lastUpdateMs
            if (elapsed > 0L) p += elapsed
        }
        return p.coerceAtLeast(0L)
    }

    companion object {
        fun fromJson(o: JSONObject?): RoomState {
            if (o == null) return RoomState()
            val users = ArrayList<RoomUser>()
            o.optJSONArray("users")?.let { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { users += RoomUser.fromJson(it) } }
            val queue = ArrayList<RoomTrack>()
            o.optJSONArray("queue")?.let { arr -> for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { RoomTrack.fromJson(it)?.let(queue::add) } }
            return RoomState(
                roomCode = o.optString("room_code"),
                hostId = o.optString("host_id"),
                users = users,
                currentTrack = o.optJSONObject("current_track")?.let(RoomTrack::fromJson),
                isPlaying = o.optBoolean("is_playing", false),
                positionMs = o.optLong("position_ms", 0L),
                lastUpdateMs = o.optLong("last_update_ms", 0L),
                volume = o.optDouble("volume", 1.0).let { if (it.isNaN()) 1.0 else it },
                queue = queue,
                guestControl = o.optBoolean("guest_control", false),
                shuffle = o.optBoolean("shuffle", false),
                repeat = o.optString("repeat", "off").ifEmpty { "off" },
            )
        }
    }
}

data class RoomSuggestion(
    val id: String,
    val fromUserId: String,
    val fromUsername: String,
    val track: RoomTrack,
) {
    companion object {
        fun fromJson(o: JSONObject): RoomSuggestion? {
            val track = o.optJSONObject("track")?.let(RoomTrack::fromJson) ?: return null
            return RoomSuggestion(
                id = o.optString("id"),
                fromUserId = o.optString("from_user_id"),
                fromUsername = o.optString("from_username"),
                track = track,
            )
        }
    }
}

data class ListenPlayback(
    val kind: String,
    val positionMs: Long = 0L,
    val serverTimeMs: Long = 0L,
    val track: RoomTrack? = null,
    val queue: List<RoomTrack>? = null,
    val playing: Boolean = false,
    val volume: Double = 0.0,
    val shuffle: Boolean? = null,
    val repeat: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("kind", kind)
        put("position_ms", positionMs)
        put("server_time_ms", serverTimeMs)
        if (track != null) put("track", track.toJson())
        if (queue != null) put("queue", JSONArray().apply { queue.forEach { put(it.toJson()) } })
        put("playing", playing)
        put("volume", volume)
        if (shuffle != null) put("shuffle", shuffle)
        if (repeat != null) put("repeat", repeat)
    }

    companion object {
        fun fromJson(o: JSONObject?): ListenPlayback? {
            if (o == null) return null
            val kind = o.optString("kind").takeIf { it.isNotEmpty() } ?: return null
            val queue = o.optJSONArray("queue")?.let { arr ->
                val out = ArrayList<RoomTrack>(arr.length())
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { RoomTrack.fromJson(it)?.let(out::add) }
                out
            }
            val volume = o.optDouble("volume", 0.0)
            return ListenPlayback(
                kind = kind,
                positionMs = o.optLong("position_ms", 0L),
                serverTimeMs = o.optLong("server_time_ms", 0L),
                track = o.optJSONObject("track")?.let(RoomTrack::fromJson),
                queue = queue,
                playing = o.optBoolean("playing", false),
                volume = if (volume.isNaN()) 0.0 else volume,
                shuffle = if (o.has("shuffle") && !o.isNull("shuffle")) o.optBoolean("shuffle") else null,
                repeat = if (o.has("repeat") && !o.isNull("repeat")) o.optString("repeat") else null,
            )
        }
    }
}

sealed interface ServerEvent {
    data class RoomCreated(val roomCode: String, val userId: String, val sessionToken: String, val state: RoomState) : ServerEvent
    data class JoinRequest(val userId: String, val username: String) : ServerEvent
    data class JoinApproved(val userId: String, val sessionToken: String, val state: RoomState) : ServerEvent
    data class JoinRejected(val reason: String) : ServerEvent
    data class Reconnected(val userId: String, val isHost: Boolean, val state: RoomState) : ServerEvent
    data class UserJoined(val user: RoomUser) : ServerEvent
    data class UserLeft(val userId: String) : ServerEvent
    data class UserDisconnected(val userId: String) : ServerEvent
    data class UserReconnected(val userId: String) : ServerEvent
    data class HostChanged(val hostId: String) : ServerEvent
    data class SyncPlayback(val playback: ListenPlayback) : ServerEvent
    data class SyncState(val state: RoomState) : ServerEvent
    data class SuggestionReceived(val suggestion: RoomSuggestion) : ServerEvent
    data class SuggestionApproved(val id: String) : ServerEvent
    data class SuggestionRejected(val id: String, val reason: String) : ServerEvent
    data class Kicked(val reason: String) : ServerEvent
    data class ServerError(val code: String, val message: String) : ServerEvent
    data object Pong : ServerEvent
    data class GuestControl(val on: Boolean) : ServerEvent
}

/** Hand-written codec mirroring `crates/listen-protocol` byte for byte for client messages. */
object ListenCodec {
    fun createRoom(username: String): String = JSONObject().put("type", "create_room").put("username", username).toString()
    fun joinRoom(roomCode: String, username: String): String = JSONObject()
        .put("type", "join_room").put("room_code", roomCode.trim().uppercase()).put("username", username).toString()
    fun reconnect(sessionToken: String): String = JSONObject().put("type", "reconnect").put("session_token", sessionToken).toString()
    fun leaveRoom(): String = "{\"type\":\"leave_room\"}"
    fun approveJoin(userId: String): String = JSONObject().put("type", "approve_join").put("user_id", userId).toString()
    fun rejectJoin(userId: String): String = JSONObject().put("type", "reject_join").put("user_id", userId).toString()
    fun kickUser(userId: String): String = JSONObject().put("type", "kick_user").put("user_id", userId).toString()
    fun transferHost(userId: String): String = JSONObject().put("type", "transfer_host").put("user_id", userId).toString()
    fun playback(p: ListenPlayback): String = JSONObject().put("type", "playback").put("kind", p.kind).apply {
        put("position_ms", p.positionMs)
        put("server_time_ms", p.serverTimeMs)
        if (p.track != null) put("track", p.track.toJson())
        if (p.queue != null) put("queue", JSONArray().apply { p.queue.forEach { put(it.toJson()) } })
        put("playing", p.playing)
        put("volume", p.volume)
        if (p.shuffle != null) put("shuffle", p.shuffle)
        if (p.repeat != null) put("repeat", p.repeat)
    }.toString()
    fun suggest(track: RoomTrack): String = JSONObject().put("type", "suggest").put("track", track.toJson()).toString()
    fun approveSuggestion(id: String): String = JSONObject().put("type", "approve_suggestion").put("id", id).toString()
    fun rejectSuggestion(id: String): String = JSONObject().put("type", "reject_suggestion").put("id", id).toString()
    fun requestSync(): String = "{\"type\":\"request_sync\"}"
    fun ping(): String = "{\"type\":\"ping\"}"
    fun setGuestControl(on: Boolean): String = JSONObject().put("type", "set_guest_control").put("on", on).toString()

    fun decodeServer(raw: String): ServerEvent? {
        val o = try { JSONObject(raw) } catch (_: Throwable) { return null }
        return when (o.optString("type")) {
            "room_created" -> ServerEvent.RoomCreated(o.optString("room_code"), o.optString("user_id"), o.optString("session_token"), RoomState.fromJson(o.optJSONObject("state")))
            "join_request" -> ServerEvent.JoinRequest(o.optString("user_id"), o.optString("username"))
            "join_approved" -> ServerEvent.JoinApproved(o.optString("user_id"), o.optString("session_token"), RoomState.fromJson(o.optJSONObject("state")))
            "join_rejected" -> ServerEvent.JoinRejected(o.optString("reason"))
            "reconnected" -> ServerEvent.Reconnected(o.optString("user_id"), o.optBoolean("is_host", false), RoomState.fromJson(o.optJSONObject("state")))
            "user_joined" -> o.optJSONObject("user")?.let { ServerEvent.UserJoined(RoomUser.fromJson(it)) }
            "user_left" -> ServerEvent.UserLeft(o.optString("user_id"))
            "user_disconnected" -> ServerEvent.UserDisconnected(o.optString("user_id"))
            "user_reconnected" -> ServerEvent.UserReconnected(o.optString("user_id"))
            "host_changed" -> ServerEvent.HostChanged(o.optString("host_id"))
            "sync_playback" -> ListenPlayback.fromJson(o)?.let { ServerEvent.SyncPlayback(it) }
            "sync_state" -> ServerEvent.SyncState(RoomState.fromJson(o.optJSONObject("state")))
            "suggestion_received" -> o.optJSONObject("suggestion")?.let(RoomSuggestion::fromJson)?.let { ServerEvent.SuggestionReceived(it) }
            "suggestion_approved" -> ServerEvent.SuggestionApproved(o.optString("id"))
            "suggestion_rejected" -> ServerEvent.SuggestionRejected(o.optString("id"), o.optString("reason"))
            "kicked" -> ServerEvent.Kicked(o.optString("reason"))
            "error" -> ServerEvent.ServerError(o.optString("code"), o.optString("message"))
            "pong" -> ServerEvent.Pong
            "guest_control" -> ServerEvent.GuestControl(o.optBoolean("on", false))
            else -> null
        }
    }
}
