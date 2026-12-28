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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.AlbumPage
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.HorizontalSection
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import kotlinx.coroutines.launch

@Composable
fun AlbumScreen(browseId: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val repository = container.repository
    val playerState by container.controller.state.collectAsStateWithLifecycle()

    var album by remember { mutableStateOf<AlbumPage?>(null) }
    var saved by remember { mutableStateOf(false) }
    var downloadedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var sheetSong by remember { mutableStateOf<Song?>(null) }
    var descExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(browseId, reloadTick) {
        loading = true
        error = null
        when (val result = repository.album(browseId)) {
            is Load.Ok -> {
                album = result.value
                saved = result.value.inLibrary || repository.isAlbumSaved(browseId)
            }
            is Load.Err -> error = result.message
        }
        downloadedIds = repository.downloadedIds()
        loading = false
    }

    val page = album

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Album",
            onBack = { nav.back() },
            actions = {
                IconAction(
                    icon = if (saved) SivIcons.HeartFilled else SivIcons.Heart,
                    contentDescription = if (saved) "Remove album from library" else "Save album to library",
                    selected = saved,
                    onClick = {
                        val current = page ?: return@IconAction
                        scope.launch {
                            saved = repository.toggleAlbumSaved(current, browseId)
                            snackbar.showSnackbar(if (saved) "Added to your library" else "Removed from your library")
                        }
                    },
                )
            },
        )

        when {
            loading && page == null -> LoadingState(message = "Loading album.", modifier = Modifier.padding(top = 64.dp))
            error != null && page == null -> ErrorState(
                message = error ?: "Could not load this album.",
                onRetry = { reloadTick += 1 },
                modifier = Modifier.padding(top = 64.dp),
            )
            page == null -> ErrorState(
                message = "This album is unavailable.",
                onRetry = { nav.back() },
                modifier = Modifier.padding(top = 64.dp),
            )
            else -> {
                LazyColumn(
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
                            SivCover(
                                model = page.thumbnail,
                                contentDescription = "Cover art for ${page.title}",
                                modifier = Modifier
                                    .width(184.dp)
                                    .height(184.dp),
                                shape = RoundedCornerShape(SivRadius.card),
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = page.title,
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            val artist = page.artist
                            if (!artist.isNullOrBlank()) {
                                val artistId = page.artistId
                                TextButton(
                                    onClick = { if (!artistId.isNullOrBlank()) nav.openArtist(artistId) },
                                    enabled = !artistId.isNullOrBlank(),
                                ) {
                                    Text(artist, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                            val meta = listOfNotNull(
                                page.year?.takeIf { it.isNotBlank() },
                                if (page.songs.isNotEmpty()) "${page.songs.size} songs" else null,
                                formatDurationMs(page.songs.sumOf { it.durationMs }),
                                if (page.explicit) "Explicit" else null,
                            ).joinToString(" · ")
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            val description = page.description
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
                                if (page.songs.isNotEmpty()) {
                                    playAndOpen(container, nav, page.songs, 0, page.title, browseId)
                                }
                            },
                            onShuffle = {
                                if (page.songs.isNotEmpty()) {
                                    shuffleAndOpen(container, nav, page.songs, page.title, browseId)
                                }
                            },
                            onDownload = {
                                val pending = page.songs.filter { it.videoId !in downloadedIds }
                                if (pending.isEmpty()) {
                                    scope.launch { snackbar.showSnackbar("Every track is already downloaded.") }
                                } else {
                                    repository.enqueueDownloads(pending)
                                    scope.launch {
                                        snackbar.showSnackbar("Queued ${pending.size} downloads")
                                        downloadedIds = repository.downloadedIds()
                                    }
                                }
                            },
                            downloading = false,
                            enabled = page.songs.isNotEmpty(),
                        )
                    }
                    if (page.songs.isEmpty()) {
                        item {
                            SectionHeader(title = "Tracks")
                            Text(
                                text = "No playable tracks were returned for this album.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            )
                        }
                    } else {
                        item {
                            SectionHeader(
                                title = "Tracks",
                                subtitle = "${page.songs.size} songs · ${formatDurationMs(page.songs.sumOf { it.durationMs })}",
                            )
                        }
                        itemsIndexed(page.songs, key = { index, song -> "alb-${song.videoId}:$index" }) { index, song ->
                            SongRow(
                                song = song,
                                onClick = {
                                    playAndOpen(container, nav, page.songs, index, page.title, browseId)
                                },
                                isCurrent = playerState.current?.videoId == song.videoId,
                                isPlaying = playerState.isPlaying,
                                onMore = { sheetSong = song },
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        }
                    }
                    page.sections.forEach { section ->
                        if (section.items.isNotEmpty()) {
                            item {
                                HorizontalSection(
                                    title = section.title,
                                    items = section.items,
                                    onItemClick = { item ->
                                        handleBrowseClick(container, nav, item, section.items, section.title)
                                    },
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val active = sheetSong
    if (active != null) {
        SongActionsSheet(
            song = active,
            onDismiss = { sheetSong = null },
            onPlayNext = { container.controller.playNext(active) },
            onAddToQueue = { container.controller.addToQueue(active) },
        )
    }
}
