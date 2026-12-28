package com.sivmusic.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sivmusic.android.ui.components.CreatePlaylistDialog
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.MetaPill
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivConfirmDialog
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import kotlinx.coroutines.launch

@Composable
fun QueueScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val repository = container.repository
    val controller = container.controller
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()

    var sheetIndex by remember { mutableStateOf<Int?>(null) }
    var showClear by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Queue",
            onBack = { nav.back() },
            actions = {
                if (state.queue.isNotEmpty()) {
                    IconAction(
                        icon = SivIcons.Delete,
                        contentDescription = "Clear queue",
                        onClick = { showClear = true },
                    )
                }
            },
        )

        if (state.queue.isEmpty()) {
            EmptyState(
                icon = SivIcons.Queue,
                title = "Queue is empty",
                message = "Songs you play or add will line up here.",
                modifier = Modifier.padding(top = 64.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MetaPill("${state.queue.size} songs")
                        MetaPill(formatDurationMs(state.queue.sumOf { it.durationMs }))
                        if (state.shuffle) MetaPill("Shuffle")
                    }
                }
                item {
                    SivButton(
                        text = "Save as playlist",
                        icon = SivIcons.PlaylistAdd,
                        style = SivButtonStyle.SECONDARY,
                        onClick = { showSave = true },
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
                item {
                    SectionHeader(
                        title = if (state.shuffle) "Shuffled queue" else "Up next",
                        subtitle = state.current?.let { "Playing ${it.title}" },
                    )
                }
                itemsIndexed(
                    items = state.queue,
                    key = { index, song -> "q-${song.videoId}:$index" },
                ) { index, song ->
                    SongRow(
                        song = song,
                        onClick = { controller.jumpTo(index) },
                        isCurrent = index == state.index,
                        isPlaying = state.isPlaying && index == state.index,
                        onMore = { sheetIndex = index },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }

    val activeIndex = sheetIndex
    val activeSong = activeIndex?.let { state.queue.getOrNull(it) }
    LaunchedEffect(sheetIndex, state.queue.size) {
        val index = sheetIndex
        if (index != null && state.queue.getOrNull(index) == null) {
            sheetIndex = null
        }
    }
    if (activeIndex != null && activeSong != null) {
        SongActionsSheet(
            song = activeSong,
            onDismiss = { sheetIndex = null },
            onPlayNext = { controller.playNext(activeSong) },
            onAddToQueue = { controller.addToQueue(activeSong) },
            removeLabel = "Remove from queue",
            onRemove = { controller.removeQueueItem(activeIndex) },
            onMoveUp = { if (activeIndex > 0) controller.moveQueueItem(activeIndex, activeIndex - 1) },
            onMoveDown = {
                if (activeIndex < state.queue.lastIndex) {
                    controller.moveQueueItem(activeIndex, activeIndex + 1)
                }
            },
            canMoveUp = activeIndex > 0,
            canMoveDown = activeIndex < state.queue.lastIndex,
        )
    }

    if (showClear) {
        SivConfirmDialog(
            title = "Clear queue",
            message = "Remove all ${state.queue.size} songs from the queue? Playback will stop.",
            confirmLabel = "Clear",
            onConfirm = {
                showClear = false
                controller.clearQueue()
            },
            onDismiss = { showClear = false },
            destructive = true,
        )
    }

    if (showSave) {
        val queueSnapshot = state.queue
        CreatePlaylistDialog(
            onDismiss = { showSave = false },
            onCreate = { name, description ->
                showSave = false
                scope.launch {
                    val created = repository.createPlaylist(name, description, queueSnapshot)
                    snackbar.showSnackbar("Saved as \"${created.title}\"")
                }
            },
            title = "Save queue as playlist",
        )
    }
}
