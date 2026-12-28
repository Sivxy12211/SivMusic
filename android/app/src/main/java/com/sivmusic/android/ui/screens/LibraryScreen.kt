package com.sivmusic.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.BrowseKind
import com.sivmusic.android.data.model.LocalPlaylist
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.ui.components.ActionRow
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbarScope
import com.sivmusic.android.ui.components.MediaCard
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivConfirmDialog
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivSegmented
import com.sivmusic.android.ui.components.ShortcutTile
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.CreatePlaylistDialog
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import kotlinx.coroutines.launch

private val LIBRARY_TABS = listOf("Songs", "Albums", "Artists", "Playlists")

@Composable
fun LibraryScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val scope = LocalSnackbarScope.current
    val repository = container.repository
    val playerState by container.controller.state.collectAsStateWithLifecycle()

    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var albums by remember { mutableStateOf<List<Song>>(emptyList()) }
    var artists by remember { mutableStateOf<List<BrowseItem>>(emptyList()) }
    var playlists by remember { mutableStateOf<List<LocalPlaylist>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var sheetSong by remember { mutableStateOf<Song?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<LocalPlaylist?>(null) }

    LaunchedEffect(reloadTick) {
        loading = true
        error = null
        try {
            songs = repository.savedSongs()
            albums = repository.savedAlbums()
            artists = repository.savedArtists()
            playlists = repository.playlists()
        } catch (t: Throwable) {
            error = t.message ?: "Could not read your library."
        } finally {
            loading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Your Library",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${songs.size} songs · ${albums.size} albums · ${playlists.size} playlists",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconAction(
                icon = SivIcons.Plus,
                contentDescription = "Create playlist",
                onClick = { showCreate = true },
            )
            IconButton(onClick = { nav.openSettings() }) {
                Icon(
                    imageVector = SivIcons.Settings,
                    contentDescription = "Settings",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LibraryShortcut(SivIcons.Download, "Downloads", Modifier.weight(1f)) { nav.openDownloads() }
            LibraryShortcut(SivIcons.Clock, "History", Modifier.weight(1f)) { nav.openHistory() }
            LibraryShortcut(SivIcons.Folder, "Local", Modifier.weight(1f)) { nav.openLocal() }
            LibraryShortcut(SivIcons.Chart, "Stats", Modifier.weight(1f)) { nav.openStats() }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LibraryShortcut(SivIcons.Import, "Import", Modifier.weight(1f)) { nav.openImport() }
            LibraryShortcut(SivIcons.Sparkles, "Smart", Modifier.weight(1f)) { nav.openSmart("recent") }
            LibraryShortcut(SivIcons.Equalizer, "EQ", Modifier.weight(1f)) { nav.openEqualizer() }
            LibraryShortcut(SivIcons.Users, "Together", Modifier.weight(1f)) { nav.openListenTogether() }
        }

        SivSegmented(
            options = LIBRARY_TABS,
            selectedIndex = tab,
            onSelect = { tab = it },
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )

        when {
            loading -> LoadingState(message = "Opening your library.", modifier = Modifier.padding(top = 48.dp))
            error != null -> ErrorState(
                message = error ?: "Could not read your library.",
                onRetry = { reloadTick += 1 },
                modifier = Modifier.padding(top = 48.dp),
            )
            else -> when (tab) {
                0 -> SongsTab(
                    songs = songs,
                    currentId = playerState.current?.videoId,
                    isPlaying = playerState.isPlaying,
                    onPlay = { index ->
                        playAndOpen(container, nav, songs, index, sourceName = "Saved songs", sourceId = "library:songs")
                    },
                    onShuffle = {
                        if (songs.isNotEmpty()) shuffleAndOpen(container, nav, songs, "Saved songs", "library:songs")
                    },
                    onMore = { sheetSong = it },
                    onExplore = { nav.openTopLevel("home") },
                )
                1 -> AlbumsTab(
                    albums = albums,
                    onOpen = { nav.openAlbum(it.videoId) },
                    onExplore = { nav.openSearch() },
                )
                2 -> ArtistsTab(
                    artists = artists,
                    onOpen = { nav.openArtist(it.id) },
                    onExplore = { nav.openSearch() },
                )
                else -> PlaylistsTab(
                    playlists = playlists,
                    onOpen = { nav.openLocalPlaylist(it.id) },
                    onEdit = { nav.openLocalPlaylist(it.id) },
                    onDelete = { pendingDelete = it },
                    onCreate = { showCreate = true },
                )
            }
        }
    }

    val activeSheet = sheetSong
    if (activeSheet != null) {
        SongActionsSheet(
            song = activeSheet,
            onDismiss = {
                sheetSong = null
                reloadTick += 1
            },
            onPlayNext = { container.controller.playNext(activeSheet) },
            onAddToQueue = { container.controller.addToQueue(activeSheet) },
            onRemove = {
                scope.launch {
                    repository.setSongSaved(activeSheet, false)
                    sheetSong = null
                    reloadTick += 1
                }
            },
            removeLabel = "Remove from library",
        )
    }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = { name, description ->
                showCreate = false
                scope.launch {
                    val created = repository.createPlaylist(name, description)
                    reloadTick += 1
                    nav.openLocalPlaylist(created.id)
                }
            },
        )
    }

    val toDelete = pendingDelete
    if (toDelete != null) {
        SivConfirmDialog(
            title = "Delete playlist?",
            message = "\"${toDelete.title}\" and its ${toDelete.songs.size} tracks will be removed from this device. Songs saved to your library are kept.",
            confirmLabel = "Delete",
            onConfirm = {
                pendingDelete = null
                scope.launch {
                    repository.deletePlaylist(toDelete.id)
                    reloadTick += 1
                }
            },
            onDismiss = { pendingDelete = null },
            destructive = true,
        )
    }
}

@Composable
private fun LibraryShortcut(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    ShortcutTile(icon = icon, label = label, onClick = onClick, modifier = modifier)
}

@Composable
private fun SongsTab(
    songs: List<Song>,
    currentId: String?,
    isPlaying: Boolean,
    onPlay: (Int) -> Unit,
    onShuffle: () -> Unit,
    onMore: (Song) -> Unit,
    onExplore: () -> Unit,
) {
    if (songs.isEmpty()) {
        EmptyState(
            icon = SivIcons.Heart,
            title = "No saved songs yet",
            message = "Tap the heart on any song to keep it here for quick listening, even offline.",
            actionLabel = "Explore music",
            onAction = onExplore,
            modifier = Modifier.padding(top = 32.dp),
        )
        return
    }
    val totalMs = songs.sumOf { it.durationMs }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${songs.size} songs · ${formatDurationMs(totalMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                SivButton(
                    text = "Shuffle",
                    onClick = onShuffle,
                    icon = SivIcons.Shuffle,
                    style = SivButtonStyle.SECONDARY,
                )
            }
        }
        itemsIndexed(songs, key = { index, song -> "saved-${song.videoId}:$index" }) { index, song ->
            SongRow(
                song = song,
                onClick = { onPlay(index) },
                isCurrent = currentId == song.videoId,
                isPlaying = isPlaying,
                onMore = { onMore(song) },
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun AlbumsTab(
    albums: List<Song>,
    onOpen: (Song) -> Unit,
    onExplore: () -> Unit,
) {
    if (albums.isEmpty()) {
        EmptyState(
            icon = SivIcons.Library,
            title = "No saved albums",
            message = "Save an album from its page and it will show up here.",
            actionLabel = "Find albums",
            onAction = onExplore,
            modifier = Modifier.padding(top = 32.dp),
        )
        return
    }
    val rows = albums.map { album ->
        BrowseItem(
            kind = BrowseKind.ALBUM,
            id = album.videoId,
            title = album.title,
            subtitle = album.artists,
            thumbnail = album.thumbnail,
        ) to album
    }.chunked(2)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        itemsIndexed(
            items = rows,
            key = { index, pair -> "album-row-$index-${pair.joinToString { it.first.id }}" },
        ) { _, pair ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pair.forEach { (item, album) ->
                    MediaCard(
                        item = item,
                        onClick = { onOpen(album) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ArtistsTab(
    artists: List<BrowseItem>,
    onOpen: (BrowseItem) -> Unit,
    onExplore: () -> Unit,
) {
    if (artists.isEmpty()) {
        EmptyState(
            icon = SivIcons.Users,
            title = "No followed artists",
            message = "Follow an artist from their page to keep them in your library.",
            actionLabel = "Find artists",
            onAction = onExplore,
            modifier = Modifier.padding(top = 32.dp),
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        itemsIndexed(artists, key = { index, item -> "artist-${item.id}:$index" }) { _, artist ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
            ) {
                ActionRow(
                    icon = SivIcons.Users,
                    title = artist.title,
                    subtitle = artist.subtitle ?: "Artist",
                    onClick = { onOpen(artist) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PlaylistsTab(
    playlists: List<LocalPlaylist>,
    onOpen: (LocalPlaylist) -> Unit,
    onEdit: (LocalPlaylist) -> Unit,
    onDelete: (LocalPlaylist) -> Unit,
    onCreate: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item {
            SivButton(
                text = "New playlist",
                onClick = onCreate,
                icon = SivIcons.Plus,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        if (playlists.isEmpty()) {
            item {
                EmptyState(
                    icon = SivIcons.PlaylistAdd,
                    title = "No playlists yet",
                    message = "Create a playlist for road trips, workouts, or quiet evenings.",
                    actionLabel = "Create playlist",
                    onAction = onCreate,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
        }
        items(playlists, key = { it.id }) { playlist ->
            SivCard(
                onClick = { onOpen(playlist) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                contentPadding = PaddingValues(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SivCover(
                        model = playlist.songs.firstOrNull()?.thumbnail,
                        contentDescription = null,
                        modifier = Modifier
                            .width(56.dp)
                            .height(56.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playlist.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${playlist.songs.size} tracks · ${formatDurationMs(playlist.songs.sumOf { it.durationMs })}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconAction(
                        icon = SivIcons.Edit,
                        contentDescription = "Edit ${playlist.title}",
                        onClick = { onEdit(playlist) },
                    )
                    IconAction(
                        icon = SivIcons.Delete,
                        contentDescription = "Delete ${playlist.title}",
                        onClick = { onDelete(playlist) },
                    )
                }
            }
        }
    }
}
