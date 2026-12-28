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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.download.DownloadProgress
import com.sivmusic.android.data.download.DownloadState
import com.sivmusic.android.data.model.DownloadEntry
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.MetaPill
import com.sivmusic.android.ui.components.ProgressLine
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatBytes
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivThemeTokens
import kotlinx.coroutines.launch

@Composable
fun DownloadsScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val repository = container.repository
    val controller = container.controller

    val progressMap by repository.downloadProgress.collectAsStateWithLifecycle()
    val libraryVersion by repository.libraryVersion.collectAsStateWithLifecycle()

    var completed by remember { mutableStateOf<List<DownloadEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var sheetSong by remember { mutableStateOf<Song?>(null) }

    val progressKey = progressMap.values.joinToString(",") { "${it.videoId}:${it.state}" }
    val active = progressMap.values
        .filter { it.state != DownloadState.DONE }
        .sortedWith(compareBy<DownloadProgress> { it.state.ordinal }.thenBy { it.videoId })

    LaunchedEffect(libraryVersion, progressKey) {
        completed = repository.downloads()
        loaded = true
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(title = "Downloads", onBack = { nav.back() })

        when {
            !loaded -> LoadingState(
                message = "Loading downloads.",
                modifier = Modifier.padding(top = 64.dp),
            )

            active.isEmpty() && completed.isEmpty() -> EmptyState(
                icon = SivIcons.Download,
                title = "No downloads yet",
                message = "Tap Download on any song to keep it available offline.",
                actionLabel = "Find music",
                onAction = { nav.openTopLevel("search") },
                modifier = Modifier.padding(top = 64.dp),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                if (active.isNotEmpty()) {
                    item(key = "active-header") {
                        SectionHeader(
                            title = "In progress",
                            subtitle = "${active.size} active",
                        )
                    }
                    items(active, key = { "active-${it.videoId}" }) { item ->
                        ActiveDownloadRow(
                            item = item,
                            onCancel = { repository.cancelDownload(item.videoId) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
                if (completed.isNotEmpty()) {
                    item(key = "completed-header") {
                        SectionHeader(
                            title = "On this device",
                            subtitle = "${completed.size} song${if (completed.size == 1) "" else "s"} · ${formatBytes(completed.sumOf { it.fileSize })}",
                        )
                    }
                    itemsIndexed(
                        items = completed,
                        key = { _, entry -> "done-${entry.videoId}" },
                    ) { index, entry ->
                        SongRow(
                            song = entry.toSong(),
                            onClick = {
                                playAndOpen(
                                    container = container,
                                    nav = nav,
                                    songs = completed.map { it.toSong() },
                                    startIndex = index.coerceAtLeast(0),
                                    sourceName = "Downloads",
                                )
                            },
                            modifier = Modifier.padding(horizontal = 8.dp),
                            subtitleOverride = listOf(entry.artists, formatBytes(entry.fileSize), entry.mime)
                                .filter { it.isNotBlank() }
                                .joinToString(" · "),
                            onMore = { sheetSong = entry.toSong() },
                        )
                    }
                }
            }
        }
    }

    val sheet = sheetSong
    if (sheet != null) {
        SongActionsSheet(
            song = sheet,
            onDismiss = { sheetSong = null },
            onPlayNext = {
                controller.playNext(sheet)
                sheetSong = null
                scope.launch { snackbar.showSnackbar("Playing next") }
            },
            onAddToQueue = {
                controller.addToQueue(sheet)
                sheetSong = null
                scope.launch { snackbar.showSnackbar("Added to queue") }
            },
            onRemove = {
                sheetSong = null
                completed = completed.filterNot { it.videoId == sheet.videoId }
                scope.launch {
                    repository.deleteDownload(sheet.videoId)
                    completed = repository.downloads()
                    snackbar.showSnackbar("Download deleted")
                }
            },
            removeLabel = "Delete download",
        )
    }
}

@Composable
private fun ActiveDownloadRow(
    item: DownloadProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extras = SivThemeTokens.colors
    val status = when (item.state) {
        DownloadState.QUEUED -> "Queued"
        DownloadState.DOWNLOADING -> "Downloading"
        DownloadState.FAILED -> "Failed"
        DownloadState.DONE -> "Done"
    }
    val statusTint = when (item.state) {
        DownloadState.FAILED -> MaterialTheme.colorScheme.error
        DownloadState.DOWNLOADING -> MaterialTheme.colorScheme.primary
        DownloadState.QUEUED -> extras.warning
        DownloadState.DONE -> extras.success
    }
    SivCard(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.videoId,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                MetaPill(text = status, tint = statusTint)
            }
            IconAction(
                icon = SivIcons.Close,
                contentDescription = "Cancel download ${item.videoId}",
                onClick = onCancel,
            )
        }
        if (item.state == DownloadState.QUEUED || item.state == DownloadState.DOWNLOADING) {
            Spacer(Modifier.height(10.dp))
            val fraction = item.fraction.takeIf { item.totalBytes > 0L && item.state != DownloadState.QUEUED }
            ProgressLine(progress = fraction, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            val sizeText = if (item.totalBytes > 0L) {
                "${formatBytes(item.bytesRead)} of ${formatBytes(item.totalBytes)}"
            } else {
                formatBytes(item.bytesRead)
            }
            Text(
                text = sizeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.totalBytes > 0L && item.state == DownloadState.DOWNLOADING) {
                Text(
                    text = "${(item.fraction * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (!item.error.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
