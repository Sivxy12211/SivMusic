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
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.BrowseKind
import com.sivmusic.android.data.model.HistoryEntry
import com.sivmusic.android.data.model.HistoryGroup
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.HorizontalSection
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivConfirmDialog
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatDurationMs
import com.sivmusic.android.ui.icons.SivIcons
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val repository = container.repository
    val libraryVersion by repository.libraryVersion.collectAsStateWithLifecycle()

    var entries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var localLoaded by remember { mutableStateOf(false) }
    var localTick by remember { mutableIntStateOf(0) }
    var remote by remember { mutableStateOf<Load<List<HistoryGroup>>?>(null) }
    var remoteLoading by remember { mutableStateOf(true) }
    var remoteTick by remember { mutableIntStateOf(0) }
    var showClear by remember { mutableStateOf(false) }

    LaunchedEffect(libraryVersion, localTick) {
        entries = repository.history(300)
        localLoaded = true
    }

    LaunchedEffect(remoteTick) {
        remoteLoading = true
        remote = repository.historyGroups()
        remoteLoading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "History",
            onBack = { nav.back() },
            actions = {
                if (entries.isNotEmpty()) {
                    IconAction(
                        icon = SivIcons.Delete,
                        contentDescription = "Clear listening history",
                        onClick = { showClear = true },
                    )
                }
            },
        )

        if (!localLoaded) {
            LoadingState(
                message = "Loading history.",
                modifier = Modifier.padding(top = 64.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                item(key = "local-header") {
                    SectionHeader(
                        title = "On this device",
                        subtitle = if (entries.isEmpty()) "No recent plays" else "${entries.size} recent play${if (entries.size == 1) "" else "s"}",
                    )
                }

                if (entries.isEmpty()) {
                    item(key = "local-empty") {
                        EmptyState(
                            icon = SivIcons.Clock,
                            title = "No listening history",
                            message = "Songs you play on this device show up here.",
                        )
                    }
                } else {
                    itemsIndexed(
                        items = entries,
                        key = { index, entry -> "history-${entry.id}:$index" },
                    ) { index, entry ->
                        val song = entry.toSong()
                        val source = entry.source?.trim().orEmpty()
                        val subtitle = buildString {
                            append(formatRelativeTime(entry.playedAt))
                            append(" · ")
                            append(formatDurationMs(entry.msPlayed))
                            append(" played")
                            if (source.isNotEmpty()) {
                                append(" · ")
                                append(source.replaceFirstChar { it.uppercase() })
                            }
                        }
                        SongRow(
                            song = song,
                            onClick = {
                                playAndOpen(
                                    container = container,
                                    nav = nav,
                                    songs = entries.map { it.toSong() },
                                    startIndex = index,
                                    sourceName = "History",
                                )
                            },
                            modifier = Modifier.padding(horizontal = 8.dp),
                            subtitleOverride = subtitle,
                            trailing = {
                                IconAction(
                                    icon = SivIcons.Close,
                                    contentDescription = "Remove ${entry.title} from history",
                                    onClick = {
                                        scope.launch { repository.removeHistoryEntry(entry.id) }
                                    },
                                )
                            },
                        )
                    }
                }

                item(key = "local-divider") {
                    SivCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Text(
                            text = "Only plays stored on this device appear above. Clearing history never changes your YouTube Music account.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item(key = "remote-header") {
                    SectionHeader(
                        title = "YouTube Music",
                        subtitle = "Your account history",
                    )
                }

                when {
                    remoteLoading && remote == null -> item(key = "remote-loading") {
                        LoadingState(message = "Loading YouTube Music history.")
                    }

                    remote is Load.Err -> item(key = "remote-error") {
                        val err = remote as Load.Err
                        SivCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "Could not load YouTube Music history.",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = err.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SivButton(
                                    text = if (remoteLoading) "Retrying…" else "Try again",
                                    icon = SivIcons.Replay,
                                    style = SivButtonStyle.SECONDARY,
                                    enabled = !remoteLoading,
                                    onClick = { remoteTick += 1 },
                                )
                            }
                        }
                    }

                    remote == null -> item(key = "remote-waiting") {
                        LoadingState(message = "Loading YouTube Music history.")
                    }

                    else -> {
                        val groups = (remote as Load.Ok).value.filter { it.items.isNotEmpty() }
                        if (groups.isEmpty()) {
                            item(key = "remote-empty") {
                                Text(
                                    text = "No YouTube Music history found for this account.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = groups,
                                key = { index, group -> "group-$index-${group.title}" },
                            ) { _, group ->
                                val browse = group.items.map { it.toBrowseItem() }
                                HorizontalSection(
                                    title = group.title,
                                    items = browse,
                                    onItemClick = { item ->
                                        handleBrowseClick(
                                            container = container,
                                            nav = nav,
                                            item = item,
                                            siblings = browse,
                                            sourceName = "YouTube Music",
                                        )
                                    },
                                    onMore = { nav.openSearch(group.title) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClear) {
        SivConfirmDialog(
            title = "Clear history",
            message = "This removes ${entries.size} entr${if (entries.size == 1) "y" else "ies"} from this device. Your YouTube Music history is not changed.",
            confirmLabel = "Clear",
            destructive = true,
            onConfirm = {
                showClear = false
                scope.launch { repository.clearHistory() }
            },
            onDismiss = { showClear = false },
        )
    }
}

private fun Song.toBrowseItem(): BrowseItem = BrowseItem(
    kind = BrowseKind.SONG,
    id = videoId,
    title = title,
    subtitle = artists.takeIf { it.isNotBlank() },
    thumbnail = thumbnail,
    duration = duration,
    isVideo = isVideo,
    explicit = explicit,
)
