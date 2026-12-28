package com.sivmusic.android.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.LocalPlaylist
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.ui.components.CreatePlaylistDialog
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivConfirmDialog
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalPlaylistScreen(playlistId: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val repository = container.repository
    val playerState by container.controller.state.collectAsStateWithLifecycle()

    var playlist by remember { mutableStateOf<LocalPlaylist?>(null) }
    var downloadedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var sheetIndex by remember { mutableStateOf<Int?>(null) }
    var showEdit by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showAddSongs by remember { mutableStateOf(false) }
    var descExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(playlistId, reloadTick) {
        loading = true
        error = null
        val found = repository.playlistById(playlistId)
        playlist = found
        if (found == null) error = "This playlist no longer exists."
        downloadedIds = repository.downloadedIds()
        loading = false
    }

    val current = playlist

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = current?.title ?: "Playlist",
            onBack = { nav.back() },
            actions = {
                if (current != null) {
                    IconAction(
                        icon = SivIcons.Edit,
                        contentDescription = "Edit playlist",
                        onClick = { showEdit = true },
                    )
                    IconAction(
                        icon = SivIcons.Delete,
                        contentDescription = "Delete playlist",
                        onClick = { showDelete = true },
                    )
                }
            },
        )

        when {
            loading && current == null -> LoadingState(
                message = "Loading playlist.",
                modifier = Modifier.padding(top = 64.dp),
            )
            current == null -> ErrorState(
                message = error ?: "This playlist is unavailable.",
                onRetry = { reloadTick += 1 },
                modifier = Modifier.padding(top = 64.dp),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val cover = current.songs.firstOrNull { !it.thumbnail.isNullOrBlank() }?.thumbnail ?: current.thumbnail
                        SivCover(
                            model = cover,
                            contentDescription = "Cover art for ${current.title}",
                            modifier = Modifier
                                .width(184.dp)
                                .height(184.dp),
                            shape = RoundedCornerShape(SivRadius.card),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = current.title,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        val meta = listOfNotNull(
                            if (current.songs.isNotEmpty()) "${current.songs.size} songs" else "Empty playlist",
                            if (current.songs.isNotEmpty()) formatDurationMs(current.songs.sumOf { it.durationMs }) else null,
                            if (current.updatedAt > 0L) "Updated ${formatRelativeTime(current.updatedAt)}" else null,
                        ).joinToString(" · ")
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        val description = current.description
                        if (!description.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = if (descExpanded) 12 else 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { descExpanded = !descExpanded },
                            )
                            TextButton(onClick = { descExpanded = !descExpanded }) {
                                Text(if (descExpanded) "Show less" else "Read more")
                            }
                        }
                    }
                }
                item {
                    ActionButtonsRow(
                        onPlay = {
                            if (current.songs.isNotEmpty()) {
                                playAndOpen(container, nav, current.songs, 0, current.title, current.id)
                            }
                        },
                        onShuffle = {
                            if (current.songs.isNotEmpty()) {
                                shuffleAndOpen(container, nav, current.songs, current.title, current.id)
                            }
                        },
                        onDownload = {
                            val pending = current.songs.filter { it.videoId !in downloadedIds }
                            if (pending.isEmpty()) {
                                scope.launch { snackbar.showSnackbar("Every track is already downloaded.") }
                            } else {
                                repository.enqueueDownloads(pending)
                                scope.launch { snackbar.showSnackbar("Queued ${pending.size} downloads") }
                            }
                        },
                        enabled = current.songs.isNotEmpty(),
                        extra = {
                            SivButton(
                                text = "Add songs",
                                icon = SivIcons.Plus,
                                style = SivButtonStyle.SECONDARY,
                                onClick = { showAddSongs = true },
                            )
                        },
                    )
                }
                if (current.songs.isEmpty()) {
                    item {
                        EmptyState(
                            icon = SivIcons.Note,
                            title = "No songs yet",
                            message = "Add saved songs to build this playlist.",
                            actionLabel = "Add songs",
                            onAction = { showAddSongs = true },
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                } else {
                    item {
                        SectionHeader(
                            title = "Tracks",
                            subtitle = "${current.songs.size} songs · ${formatDurationMs(current.songs.sumOf { it.durationMs })}",
                        )
                    }
                    itemsIndexed(
                        items = current.songs,
                        key = { index, song -> "lp-${song.videoId}:$index" },
                    ) { index, song ->
                        SongRow(
                            song = song,
                            onClick = {
                                playAndOpen(container, nav, current.songs, index, current.title, current.id)
                            },
                            isCurrent = playerState.current?.videoId == song.videoId,
                            isPlaying = playerState.isPlaying,
                            onMore = { sheetIndex = index },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
    }

    val activeIndex = sheetIndex
    if (activeIndex != null && current != null) {
        val song = current.songs.getOrNull(activeIndex)
        if (song == null) {
            LaunchedEffect(activeIndex, current.songs.size) { sheetIndex = null }
        } else {
            SongActionsSheet(
                song = song,
                onDismiss = { sheetIndex = null },
                onPlayNext = { container.controller.playNext(song) },
                onAddToQueue = { container.controller.addToQueue(song) },
                removeLabel = "Remove from playlist",
                onRemove = {
                    scope.launch {
                        repository.removeFromPlaylist(current.id, song.videoId)
                        snackbar.showSnackbar("Removed from ${current.title}")
                        reloadTick += 1
                    }
                },
                onMoveUp = {
                    if (activeIndex > 0) {
                        val ordered = current.songs.toMutableList()
                        val tmp = ordered[activeIndex]
                        ordered[activeIndex] = ordered[activeIndex - 1]
                        ordered[activeIndex - 1] = tmp
                        scope.launch {
                            repository.reorderPlaylist(current.id, ordered.map { it.videoId })
                            reloadTick += 1
                        }
                    }
                },
                onMoveDown = {
                    if (activeIndex < current.songs.lastIndex) {
                        val ordered = current.songs.toMutableList()
                        val tmp = ordered[activeIndex]
                        ordered[activeIndex] = ordered[activeIndex + 1]
                        ordered[activeIndex + 1] = tmp
                        scope.launch {
                            repository.reorderPlaylist(current.id, ordered.map { it.videoId })
                            reloadTick += 1
                        }
                    }
                },
                canMoveUp = activeIndex > 0,
                canMoveDown = activeIndex < current.songs.lastIndex,
            )
        }
    }

    if (showAddSongs && current != null) {
        var saved by remember { mutableStateOf<List<Song>?>(null) }
        var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        LaunchedEffect(Unit) {
            saved = repository.savedSongs()
        }
        ModalBottomSheet(
            onDismissRequest = { showAddSongs = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = SivRadius.sheet, topEnd = SivRadius.sheet),
        ) {
            val existing = remember(current.songs) { current.songs.map { it.videoId }.toSet() }
            val loaded = saved
            val candidates = remember(loaded, existing) { loaded?.filter { it.videoId !in existing }.orEmpty() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
            ) {
                Text("Add songs", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Choose saved songs to add to ${current.title}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                when {
                    loaded == null -> LoadingState(message = "Loading saved songs.")
                    candidates.isEmpty() -> Text(
                        text = "Every saved song is already in this playlist.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(candidates, key = { it.videoId }) { song ->
                                val checked = song.videoId in selected
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .clip(RoundedCornerShape(SivRadius.artwork))
                                        .clickable(role = Role.Checkbox) {
                                            selected = if (checked) selected - song.videoId else selected + song.videoId
                                        }
                                        .padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { on ->
                                            selected = if (on) selected + song.videoId else selected - song.videoId
                                        },
                                    )
                                    SivCover(
                                        model = song.thumbnail,
                                        contentDescription = null,
                                        modifier = Modifier.size(40.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = song.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = song.artists.ifBlank { "Unknown artist" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        SivButton(
                            text = if (selected.isEmpty()) "Add songs" else "Add ${selected.size} songs",
                            icon = SivIcons.Plus,
                            enabled = selected.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val toAdd = candidates.filter { it.videoId in selected }
                                if (toAdd.isNotEmpty()) {
                                    scope.launch {
                                        val added = repository.addToPlaylist(current.id, toAdd)
                                        showAddSongs = false
                                        snackbar.showSnackbar("Added $added songs to ${current.title}")
                                        reloadTick += 1
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showEdit && current != null) {
        CreatePlaylistDialog(
            onDismiss = { showEdit = false },
            onCreate = { name, description ->
                showEdit = false
                scope.launch {
                    repository.updatePlaylist(current.id, name, description)
                    snackbar.showSnackbar("Playlist updated")
                    reloadTick += 1
                }
            },
            initialName = current.title,
            initialDescription = current.description,
            title = "Edit playlist",
        )
    }

    if (showDelete && current != null) {
        SivConfirmDialog(
            title = "Delete playlist",
            message = "Delete \"${current.title}\"? This cannot be undone.",
            confirmLabel = "Delete",
            onConfirm = {
                showDelete = false
                scope.launch {
                    repository.deletePlaylist(current.id)
                    snackbar.showSnackbar("Playlist deleted")
                    nav.back()
                }
            },
            onDismiss = { showDelete = false },
            destructive = true,
        )
    }
}
