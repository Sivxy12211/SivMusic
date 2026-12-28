package com.sivmusic.android.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.BrowseKind
import com.sivmusic.android.data.model.LocalPlaylist
import com.sivmusic.android.data.model.LocalTrack
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import kotlinx.coroutines.launch

@Composable
fun SongRow(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    subtitleOverride: String? = null,
    showArtwork: Boolean = true,
    onMore: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(if (isCurrent) colors.primary.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArtwork) {
            SivCover(
                model = song.thumbnail,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                shape = RoundedCornerShape(SivRadius.artwork),
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCurrent) {
                    Icon(
                        imageVector = SivIcons.Equalizer,
                        contentDescription = if (isPlaying) "Now playing" else "Paused",
                        tint = colors.primary,
                        modifier = Modifier
                            .size(16.dp)
                            .padding(end = 0.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isCurrent) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (song.explicit) {
                    Spacer(Modifier.width(6.dp))
                    ExplicitBadge()
                }
            }
            val subtitle = subtitleOverride ?: song.artists
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            val duration = if (song.durationMs > 0L) formatTime(song.durationMs) else song.duration.orEmpty()
            if (duration.isNotBlank()) {
                Text(
                    text = duration,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = if (onMore == null) 8.dp else 0.dp),
                )
            }
            if (onMore != null) {
                IconAction(
                    icon = SivIcons.More,
                    contentDescription = "More options for ${song.title}",
                    onClick = onMore,
                )
            }
        }
    }
}

@Composable
fun MediaCard(
    item: BrowseItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = if (item.kind == BrowseKind.ARTIST) CircleShape else RoundedCornerShape(SivRadius.card)
    val coverShape = if (item.kind == BrowseKind.ARTIST) CircleShape else RoundedCornerShape(SivRadius.artwork)
    val placeholder = when (item.kind) {
        BrowseKind.ARTIST -> SivIcons.Users
        BrowseKind.ALBUM -> SivIcons.Library
        BrowseKind.PLAYLIST -> SivIcons.Queue
        BrowseKind.SONG -> SivIcons.Note
    }
    Column(
        modifier = modifier
            .width(148.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(bottom = 4.dp),
    ) {
        SivCover(
            model = item.thumbnail,
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            shape = coverShape,
            placeholderIcon = placeholder,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = item.subtitle ?: item.duration
        if (!sub.isNullOrBlank()) {
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun HorizontalSection(
    title: String,
    items: List<BrowseItem>,
    onItemClick: (BrowseItem) -> Unit,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
) {
    if (items.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = title,
            actionLabel = if (onMore != null) "See all" else null,
            onAction = onMore,
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                items = items,
                key = { index, item -> "${item.kind}:${item.id}:$index" },
            ) { _, item ->
                MediaCard(item = item, onClick = { onItemClick(item) })
            }
        }
    }
}

/** Shared inline picker used inside the song action sheet and the bulk add sheet. */
@Composable
private fun PlaylistPicker(
    songs: List<Song>,
    playlists: List<LocalPlaylist>?,
    onDone: () -> Unit,
    onNewPlaylist: () -> Unit,
) {
    val repo = LocalContainer.current.repository
    val snackbar = LocalSnackbar.current
    val appScope = LocalSnackbarScope.current
    if (playlists == null) {
        LoadingState(message = "Loading playlists…")
        return
    }
    if (playlists.isEmpty()) {
        EmptyState(
            icon = SivIcons.PlaylistAdd,
            title = "No playlists yet",
            message = "Create a playlist and these songs land in it right away.",
            actionLabel = "New playlist",
            onAction = onNewPlaylist,
        )
        return
    }
    Column(Modifier.fillMaxWidth()) {
        ActionRow(
            icon = SivIcons.Plus,
            title = "New playlist",
            onClick = onNewPlaylist,
        )
        SivDivider()
        playlists.forEach { playlist ->
            ActionRow(
                icon = SivIcons.Queue,
                title = playlist.title,
                subtitle = "${playlist.songs.size} songs",
                onClick = {
                    appScope.launch {
                        val added = repo.addToPlaylist(playlist.id, songs)
                        onDone()
                        val message = if (added > 0) {
                            "Added ${if (songs.size == 1) "song" else "${added} songs"} to ${playlist.title}"
                        } else {
                            "Already in ${playlist.title}"
                        }
                        snackbar.showSnackbar(message)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionsSheet(
    song: Song,
    onDismiss: () -> Unit,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    removeLabel: String = "Remove",
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
) {
    val container = LocalContainer.current
    val repo = container.repository
    val snackbar = LocalSnackbar.current
    val appScope = LocalSnackbarScope.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    val isLocal = LocalTrack.isLocalId(song.videoId)
    var saved by remember(song.videoId) { mutableStateOf(false) }
    var downloaded by remember(song.videoId) { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var playlists by remember { mutableStateOf<List<LocalPlaylist>?>(null) }
    var showCreate by remember { mutableStateOf(false) }

    LaunchedEffect(song.videoId) {
        saved = repo.isSongSaved(song.videoId)
        downloaded = if (isLocal) false else repo.downloadEntry(song.videoId) != null
    }
    LaunchedEffect(showPicker) {
        if (showPicker) playlists = repo.playlists()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = SivRadius.sheet, topEnd = SivRadius.sheet),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showPicker) {
                    IconAction(
                        icon = SivIcons.ArrowBack,
                        contentDescription = "Back to song actions",
                        onClick = { showPicker = false },
                    )
                }
                SivCover(
                    model = song.thumbnail,
                    contentDescription = null,
                    modifier = Modifier.size(52.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (showPicker) "Add to playlist" else song.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (showPicker) "${song.title} · ${song.artists}" else song.artists,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (showPicker) {
                PlaylistPicker(
                    songs = listOf(song),
                    playlists = playlists,
                    onDone = onDismiss,
                    onNewPlaylist = { showCreate = true },
                )
            } else {
                onPlayNext?.let { action ->
                    ActionRow(
                        icon = SivIcons.Next,
                        title = "Play next",
                        onClick = {
                            onDismiss()
                            action()
                        },
                    )
                }
                onAddToQueue?.let { action ->
                    ActionRow(
                        icon = SivIcons.Queue,
                        title = "Add to queue",
                        onClick = {
                            onDismiss()
                            action()
                        },
                    )
                }
                if (canMoveUp && onMoveUp != null) {
                    ActionRow(
                        icon = SivIcons.Sort,
                        title = "Move up",
                        onClick = {
                            onDismiss()
                            onMoveUp()
                        },
                    )
                }
                if (canMoveDown && onMoveDown != null) {
                    ActionRow(
                        icon = SivIcons.Sort,
                        title = "Move down",
                        onClick = {
                            onDismiss()
                            onMoveDown()
                        },
                    )
                }
                ActionRow(
                    icon = if (saved) SivIcons.HeartFilled else SivIcons.Heart,
                    title = if (saved) "Remove from library" else "Save to library",
                    onClick = {
                        appScope.launch {
                            val nowSaved = repo.toggleSongSaved(song)
                            saved = nowSaved
                            snackbar.showSnackbar(if (nowSaved) "Saved to library" else "Removed from library")
                        }
                    },
                )
                ActionRow(
                    icon = SivIcons.PlaylistAdd,
                    title = "Add to playlist",
                    onClick = { showPicker = true },
                )
                if (isLocal) {
                    ActionRow(
                        icon = SivIcons.Folder,
                        title = "Local file",
                        subtitle = "Stored on this device",
                        onClick = onDismiss,
                    )
                } else {
                    when {
                        downloaded -> ActionRow(
                            icon = SivIcons.DownloadDone,
                            title = "Downloaded for offline",
                            onClick = {
                                onDismiss()
                                appScope.launch { snackbar.showSnackbar("Already downloaded") }
                            },
                        )
                        else -> ActionRow(
                            icon = SivIcons.Download,
                            title = "Download for offline",
                            onClick = {
                                repo.enqueueDownload(song)
                                onDismiss()
                                appScope.launch { snackbar.showSnackbar("Download started") }
                            },
                        )
                    }
                }
                if (!song.albumId.isNullOrBlank()) {
                    ActionRow(
                        icon = SivIcons.Library,
                        title = "Go to album",
                        subtitle = song.album,
                        onClick = {
                            onDismiss()
                            nav.openAlbum(song.albumId)
                        },
                    )
                }
                if (!song.artistId.isNullOrBlank()) {
                    ActionRow(
                        icon = SivIcons.Users,
                        title = "Go to artist",
                        subtitle = song.artists.takeIf { it.isNotBlank() },
                        onClick = {
                            onDismiss()
                            nav.openArtist(song.artistId)
                        },
                    )
                }
                if (!isLocal) {
                    ActionRow(
                        icon = SivIcons.Share,
                        title = "Share song",
                        onClick = {
                            val url = "https://music.youtube.com/watch?v=${song.videoId}"
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, song.title)
                                putExtra(Intent.EXTRA_TEXT, "${song.title} — ${song.artists}\n$url")
                            }
                            runCatching { context.startActivity(Intent.createChooser(send, "Share song")) }
                            onDismiss()
                        },
                    )
                }
                if (onRemove != null) {
                    ActionRow(
                        icon = SivIcons.Delete,
                        title = removeLabel,
                        destructive = true,
                        onClick = {
                            onDismiss()
                            onRemove()
                        },
                    )
                }
            }
        }
    }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = { name, description ->
                showCreate = false
                scope.launch {
                    val playlist = repo.createPlaylist(title = name, description = description, songs = listOf(song))
                    onDismiss()
                    snackbar.showSnackbar("Added to ${playlist.title}")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(
    songs: List<Song>,
    onDismiss: () -> Unit,
) {
    val repo = LocalContainer.current.repository
    val snackbar = LocalSnackbar.current
    val appScope = LocalSnackbarScope.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<LocalPlaylist>?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(refresh) { playlists = repo.playlists() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = SivRadius.sheet, topEnd = SivRadius.sheet),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = if (songs.size == 1) "Add song to playlist" else "Add ${songs.size} songs to playlist",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            PlaylistPicker(
                songs = songs,
                playlists = playlists,
                onDone = onDismiss,
                onNewPlaylist = { showCreate = true },
            )
        }
    }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = { name, description ->
                showCreate = false
                scope.launch {
                    repo.createPlaylist(title = name, description = description, songs = songs)
                    appScope.launch { snackbar.showSnackbar("Added to $name") }
                    onDismiss()
                }
            },
        )
    }
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String?) -> Unit,
    initialName: String = "",
    initialDescription: String? = null,
    title: String = "New playlist",
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var description by remember(initialDescription) { mutableStateOf(initialDescription.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SivTextField(
                    value = name,
                    onValueChange = { name = it.take(120) },
                    modifier = Modifier.fillMaxWidth(),
                    label = "Name",
                    placeholder = "Late night drive",
                    singleLine = true,
                )
                SivTextField(
                    value = description,
                    onValueChange = { description = it.take(400) },
                    modifier = Modifier.fillMaxWidth(),
                    label = "Description (optional)",
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.trim(), description.trim().takeIf { it.isNotEmpty() }) },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(percent = SivRadius.pill),
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun SleepTimerDialog(onDismiss: () -> Unit) {
    val controller = LocalContainer.current.controller
    val options = listOf(15, 30, 45, 60, 90)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Sleep timer", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { minutes ->
                    ActionRow(
                        icon = SivIcons.Moon,
                        title = "$minutes minutes",
                        onClick = {
                            controller.setSleepTimerMinutes(minutes)
                            onDismiss()
                        },
                    )
                }
                ActionRow(
                    icon = SivIcons.Close,
                    title = "Turn off timer",
                    onClick = {
                        controller.setSleepTimerMinutes(null)
                        onDismiss()
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/** Compact label + value line used inside settings and stat cards. */
@Composable
fun LabelValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Small pill used for live status, source names and metadata. */
@Composable
fun MetaPill(text: String, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(percent = SivRadius.pill))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Semantic wrapper for a chip row that scrolls horizontally. */
@Composable
fun ChipRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() } }
    }
}
