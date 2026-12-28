package com.sivmusic.android.ui.screens

import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.MetaPill
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import kotlinx.coroutines.CancellationException

@Composable
fun SmartMixScreen(key: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val repository = container.repository
    val libraryVersion by repository.libraryVersion.collectAsStateWithLifecycle()
    val playerState by container.controller.state.collectAsStateWithLifecycle()

    val preset = remember(key) { repository.presets().firstOrNull { it.key == key } }
    if (preset == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            SivTopBar(title = "Smart mix", onBack = { nav.back() })
            EmptyState(
                icon = SivIcons.Sparkles,
                title = "Mix not found",
                message = "This smart mix is not available.",
                actionLabel = "Go back",
                onAction = { nav.back() },
            )
        }
        return
    }

    var seed by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var generation by remember { mutableIntStateOf(0) }
    var songs by remember { mutableStateOf<List<Song>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sheetSong by remember { mutableStateOf<Song?>(null) }

    LaunchedEffect(key, seed, generation, libraryVersion) {
        error = null
        songs = null
        try {
            songs = repository.presetMix(key, seed)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            error = t.message ?: "Could not build this mix."
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(title = preset.name, onBack = { nav.back() })

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            item(key = "header") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            modifier = Modifier.size(56.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = smartMixIcon(preset.icon),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (preset.description.isNotBlank()) {
                                Text(
                                    text = preset.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val loaded = songs
                            if (loaded != null) {
                                Spacer(Modifier.height(8.dp))
                                MetaPill("${loaded.size} songs · ${formatDurationMs(loaded.sumOf { it.durationMs })}")
                            }
                        }
                    }
                }
            }

            item(key = "actions") {
                ActionButtonsRow(
                    onPlay = {
                        val list = songs.orEmpty()
                        if (list.isNotEmpty()) {
                            playAndOpen(
                                container = container,
                                nav = nav,
                                songs = list,
                                startIndex = 0,
                                sourceName = "Smart mix",
                                sourceId = key,
                            )
                        }
                    },
                    onShuffle = {
                        val list = songs.orEmpty()
                        if (list.isNotEmpty()) {
                            shuffleAndOpen(container, nav, list, "Smart mix", key)
                        }
                    },
                    enabled = !songs.isNullOrEmpty(),
                    extra = {
                        SivButton(
                            text = "Remix",
                            onClick = {
                                seed = System.currentTimeMillis()
                                generation += 1
                            },
                            icon = SivIcons.Replay,
                            style = SivButtonStyle.SECONDARY,
                        )
                        SivButton(
                            text = "Customize",
                            onClick = { nav.openSmartEditor(-1L) },
                            icon = SivIcons.Edit,
                            style = SivButtonStyle.SECONDARY,
                        )
                    },
                )
            }

            val currentError = error
            val currentSongs = songs
            when {
                currentError != null -> item(key = "error") {
                    ErrorState(
                        message = currentError,
                        onRetry = { generation += 1 },
                    )
                }

                currentSongs == null -> item(key = "loading") {
                    LoadingState(message = "Building your mix…")
                }

                currentSongs.isEmpty() -> item(key = "empty") {
                    EmptyState(
                        icon = SivIcons.Sparkles,
                        title = "No songs match yet",
                        message = "Save more songs to your library or relax the rules in the smart mix editor.",
                        actionLabel = "Find music",
                        onAction = { nav.openTopLevel("search") },
                    )
                }

                else -> itemsIndexed(
                    items = currentSongs,
                    key = { _, s -> "mix-${s.videoId}" },
                ) { index, song ->
                    SongRow(
                        song = song,
                        onClick = {
                            playAndOpen(
                                container = container,
                                nav = nav,
                                songs = currentSongs,
                                startIndex = index,
                                sourceName = "Smart mix",
                                sourceId = key,
                            )
                        },
                        isCurrent = playerState.current?.videoId == song.videoId,
                        isPlaying = playerState.isPlaying,
                        onMore = { sheetSong = song },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }

    sheetSong?.let { song ->
        SongActionsSheet(
            song = song,
            onDismiss = { sheetSong = null },
            onPlayNext = {
                container.controller.playNext(song)
                sheetSong = null
            },
            onAddToQueue = {
                container.controller.addToQueue(song)
                sheetSong = null
            },
        )
    }
}
