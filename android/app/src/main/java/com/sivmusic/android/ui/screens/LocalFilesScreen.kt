package com.sivmusic.android.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.LocalTrack
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.LocalSnackbarScope
import com.sivmusic.android.ui.components.MetaPill
import com.sivmusic.android.ui.components.ProgressLine
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun LocalFilesScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val repository = container.repository
    val snackbarScope = LocalSnackbarScope.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val libraryVersion by repository.libraryVersion.collectAsStateWithLifecycle()

    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var permitted by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf<List<LocalTrack>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var autoScanned by remember { mutableStateOf(false) }
    var sheetTrack by remember { mutableStateOf<LocalTrack?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        refreshTick++
    }

    val scan: () -> Unit = {
        if (!scanning) {
            scanning = true
            scope.launch {
                try {
                    val n = repository.scanLocalFiles()
                    refreshTick++
                    val message = when {
                        n < 0 -> "Allow music access to scan local files"
                        n == 0 -> "No audio files found on this device"
                        n == 1 -> "Found 1 audio file"
                        else -> "Found $n audio files"
                    }
                    scanning = false
                    snackbar.showSnackbar(message)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    scanning = false
                    snackbar.showSnackbar("Scan failed: ${t.message ?: "unknown error"}")
                } finally {
                    scanning = false
                }
            }
        }
    }

    LaunchedEffect(libraryVersion, refreshTick) {
        permitted = repository.hasLocalAudioPermission()
        tracks = repository.localTracks()
        loaded = true
    }

    LaunchedEffect(permitted, loaded, tracks.isEmpty(), scanning) {
        if (permitted && loaded && !autoScanned && tracks.isEmpty() && !scanning) {
            autoScanned = true
            scan()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Local files",
            onBack = { nav.back() },
            actions = {
                IconAction(
                    icon = SivIcons.Replay,
                    contentDescription = "Rescan local files",
                    onClick = scan,
                    enabled = permitted && !scanning,
                )
            },
        )

        when {
            !permitted -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    EmptyState(
                        icon = SivIcons.Folder,
                        title = "Allow music access",
                        message = "SivMusic reads audio files stored on this device. Nothing is uploaded.",
                        actionLabel = "Allow access",
                        onAction = { launcher.launch(permission) },
                        modifier = Modifier.padding(top = 24.dp),
                    )
                    if (denied) {
                        Text(
                            text = "Access was denied. Enable it in system settings to scan.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 32.dp),
                        )
                    }
                }
            }

            scanning -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ProgressLine(null, modifier = Modifier.padding(horizontal = 20.dp))
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Scanning audio files…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            !loaded -> LoadingState(
                message = "Loading local files.",
                modifier = Modifier.padding(top = 48.dp),
            )

            tracks.isEmpty() -> EmptyState(
                icon = SivIcons.Folder,
                title = "No audio files found",
                message = "Audio files stored on this device will appear here.",
                actionLabel = "Scan again",
                onAction = scan,
                modifier = Modifier.padding(top = 24.dp),
            )

            else -> {
                val songs = tracks.map { track ->
                    track.toSong().copy(thumbnail = repository.localCoverUri(track)?.toString())
                }
                val totalMs = songs.sumOf { it.durationMs }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MetaPill("${songs.size} songs")
                    MetaPill(formatDurationMs(totalMs))
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 40.dp),
                ) {
                    itemsIndexed(tracks, key = { _, t -> "local-${t.id}" }) { index, track ->
                        val folderLeaf = track.folder.orEmpty()
                            .substringAfterLast('/')
                            .substringAfterLast('\\')
                        val subtitle = listOf(track.artists, track.album.orEmpty(), folderLeaf)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        SongRow(
                            song = songs[index],
                            onClick = {
                                playAndOpen(
                                    container = container,
                                    nav = nav,
                                    songs = songs,
                                    startIndex = index,
                                    sourceName = "Local files",
                                )
                            },
                            modifier = Modifier.padding(horizontal = 8.dp),
                            subtitleOverride = subtitle,
                            onMore = { sheetTrack = track },
                        )
                    }
                }
            }
        }
    }

    sheetTrack?.let { track ->
        val song = track.toSong().copy(thumbnail = repository.localCoverUri(track)?.toString())
        SongActionsSheet(
            song = song,
            onDismiss = { sheetTrack = null },
            onPlayNext = {
                container.controller.playNext(song)
                sheetTrack = null
            },
            onAddToQueue = {
                container.controller.addToQueue(song)
                sheetTrack = null
            },
            onRemove = {
                sheetTrack = null
                scope.launch {
                    try {
                        val removed = repository.removeLocalTrack(track.id)
                        snackbarScope.launch {
                            snackbar.showSnackbar(
                                if (removed) "Removed from local files" else "Could not remove local file",
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        snackbarScope.launch {
                            snackbar.showSnackbar("Could not remove: ${t.message ?: "unknown error"}")
                        }
                    }
                }
            },
            removeLabel = "Remove from local files",
        )
    }
}
