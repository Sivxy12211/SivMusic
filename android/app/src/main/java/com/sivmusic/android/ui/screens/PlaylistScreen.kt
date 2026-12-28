package com.sivmusic.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import com.sivmusic.android.data.model.PlaylistPage
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.ProgressLine
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import kotlinx.coroutines.launch

@Composable
fun PlaylistScreen(browseId: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val repository = container.repository
    val playerState by container.controller.state.collectAsStateWithLifecycle()

    var page by remember { mutableStateOf<PlaylistPage?>(null) }
    var extraSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var continuation by remember { mutableStateOf<String?>(null) }
    var downloadedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var sheetSong by remember { mutableStateOf<Song?>(null) }
    var descExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(browseId, reloadTick) {
        loading = true
        error = null
        when (val result = repository.playlist(browseId)) {
            is Load.Ok -> {
                page = result.value
                extraSongs = emptyList()
                continuation = result.value.continuation
            }
            is Load.Err -> error = result.message
        }
        downloadedIds = repository.downloadedIds()
        loading = false
    }

    val loaded = page
    val songs = remember(loaded, extraSongs) { (loaded?.songs ?: emptyList()) + extraSongs }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(title = "Playlist", onBack = { nav.back() })

        when {
            loading && loaded == null -> LoadingState(
                message = "Loading playlist.",
                modifier = Modifier.padding(top = 64.dp),
            )
            error != null && loaded == null -> ErrorState(
                message = error ?: "Could not load this playlist.",
                onRetry = { reloadTick += 1 },
                modifier = Modifier.padding(top = 64.dp),
            )
            loaded == null -> ErrorState(
                message = "This playlist is unavailable.",
                onRetry = { nav.back() },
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
                        SivCover(
                            model = loaded.thumbnail ?: songs.firstOrNull()?.thumbnail,
                            contentDescription = "Cover art for ${loaded.title}",
                            modifier = Modifier
                                .width(184.dp)
                                .height(184.dp),
                            shape = RoundedCornerShape(SivRadius.card),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = loaded.title,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        val subtitle = loaded.subtitle
                        if (!subtitle.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        val meta = listOfNotNull(
                            if (songs.isNotEmpty()) "${songs.size} songs" else null,
                            if (songs.isNotEmpty()) formatDurationMs(songs.sumOf { it.durationMs }) else null,
                            if (loaded.explicit) "Explicit" else null,
                            if (loaded.owned) "In library" else null,
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        val description = loaded.description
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
                            if (songs.isNotEmpty()) {
                                playAndOpen(container, nav, songs, 0, loaded.title, browseId)
                            }
                        },
                        onShuffle = {
                            if (songs.isNotEmpty()) {
                                shuffleAndOpen(container, nav, songs, loaded.title, browseId)
                            }
                        },
                        onDownload = {
                            val pending = songs.filter { it.videoId !in downloadedIds }
                            if (pending.isEmpty()) {
                                scope.launch { snackbar.showSnackbar("Every track is already downloaded.") }
                            } else {
                                repository.enqueueDownloads(pending)
                                scope.launch { snackbar.showSnackbar("Queued ${pending.size} downloads") }
                            }
                        },
                        enabled = songs.isNotEmpty(),
                    )
                }
                if (songs.isEmpty()) {
                    item {
                        SectionHeader(title = "Tracks")
                        Text(
                            text = "No playable tracks were returned for this playlist.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                    }
                } else {
                    item {
                        SectionHeader(
                            title = "Tracks",
                            subtitle = "${songs.size} songs · ${formatDurationMs(songs.sumOf { it.durationMs })}",
                        )
                    }
                    itemsIndexed(
                        items = songs,
                        key = { index, song -> "pl-${song.videoId}:$index" },
                    ) { index, song ->
                        SongRow(
                            song = song,
                            onClick = {
                                playAndOpen(container, nav, songs, index, loaded.title, browseId)
                            },
                            isCurrent = playerState.current?.videoId == song.videoId,
                            isPlaying = playerState.isPlaying,
                            onMore = { sheetSong = song },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                    val token = continuation
                    if (token != null) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (loadingMore) {
                                    ProgressLine(
                                        progress = null,
                                        modifier = Modifier
                                            .fillMaxWidth(0.4f)
                                            .padding(horizontal = 20.dp),
                                    )
                                } else {
                                    SivButton(
                                        text = "Load more",
                                        icon = SivIcons.ChevronDown,
                                        style = SivButtonStyle.SECONDARY,
                                        onClick = {
                                            if (!loadingMore) {
                                                loadingMore = true
                                                scope.launch {
                                                    when (val more = repository.playlistContinuation(token)) {
                                                        is Load.Ok -> {
                                                            val known = songs.map { it.videoId }.toSet()
                                                            extraSongs = extraSongs + more.value.songs.filter { it.videoId !in known }
                                                            continuation = more.value.continuation
                                                        }
                                                        is Load.Err -> snackbar.showSnackbar(more.message)
                                                    }
                                                    loadingMore = false
                                                }
                                            }
                                        },
                                    )
                                }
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
