package com.sivmusic.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.live.ListenInvite
import com.sivmusic.android.data.live.LiveConnection
import com.sivmusic.android.data.live.ListenTogetherClient
import com.sivmusic.android.data.live.RoomState
import com.sivmusic.android.data.live.RoomSuggestion
import com.sivmusic.android.data.live.RoomTrack
import com.sivmusic.android.data.live.RoomUser
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.data.repository.MusicRepository
import com.sivmusic.android.ui.components.ActionRow
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.LocalSnackbarScope
import com.sivmusic.android.ui.components.MetaPill
import com.sivmusic.android.ui.components.ProgressLine
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivConfirmDialog
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivSegmented
import com.sivmusic.android.ui.components.SivTextField
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.SwitchRow
import com.sivmusic.android.ui.components.formatTime
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivThemeTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ListenTogetherScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val snackbarScope = LocalSnackbarScope.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val client = container.listen
    val repository = container.repository
    val settingsStore = container.settings

    val settings by settingsStore.state.collectAsStateWithLifecycle()
    val connection by client.connection.collectAsStateWithLifecycle()
    val room by client.room.collectAsStateWithLifecycle()
    val suggestions by client.suggestions.collectAsStateWithLifecycle()
    val joinRequests by client.joinRequests.collectAsStateWithLifecycle()
    val myUserId by client.myUserId.collectAsStateWithLifecycle()
    val clientError by client.error.collectAsStateWithLifecycle()

    var mode by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(settings.listenTogetherName) }
    var inviteInput by remember { mutableStateOf("") }
    var serverUrl by remember {
        mutableStateOf(settings.listenTogetherUrl.ifBlank { ListenInvite.DEFAULT_SERVER })
    }
    var showServer by remember { mutableStateOf(false) }
    var activeServer by remember { mutableStateOf(ListenInvite.DEFAULT_SERVER) }
    var localError by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf<String?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    var kickTarget by remember { mutableStateOf<RoomUser?>(null) }
    var showSuggest by remember { mutableStateOf(false) }

    LaunchedEffect(room == null) {
        if (room == null) {
            confirmLeave = false
            kickTarget = null
            showSuggest = false
            copied = null
        }
    }

    val markCopied: (String) -> Unit = { tag ->
        copied = tag
        scope.launch {
            delay(1600)
            if (copied == tag) copied = null
        }
    }
    val copyToClipboard: (String, String, String) -> Unit = { label, value, tag ->
        val ok = runCatching {
            val manager = context.getSystemService(ClipboardManager::class.java) ?: return@runCatching false
            manager.setPrimaryClip(ClipData.newPlainText(label, value))
            true
        }.getOrDefault(false)
        if (ok) {
            markCopied(tag)
            snackbarScope.launch { snackbar.showSnackbar("Copied to clipboard") }
        } else {
            snackbarScope.launch { snackbar.showSnackbar("Couldn't copy to clipboard") }
        }
    }

    val submitHost: () -> Unit = {
        val displayName = name.trim()
        val normalized = ListenTogetherClient.normalizeUrl(serverUrl)
        when {
            displayName.isEmpty() -> localError = "Enter your name"
            normalized == null -> localError = "Enter a ws:// or wss:// server address"
            else -> {
                localError = null
                settingsStore.setListenTogetherName(displayName)
                settingsStore.setListenTogetherUrl(normalized)
                activeServer = normalized
                client.createRoom(normalized, displayName)
            }
        }
    }
    val submitJoin: () -> Unit = {
        val displayName = name.trim()
        val parsed = ListenInvite.parse(inviteInput)
        when {
            displayName.isEmpty() -> localError = "Enter your name"
            parsed == null || parsed.code.isEmpty() ->
                localError = "Paste the room code or invite link from the host"
            else -> {
                val server = parsed.server ?: ListenInvite.DEFAULT_SERVER
                localError = null
                settingsStore.setListenTogetherName(displayName)
                activeServer = server
                client.joinRoom(server, parsed.code, displayName)
            }
        }
    }
    val leaveRoom: () -> Unit = {
        confirmLeave = false
        client.leave()
    }

    val activeRoom = room
    val waiting = activeRoom == null && connection != LiveConnection.DISCONNECTED

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Listen Together",
            onBack = { nav.back() },
        )

        when {
            activeRoom != null -> RoomContent(
                room = activeRoom,
                connection = connection,
                client = client,
                myUserId = myUserId,
                suggestions = suggestions,
                joinRequests = joinRequests,
                clientError = clientError,
                invite = ListenInvite.makeInvite(activeServer, activeRoom.roomCode),
                link = ListenInvite.makeLink(activeServer, activeRoom.roomCode),
                copied = copied,
                onCopyInvite = {
                    copyToClipboard(
                        "Listen Together invite",
                        ListenInvite.makeInvite(activeServer, activeRoom.roomCode),
                        "invite",
                    )
                },
                onCopyLink = {
                    copyToClipboard(
                        "Listen Together link",
                        ListenInvite.makeLink(activeServer, activeRoom.roomCode),
                        "link",
                    )
                },
                onLeave = { confirmLeave = true },
                onOpenSuggest = { showSuggest = true },
                onKick = { user -> kickTarget = user },
            )

            waiting -> WaitingContent(
                connection = connection,
                onCancel = leaveRoom,
            )

            else -> LobbyContent(
                mode = mode,
                onModeChange = {
                    mode = it
                    localError = null
                },
                name = name,
                onNameChange = { name = it.take(32) },
                inviteInput = inviteInput,
                onInviteChange = {
                    inviteInput = it.take(200)
                    localError = null
                },
                serverUrl = serverUrl,
                onServerChange = { serverUrl = it.take(200) },
                showServer = showServer,
                onToggleServer = { showServer = !showServer },
                onUseDefaultServer = {
                    serverUrl = ListenInvite.DEFAULT_SERVER
                    settingsStore.setListenTogetherUrl(ListenInvite.DEFAULT_SERVER)
                },
                errorMessage = (localError ?: clientError)?.takeIf { it.isNotBlank() },
                onDismissError = {
                    localError = null
                    client.clearError()
                },
                onJoin = submitJoin,
                onHost = submitHost,
            )
        }
    }

    if (confirmLeave) {
        SivConfirmDialog(
            title = "Leave room?",
            message = "You'll leave the listening room and stop hearing the host's playback.",
            confirmLabel = "Leave",
            onConfirm = leaveRoom,
            onDismiss = { confirmLeave = false },
            destructive = true,
        )
    }
    kickTarget?.let { user ->
        SivConfirmDialog(
            title = "Remove ${user.username}?",
            message = "They'll be removed from the room and have to ask to join again.",
            confirmLabel = "Remove",
            onConfirm = {
                client.kickUser(user.userId)
                kickTarget = null
            },
            onDismiss = { kickTarget = null },
            destructive = true,
        )
    }
    if (showSuggest && activeRoom != null) {
        SuggestDialog(
            repository = repository,
            onSuggest = { song ->
                client.suggest(song.toRoomTrack())
                showSuggest = false
                snackbarScope.launch { snackbar.showSnackbar("Suggested ${song.title}") }
            },
            onDismiss = { showSuggest = false },
        )
    }
}

@Composable
private fun WaitingContent(
    connection: LiveConnection,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LoadingState(
            message = if (connection == LiveConnection.CONNECTING) {
                "Connecting to the room server…"
            } else {
                "Waiting for the host to let you in…"
            },
        )
        SivButton(
            text = "Cancel",
            onClick = onCancel,
            style = SivButtonStyle.SECONDARY,
        )
    }
}

@Composable
private fun LobbyContent(
    mode: Int,
    onModeChange: (Int) -> Unit,
    name: String,
    onNameChange: (String) -> Unit,
    inviteInput: String,
    onInviteChange: (String) -> Unit,
    serverUrl: String,
    onServerChange: (String) -> Unit,
    showServer: Boolean,
    onToggleServer: () -> Unit,
    onUseDefaultServer: () -> Unit,
    errorMessage: String?,
    onDismissError: () -> Unit,
    onJoin: () -> Unit,
    onHost: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Hear the same music together. Host a room and share the invite, or join one with a code.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SivSegmented(
            options = listOf("Join", "Host"),
            selectedIndex = mode,
            onSelect = onModeChange,
        )

        SivTextField(
            value = name,
            onValueChange = onNameChange,
            modifier = Modifier.fillMaxWidth(),
            label = "Your name",
            placeholder = "How others see you",
            leadingIcon = SivIcons.Users,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        )

        if (errorMessage != null) {
            ErrorBanner(message = errorMessage, onDismiss = onDismissError)
        }

        if (mode == 0) {
            SivTextField(
                value = inviteInput,
                onValueChange = onInviteChange,
                modifier = Modifier.fillMaxWidth(),
                label = "Room code or invite link",
                placeholder = "ABCD or ABCD@listen.example.com",
                leadingIcon = SivIcons.Live,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                ),
            )
            Text(
                text = "Paste the code or link the host shared. A bare code joins on the default server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SivButton(
                text = "Join room",
                onClick = onJoin,
                modifier = Modifier.fillMaxWidth(),
                icon = SivIcons.Live,
            )
        } else {
            SivCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.Top) {
                    androidx.compose.material3.Icon(
                        imageVector = SivIcons.Sparkles,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Start a room and share the invite. You approve who joins and pick what plays.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SivButton(
                text = "Start a room",
                onClick = onHost,
                modifier = Modifier.fillMaxWidth(),
                icon = SivIcons.Live,
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionRow(
                    icon = SivIcons.Cloud,
                    title = if (showServer) "Hide server" else "Change server",
                    subtitle = if (ListenInvite.isDefaultServer(serverUrl)) {
                        "Default server"
                    } else {
                        "Custom server"
                    },
                    onClick = onToggleServer,
                    trailing = if (ListenInvite.isDefaultServer(serverUrl)) null else {
                        { MetaPill(text = "Custom") }
                    },
                )
                if (showServer) {
                    SivTextField(
                        value = serverUrl,
                        onValueChange = onServerChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = "Server address",
                        placeholder = ListenInvite.DEFAULT_SERVER,
                        leadingIcon = SivIcons.Cloud,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    )
                    SivButton(
                        text = "Use default",
                        onClick = onUseDefaultServer,
                        modifier = Modifier.fillMaxWidth(),
                        style = SivButtonStyle.SECONDARY,
                    )
                }
            }
        }

        Text(
            text = "The host approves everyone who joins. No account is needed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RoomContent(
    room: RoomState,
    connection: LiveConnection,
    client: ListenTogetherClient,
    myUserId: String?,
    suggestions: List<RoomSuggestion>,
    joinRequests: List<Pair<String, String>>,
    clientError: String?,
    invite: String,
    link: String,
    copied: String?,
    onCopyInvite: () -> Unit,
    onCopyLink: () -> Unit,
    onLeave: () -> Unit,
    onOpenSuggest: () -> Unit,
    onKick: (RoomUser) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hosting = room.hostId == myUserId && myUserId != null

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 40.dp),
    ) {
        val errorMessage = clientError?.takeIf { it.isNotBlank() }
        if (errorMessage != null) {
            item(key = "error") {
                ErrorBanner(
                    message = errorMessage,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    onDismiss = { client.clearError() },
                )
            }
        }

        item(key = "room-code") {
            RoomCodeCard(
                roomCode = room.roomCode,
                invite = invite,
                link = link,
                connection = connection,
                isHost = hosting,
                copied = copied,
                onCopyInvite = onCopyInvite,
                onCopyLink = onCopyLink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }

        item(key = "now-playing") {
            NowPlayingCard(
                room = room,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }

        if (joinRequests.isNotEmpty()) {
            item(key = "requests-header") {
                SectionHeader(
                    title = "Join requests",
                    subtitle = "Approve people before they enter the room",
                )
            }
            itemsIndexed(
                items = joinRequests,
                key = { index, request -> "request-${request.first}:$index" },
            ) { _, request ->
                JoinRequestRow(
                    username = request.second,
                    onApprove = { client.approveJoin(request.first) },
                    onDecline = { client.rejectJoin(request.first) },
                )
            }
        }

        if (hosting) {
            item(key = "guest-control") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    contentPadding = PaddingValues(4.dp),
                ) {
                    SwitchRow(
                        title = "Let guests control playback",
                        checked = room.guestControl,
                        onCheckedChange = { client.setGuestControl(it) },
                        subtitle = "Guests can pause, skip and seek for everyone",
                    )
                }
            }
        } else {
            item(key = "guest-actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SivButton(
                        text = "Sync to host",
                        onClick = { client.requestSync() },
                        modifier = Modifier.weight(1f),
                        icon = SivIcons.Replay,
                        style = SivButtonStyle.SECONDARY,
                    )
                    SivButton(
                        text = "Suggest",
                        onClick = onOpenSuggest,
                        modifier = Modifier.weight(1f),
                        icon = SivIcons.Plus,
                        style = SivButtonStyle.SECONDARY,
                    )
                }
            }
        }

        if (hosting && suggestions.isNotEmpty()) {
            item(key = "suggestions-header") {
                SectionHeader(title = "Suggestions")
            }
            itemsIndexed(
                items = suggestions,
                key = { index, suggestion -> "suggestion-${suggestion.id}:$index" },
            ) { _, suggestion ->
                SuggestionRow(
                    suggestion = suggestion,
                    isHost = true,
                    onApprove = { client.approveSuggestion(suggestion.id) },
                    onReject = { client.rejectSuggestion(suggestion.id) },
                )
            }
        }

        if (room.queue.isNotEmpty()) {
            item(key = "queue-header") {
                SectionHeader(title = "Up next")
            }
            itemsIndexed(
                items = room.queue,
                key = { index, track -> "queue-${track.id}:$index" },
            ) { _, track ->
                QueueRow(track = track)
            }
        }

        item(key = "people-header") {
            SectionHeader(title = "People", subtitle = "${room.users.size} in the room")
        }
        items(
            items = room.users,
            key = { user -> "user-${user.userId}" },
        ) { user ->
            val isSelf = user.userId == myUserId
            PeopleRow(
                user = user,
                isSelf = isSelf,
                isUserHost = user.userId == room.hostId,
                onMakeHost = if (hosting && !isSelf) {
                    { client.transferHost(user.userId) }
                } else {
                    null
                },
                onKick = if (hosting && !isSelf) {
                    { onKick(user) }
                } else {
                    null
                },
            )
        }

        item(key = "leave") {
            SivButton(
                text = "Leave room",
                onClick = onLeave,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .fillMaxWidth(),
                icon = SivIcons.Close,
                style = SivButtonStyle.SECONDARY,
            )
        }
    }
}

@Composable
private fun RoomCodeCard(
    roomCode: String,
    invite: String,
    link: String,
    connection: LiveConnection,
    isHost: Boolean,
    copied: String?,
    onCopyInvite: () -> Unit,
    onCopyLink: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SivCard(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Room code",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = roomCode,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconAction(
                icon = if (copied == "invite") SivIcons.Check else SivIcons.Copy,
                contentDescription = if (copied == "invite") "Invite copied" else "Copy invite",
                onClick = onCopyInvite,
                tint = if (copied == "invite") SivThemeTokens.colors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconAction(
                icon = if (copied == "link") SivIcons.Check else SivIcons.Share,
                contentDescription = if (copied == "link") "Invite link copied" else "Copy invite link",
                onClick = onCopyLink,
                enabled = link.isNotEmpty(),
                tint = if (copied == "link") SivThemeTokens.colors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (invite.isNotEmpty() && invite != roomCode) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = invite,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (connection) {
                LiveConnection.IN_ROOM -> MetaPill(
                    text = "Live",
                    tint = SivThemeTokens.colors.success,
                )

                LiveConnection.CONNECTED -> MetaPill(
                    text = "Connection lost",
                    tint = SivThemeTokens.colors.warning,
                )

                else -> MetaPill(
                    text = "Connecting…",
                    tint = SivThemeTokens.colors.warning,
                )
            }
            if (isHost) {
                MetaPill(text = "You're hosting")
            } else {
                MetaPill(text = "Guest")
            }
        }
    }
}

@Composable
private fun NowPlayingCard(
    room: RoomState,
    modifier: Modifier = Modifier,
) {
    val track = room.currentTrack
    SivCard(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Now playing",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (track == null) {
            Text(
                text = "Nothing playing yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SivCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SivCover(
                model = track.thumbnail,
                contentDescription = track.title,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (track.artist.isNotBlank()) {
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        var nowTick by remember(track.id) { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(room.isPlaying, room.lastUpdateMs, room.positionMs, track.id) {
            nowTick = System.currentTimeMillis()
            if (!room.isPlaying) return@LaunchedEffect
            while (true) {
                delay(1000L)
                nowTick = System.currentTimeMillis()
            }
        }
        val position = room.livePositionMs(nowTick)
        val duration = track.durationMs
        val progress = if (duration > 0L) {
            (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
        ProgressLine(progress = progress)
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatTime(position),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (duration > 0L) {
                Text(
                    text = formatTime(duration),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun JoinRequestRow(
    username: String,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = username,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconAction(
            icon = SivIcons.Check,
            contentDescription = "Approve $username",
            onClick = onApprove,
            tint = SivThemeTokens.colors.success,
        )
        IconAction(
            icon = SivIcons.Close,
            contentDescription = "Decline $username",
            onClick = onDecline,
            tint = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun SuggestionRow(
    suggestion: RoomSuggestion,
    isHost: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = suggestion.track
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .padding(
                start = 20.dp,
                end = if (isHost) 8.dp else 20.dp,
                top = 6.dp,
                bottom = 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SivCover(
            model = track.thumbnail,
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = buildList {
                if (track.artist.isNotBlank()) add(track.artist)
                if (suggestion.fromUsername.isNotBlank()) add("from ${suggestion.fromUsername}")
            }.joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isHost) {
            IconAction(
                icon = SivIcons.Check,
                contentDescription = "Approve ${track.title}",
                onClick = onApprove,
                tint = SivThemeTokens.colors.success,
            )
            IconAction(
                icon = SivIcons.Close,
                contentDescription = "Dismiss ${track.title}",
                onClick = onReject,
                tint = MaterialTheme.colorScheme.error,
            )
        } else {
            Spacer(Modifier.width(8.dp))
            MetaPill(text = "Waiting for host")
        }
    }
}

@Composable
private fun QueueRow(
    track: RoomTrack,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SivCover(
            model = track.thumbnail,
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val queuedBy = track.queuedBy?.takeIf { it.isNotBlank() }
            val subtitle = buildList {
                if (track.artist.isNotBlank()) add(track.artist)
                if (queuedBy != null) add("Queued by $queuedBy")
            }.joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (track.durationMs > 0L) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatTime(track.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PeopleRow(
    user: RoomUser,
    isSelf: Boolean,
    isUserHost: Boolean,
    onMakeHost: (() -> Unit)?,
    onKick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val hasActions = onMakeHost != null || onKick != null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(
                start = 20.dp,
                end = if (hasActions) 8.dp else 20.dp,
                top = 4.dp,
                bottom = 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SivCover(
            model = null,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            placeholderIcon = SivIcons.Users,
            shape = CircleShape,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val label = if (isSelf) "${user.username} (You)" else user.username
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val role = if (isUserHost) "Host" else "Guest"
            val status = if (user.isConnected) role else "$role · reconnecting"
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isUserHost) {
            MetaPill(text = "Host")
            if (hasActions) Spacer(Modifier.width(4.dp))
        }
        if (onMakeHost != null) {
            IconAction(
                icon = SivIcons.Check,
                contentDescription = "Make ${user.username} host",
                onClick = onMakeHost,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        if (onKick != null) {
            IconAction(
                icon = SivIcons.Close,
                contentDescription = "Remove ${user.username}",
                onClick = onKick,
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SuggestDialog(
    repository: MusicRepository,
    onSuggest: (Song) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var retryTick by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Load<List<Song>>?>(null) }

    LaunchedEffect(query, retryTick) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            result = Load.Ok(emptyList())
            return@LaunchedEffect
        }
        result = null
        delay(300)
        result = when (val r = repository.searchAll(needle)) {
            is Load.Ok -> Load.Ok(r.value.songs.take(12).map { it.toSong() })
            is Load.Err -> Load.Err(r.message)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = "Suggest a track",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SivTextField(
                    value = query,
                    onValueChange = { query = it.take(100) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "Search songs",
                    leadingIcon = SivIcons.Search,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                )
                when (val r = result) {
                    null -> LoadingState(message = "Searching…")

                    is Load.Err -> ErrorState(
                        message = r.message,
                        onRetry = { retryTick++ },
                    )

                    is Load.Ok -> when {
                        query.isBlank() -> Text(
                            text = "Type a song or artist to suggest it to the room.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )

                        r.value.isEmpty() -> Text(
                            text = "No songs match \"${query.trim()}\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )

                        else -> LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp),
                        ) {
                            itemsIndexed(
                                items = r.value,
                                key = { index, song -> "suggest-${song.videoId}:$index" },
                            ) { _, song ->
                                SongRow(
                                    song = song,
                                    onClick = { onSuggest(song) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

private fun Song.toRoomTrack(): RoomTrack = RoomTrack(
    id = videoId,
    title = title,
    artist = artists,
    thumbnail = thumbnail,
    durationMs = if (durationMs > 0L) durationMs else durationSeconds * 1000L,
)
