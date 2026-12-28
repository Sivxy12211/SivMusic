package com.sivmusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sivmusic.android.data.model.LocalTrack
import com.sivmusic.android.data.model.LyricsResult
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.LocalReducedMotion
import com.sivmusic.android.ui.theme.SivRadius
import kotlinx.coroutines.flow.StateFlow

@Composable
fun LyricsScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val controller = container.controller
    val state by controller.state.collectAsStateWithLifecycle()
    val song = state.current
    val lyricsLoad = state.lyrics

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Lyrics",
            onBack = { nav.back() },
            actions = {
                IconAction(
                    icon = SivIcons.Replay,
                    contentDescription = "Refresh lyrics",
                    enabled = song != null && !state.lyricsLoading,
                    onClick = { controller.refreshLyrics() },
                )
            },
        )

        when {
            song == null -> EmptyState(
                icon = SivIcons.Lyrics,
                title = "Nothing playing",
                message = "Start a song to see its lyrics here.",
                modifier = Modifier.padding(top = 64.dp),
            )
            LocalTrack.isLocalId(song.videoId) -> EmptyState(
                icon = SivIcons.Lyrics,
                title = "Lyrics unavailable",
                message = "Synced lyrics aren't available for local files.",
                modifier = Modifier.padding(top = 64.dp),
            )
            state.lyricsLoading -> LoadingState(
                message = "Fetching lyrics.",
                modifier = Modifier.padding(top = 64.dp),
            )
            lyricsLoad is Load.Err -> ErrorState(
                message = lyricsLoad.message,
                onRetry = { controller.refreshLyrics() },
                modifier = Modifier.padding(top = 64.dp),
            )
            lyricsLoad is Load.Ok -> {
                val lyrics = lyricsLoad.value
                when {
                    lyrics.isSynced -> SyncedLyrics(
                        song = song,
                        lyrics = lyrics,
                        positionMsFlow = controller.positionMs,
                        onSeek = { controller.seekTo(it) },
                    )
                    !lyrics.plain.isNullOrBlank() -> PlainLyrics(song = song, lyrics = lyrics)
                    else -> EmptyState(
                        icon = SivIcons.Lyrics,
                        title = "No lyrics found",
                        message = "There are no lyrics for this track.",
                        modifier = Modifier.padding(top = 64.dp),
                    )
                }
            }
            else -> EmptyState(
                icon = SivIcons.Lyrics,
                title = "Lyrics not loaded",
                message = "Look up the lyrics for this track.",
                actionLabel = "Refresh",
                onAction = { controller.refreshLyrics() },
                modifier = Modifier.padding(top = 64.dp),
            )
        }
    }
}

@Composable
private fun SyncedLyrics(
    song: Song,
    lyrics: LyricsResult,
    positionMsFlow: StateFlow<Long>,
    onSeek: (Long) -> Unit,
) {
    val listState = rememberLazyListState()
    val reducedMotion = LocalReducedMotion.current
    val positionState = positionMsFlow.collectAsStateWithLifecycle()
    val currentIndex by remember(lyrics) {
        derivedStateOf {
            val positionMs = positionState.value
            lyrics.lines.indexOfLast { it.timeMs <= positionMs + 150L }
        }
    }
    var lastAutoScrolled by remember(song.videoId, lyrics) { mutableIntStateOf(-1) }
    var userScrolledAway by remember(song.videoId, lyrics) { mutableStateOf(false) }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                userScrolledAway = true
            }
        }
    }

    LaunchedEffect(currentIndex, reducedMotion, userScrolledAway) {
        if (currentIndex >= 0 && currentIndex != lastAutoScrolled && !userScrolledAway) {
            lastAutoScrolled = currentIndex
            val target = currentIndex + 1
            if (reducedMotion) {
                listState.scrollToItem(target)
            } else {
                listState.animateScrollToItem(target)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 96.dp),
    ) {
        item(key = "lyrics-header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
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
        itemsIndexed(
            items = lyrics.lines,
            key = { index, line -> "line-$index-${line.timeMs}" },
        ) { index, line ->
            val active = index == currentIndex
            val past = index < currentIndex
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(SivRadius.artwork))
                    .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable(role = Role.Button) {
                        userScrolledAway = false
                        onSeek(line.timeMs)
                    }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = line.text.ifBlank { "♪" },
                    style = if (active) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                    color = when {
                        active -> MaterialTheme.colorScheme.primary
                        past -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                    },
                )
            }
        }
        item(key = "lyrics-footer") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            ) {
                val footer = lyrics.footer
                if (!footer.isNullOrBlank()) {
                    Text(
                        text = footer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                val source = if (lyrics.source.isNotBlank()) " · ${lyrics.source}" else ""
                Text(
                    text = "${lyrics.lines.size} timed lines · tap a line to seek$source",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlainLyrics(song: Song, lyrics: LyricsResult) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Text(
            text = song.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = song.artists.ifBlank { "Unknown artist" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = lyrics.plain.orEmpty(),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        val footer = lyrics.footer
        if (!footer.isNullOrBlank()) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(32.dp))
    }
}
