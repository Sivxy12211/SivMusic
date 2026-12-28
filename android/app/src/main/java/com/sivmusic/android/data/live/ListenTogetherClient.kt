package com.sivmusic.android.data.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

enum class LiveConnection { DISCONNECTED, CONNECTING, CONNECTED, IN_ROOM }

/** WebSocket client for Listen Together rooms. Transport only; the player decides what to play. */
class ListenTogetherClient(private val http: OkHttpClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: WebSocket? = null
    private var pingJob: Job? = null

    private val _connection = MutableStateFlow(LiveConnection.DISCONNECTED)
    val connection: StateFlow<LiveConnection> = _connection.asStateFlow()
    private val _room = MutableStateFlow<RoomState?>(null)
    val room: StateFlow<RoomState?> = _room.asStateFlow()
    private val _suggestions = MutableStateFlow<List<RoomSuggestion>>(emptyList())
    val suggestions: StateFlow<List<RoomSuggestion>> = _suggestions.asStateFlow()
    private val _joinRequests = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val joinRequests: StateFlow<List<Pair<String, String>>> = _joinRequests.asStateFlow()
    private val _myUserId = MutableStateFlow<String?>(null)
    val myUserId: StateFlow<String?> = _myUserId.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ServerEvent> = _events.asSharedFlow()
    private var sessionToken: String? = null
    private var pendingCreate: String? = null
    private var pendingJoin: Pair<String, String>? = null

    fun connect(url: String) {
        if (_connection.value != LiveConnection.DISCONNECTED) return
        val wsUrl = normalizeUrl(url) ?: run {
            _error.value = "Enter a ws:// or wss:// server address"
            return
        }
        val request = try {
            Request.Builder().url(wsUrl).build()
        } catch (_: IllegalArgumentException) {
            _error.value = "Enter a valid server address"
            return
        }
        _error.value = null
        _connection.value = LiveConnection.CONNECTING
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connection.value = LiveConnection.CONNECTED
                val token = sessionToken
                val create = pendingCreate
                val join = pendingJoin
                when {
                    token != null -> webSocket.send(ListenCodec.reconnect(token))
                    create != null -> webSocket.send(ListenCodec.createRoom(create))
                    join != null -> webSocket.send(ListenCodec.joinRoom(join.first, join.second))
                }
                if (create != null || join != null) {
                    pendingCreate = null
                    pendingJoin = null
                }
                startPing(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!isInboundMessageAllowed(text)) return
                val event = ListenCodec.decodeServer(text) ?: return
                handle(event)
                _events.tryEmit(event)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                disconnected(reason.ifBlank { null })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                disconnected(t.message ?: "Connection failed")
            }
        })
    }

    private fun handle(event: ServerEvent) {
        when (event) {
            is ServerEvent.RoomCreated -> {
                sessionToken = event.sessionToken
                _myUserId.value = event.userId
                _room.value = event.state
                _connection.value = LiveConnection.IN_ROOM
            }
            is ServerEvent.JoinApproved -> {
                sessionToken = event.sessionToken
                _myUserId.value = event.userId
                _room.value = event.state
                _connection.value = LiveConnection.IN_ROOM
                _joinRequests.value = emptyList()
            }
            is ServerEvent.JoinRejected -> {
                _error.value = event.reason.ifBlank { "Join request was declined" }
            }
            is ServerEvent.Reconnected -> {
                _myUserId.value = event.userId
                _room.value = event.state
                _connection.value = LiveConnection.IN_ROOM
            }
            is ServerEvent.JoinRequest -> {
                _joinRequests.value = appendJoinRequest(_joinRequests.value, event.userId, event.username)
            }
            is ServerEvent.SyncState -> _room.value = event.state
            is ServerEvent.UserJoined -> _room.value = _room.value?.let { r -> r.copy(users = appendRoomUser(r.users, event.user)) }
            is ServerEvent.UserLeft -> {
                _room.value = _room.value?.let { r -> r.copy(users = r.users.filterNot { it.userId == event.userId }) }
                _suggestions.value = _suggestions.value.filterNot { it.fromUserId == event.userId }
            }
            is ServerEvent.UserDisconnected -> _room.value = _room.value?.let { r ->
                r.copy(users = r.users.map { if (it.userId == event.userId) it.copy(isConnected = false) else it })
            }
            is ServerEvent.UserReconnected -> _room.value = _room.value?.let { r ->
                r.copy(users = r.users.map { if (it.userId == event.userId) it.copy(isConnected = true) else it })
            }
            is ServerEvent.HostChanged -> {
                _room.value = _room.value?.let { r ->
                    r.copy(hostId = event.hostId, users = r.users.map { it.copy(isHost = it.userId == event.hostId) })
                }
                if (event.hostId == _myUserId.value) _error.value = "You are hosting now"
            }
            is ServerEvent.SyncPlayback -> {
                val r = _room.value ?: return
                val p = event.playback
                _room.value = r.copy(
                    currentTrack = p.track ?: r.currentTrack,
                    queue = p.queue ?: r.queue,
                    isPlaying = if (p.kind == "play" || p.kind == "pause") p.playing else r.isPlaying,
                    positionMs = if (p.kind == "seek" || p.kind == "change_track" || p.kind == "play") p.positionMs else r.positionMs,
                    lastUpdateMs = System.currentTimeMillis(),
                    volume = if (p.kind == "set_volume") p.volume else r.volume,
                    shuffle = p.shuffle ?: r.shuffle,
                    repeat = p.repeat ?: r.repeat,
                )
            }
            is ServerEvent.SuggestionReceived -> {
                _suggestions.value = appendSuggestion(_suggestions.value, event.suggestion)
            }
            is ServerEvent.SuggestionApproved -> {
                _suggestions.value = _suggestions.value.filterNot { it.id == event.id }
            }
            is ServerEvent.SuggestionRejected -> {
                _suggestions.value = _suggestions.value.filterNot { it.id == event.id }
                _error.value = event.reason.ifBlank { "Suggestion declined" }
            }
            is ServerEvent.Kicked -> {
                _error.value = event.reason.ifBlank { "Removed from the room" }
                resetRoom()
            }
            is ServerEvent.ServerError -> _error.value = event.message.ifBlank { event.code }
            is ServerEvent.GuestControl -> _room.value = _room.value?.let { it.copy(guestControl = event.on) }
            ServerEvent.Pong -> Unit
        }
    }

    private fun startPing(ws: WebSocket) {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                delay(PING_INTERVAL_MS)
                if (!ws.send(ListenCodec.ping())) break
            }
        }
    }

    private fun disconnected(reason: String?) {
        pingJob?.cancel()
        socket = null
        if (reason != null && _room.value != null) _error.value = reason
        if (_room.value == null) {
            _connection.value = LiveConnection.DISCONNECTED
        } else {
            _connection.value = LiveConnection.CONNECTED
        }
    }

    private fun resetRoom() {
        sessionToken = null
        _room.value = null
        _suggestions.value = emptyList()
        _joinRequests.value = emptyList()
        _myUserId.value = null
        _connection.value = if (socket != null) LiveConnection.CONNECTED else LiveConnection.DISCONNECTED
    }

    private fun send(raw: String): Boolean = socket?.send(raw) ?: false

    fun createRoom(url: String, username: String) {
        pendingCreate = username.trim().ifEmpty { "Host" }
        if (_connection.value == LiveConnection.DISCONNECTED) connect(url) else send(ListenCodec.createRoom(pendingCreate!!)).also { pendingCreate = null }
    }

    fun joinRoom(url: String, code: String, username: String) {
        val pair = code.trim().uppercase() to username.trim().ifEmpty { "Guest" }
        pendingJoin = pair
        if (_connection.value == LiveConnection.DISCONNECTED) connect(url) else send(ListenCodec.joinRoom(pair.first, pair.second)).also { pendingJoin = null }
    }

    fun leave() {
        send(ListenCodec.leaveRoom())
        sessionToken = null
        resetRoom()
        _connection.value = LiveConnection.DISCONNECTED
        pingJob?.cancel()
        socket?.close(1000, "leave")
        socket = null
    }

    fun approveJoin(userId: String) {
        if (send(ListenCodec.approveJoin(userId))) {
            _joinRequests.value = _joinRequests.value.filterNot { it.first == userId }
        }
    }

    fun rejectJoin(userId: String) {
        if (send(ListenCodec.rejectJoin(userId))) {
            _joinRequests.value = _joinRequests.value.filterNot { it.first == userId }
        }
    }

    fun kickUser(userId: String) { send(ListenCodec.kickUser(userId)) }
    fun transferHost(userId: String) { send(ListenCodec.transferHost(userId)) }
    fun sendPlayback(p: ListenPlayback) { send(ListenCodec.playback(p)) }
    fun suggest(track: RoomTrack) { send(ListenCodec.suggest(track)) }
    fun approveSuggestion(id: String) { send(ListenCodec.approveSuggestion(id)) }
    fun rejectSuggestion(id: String) { send(ListenCodec.rejectSuggestion(id)) }
    fun requestSync() { send(ListenCodec.requestSync()) }
    fun setGuestControl(on: Boolean) { send(ListenCodec.setGuestControl(on)) }
    fun clearError() { _error.value = null }

    fun dispose() {
        pingJob?.cancel()
        socket?.close(1000, "bye")
        socket = null
        scope.cancel()
    }

    companion object {
        private const val PING_INTERVAL_MS = 20_000L
        const val MAX_MESSAGE_CHARS = 512 * 1024

        fun normalizeUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val schemeEnd = trimmed.indexOf("://")
            val withScheme = if (schemeEnd <= 0) {
                "wss://$trimmed"
            } else {
                val rest = trimmed.substring(schemeEnd + 3)
                when (trimmed.substring(0, schemeEnd).lowercase()) {
                    "ws", "wss" -> trimmed
                    "https" -> "wss://$rest"
                    "http" -> "ws://$rest"
                    else -> return null
                }
            }
            val rest = withScheme.substringAfter("://")
            if (rest.isBlank() || rest.startsWith("/") || rest.startsWith(":")) return null
            if (rest.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
            return withScheme
        }
    }
}

internal const val MAX_ROOM_LIST = 50
internal const val MAX_ROOM_USERS = 100

// OkHttp has no WebSocket frame cap, so this bounds decode/retention rather than the initial read.
internal fun isInboundMessageAllowed(text: String): Boolean =
    text.length <= ListenTogetherClient.MAX_MESSAGE_CHARS

internal fun appendJoinRequest(
    list: List<Pair<String, String>>,
    userId: String,
    username: String,
): List<Pair<String, String>> =
    (list.filterNot { it.first == userId } + (userId to username)).takeLast(MAX_ROOM_LIST)

internal fun appendSuggestion(
    list: List<RoomSuggestion>,
    suggestion: RoomSuggestion,
): List<RoomSuggestion> =
    (list.filterNot { it.id == suggestion.id } + suggestion).takeLast(MAX_ROOM_LIST)

internal fun appendRoomUser(
    list: List<RoomUser>,
    user: RoomUser,
): List<RoomUser> =
    (list.filterNot { it.userId == user.userId } + user).takeLast(MAX_ROOM_USERS)
