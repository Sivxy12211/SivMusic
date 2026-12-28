package com.sivmusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.playback.PlayerController
import com.sivmusic.android.playback.RepeatMode
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.MetaPill
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivChip
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivSlider
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SleepTimerDialog
import com.sivmusic.android.ui.components.formatTime
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun PlayerScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val repository = container.repository
    val controller = container.controller
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()

    var saved by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    val song = state.current

    LaunchedEffect(song?.videoId) {
        saved = song?.let { repository.isSongSaved(it.videoId) } ?: false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Now Playing",
            onBack = { nav.back() },
            actions = {
                IconAction(
                    icon = SivIcons.Queue,
                    contentDescription = "Open queue",
                    onClick = { nav.openQueue() },
                )
            },
        )

        if (song == null) {
            EmptyState(
                icon = SivIcons.Note,
                title = "Nothing playing",
                message = "Pick a song from Home, Search or your Library to start listening.",
                modifier = Modifier.padding(top = 64.dp),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(4.dp))
                SivCover(
                    model = song.thumbnail,
                    contentDescription = "Cover art for ${song.title}",
                    modifier = Modifier
                        .width(232.dp)
                        .aspectRatio(1f),
                    shape = RoundedCornerShape(SivRadius.card),
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val artistId = song.artistId
                        val artists = song.artists.ifBlank { "Unknown artist" }
                        if (!artistId.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) { nav.openArtist(artistId) },
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = artists,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                text = artists,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val album = song.album
                        if (!album.isNullOrBlank()) {
                            Text(
                                text = album,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconAction(
                        icon = if (saved) SivIcons.HeartFilled else SivIcons.Heart,
                        contentDescription = if (saved) "Remove from library" else "Save to library",
                        selected = saved,
                        onClick = {
                            scope.launch {
                                val nowSaved = repository.toggleSongSaved(song)
                                saved = nowSaved
                                snackbar.showSnackbar(if (nowSaved) "Saved to library" else "Removed from library")
                            }
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))

                val fallbackDurationMs = if (song.durationMs > 0L) {
                    song.durationMs
                } else {
                    song.durationSeconds * 1000L
                }
                PlayerProgress(
                    controller = controller,
                    songKey = song.videoId,
                    fallbackDurationMs = fallbackDurationMs,
                )

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(
                        icon = SivIcons.Shuffle,
                        contentDescription = if (state.shuffle) "Shuffle on" else "Shuffle off",
                        selected = state.shuffle,
                        onClick = { controller.setShuffle(!state.shuffle) },
                    )
                    IconAction(
                        icon = SivIcons.Previous,
                        contentDescription = "Previous track",
                        onClick = { controller.previous() },
                        enabled = state.hasPrevious,
                    )
                    IconButton(
                        onClick = { controller.toggle() },
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) SivIcons.Pause else SivIcons.Play,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    IconAction(
                        icon = SivIcons.Next,
                        contentDescription = "Next track",
                        onClick = { controller.next() },
                        enabled = state.hasNext,
                    )
                    IconAction(
                        icon = if (state.repeat == RepeatMode.ONE) SivIcons.RepeatOne else SivIcons.Repeat,
                        contentDescription = when (state.repeat) {
                            RepeatMode.OFF -> "Repeat off"
                            RepeatMode.ALL -> "Repeat all"
                            RepeatMode.ONE -> "Repeat one"
                        },
                        selected = state.repeat != RepeatMode.OFF,
                        onClick = { controller.cycleRepeat() },
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.sourceName.isNotBlank()) MetaPill("From ${state.sourceName}")
                    if (state.shuffle) MetaPill("Shuffle")
                    when (state.repeat) {
                        RepeatMode.ALL -> MetaPill("Repeat all")
                        RepeatMode.ONE -> MetaPill("Repeat one")
                        RepeatMode.OFF -> Unit
                    }
                    MetaPill("${state.queue.size} in queue")
                    if (state.sleepTimerEndsAtMs != null) MetaPill("Sleep timer")
                    if (state.isBuffering) MetaPill("Buffering")
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SivChip(label = "Lyrics", selected = false, onClick = { nav.openLyrics() })
                    SivChip(label = "Queue", selected = false, onClick = { nav.openQueue() })
                    SivChip(label = "Equalizer", selected = false, onClick = { nav.openEqualizer() })
                    SivChip(
                        label = "Sleep timer",
                        selected = state.sleepTimerEndsAtMs != null,
                        onClick = { showSleep = true },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(
                        icon = when {
                            state.muted || state.volume == 0 -> SivIcons.VolumeMute
                            state.volume < 50 -> SivIcons.VolumeLow
                            else -> SivIcons.VolumeHigh
                        },
                        contentDescription = if (state.muted) "Unmute" else "Mute",
                        onClick = { controller.toggleMute() },
                    )
                    SivSlider(
                        value = if (state.muted) 0f else state.volume / 100f,
                        onValueChange = { controller.setVolume((it * 100f).roundToInt()) },
                        modifier = Modifier.weight(1f),
                    )
                }

                val error = state.error
                if (error != null) {
                    Spacer(Modifier.height(4.dp))
                    SivCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = SivIcons.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Playback issue",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Assertive
                                    },
                                )
                            }
                            IconAction(
                                icon = SivIcons.Close,
                                contentDescription = "Dismiss error",
                                onClick = { controller.clearError() },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                val nextIndex = state.index + 1
                val upNext = state.queue.getOrNull(nextIndex)
                if (!state.shuffle && upNext != null) {
                    SivCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { controller.jumpTo(nextIndex) },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SivCover(
                                model = upNext.thumbnail,
                                contentDescription = null,
                                modifier = Modifier.size(44.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Up next",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = upNext.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = upNext.artists.ifBlank { "Unknown artist" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = SivIcons.Next,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showSleep) {
        SleepTimerDialog(onDismiss = { showSleep = false })
    }
}

/**
 * Isolates the ticking playback position from the rest of the player so only the slider and
 * time labels recompose on each position update.
 */
@Composable
private fun PlayerProgress(
    controller: PlayerController,
    songKey: String,
    fallbackDurationMs: Long,
) {
    val positionMs by controller.positionMs.collectAsStateWithLifecycle()
    val durationMs by controller.durationMs.collectAsStateWithLifecycle()
    var scrubMs by remember(songKey) { mutableStateOf<Long?>(null) }
    val knownDuration = when {
        durationMs > 0L -> durationMs
        fallbackDurationMs > 0L -> fallbackDurationMs
        else -> 0L
    }
    val totalMs = knownDuration.coerceAtLeast(1L)
    val displayPosition = (scrubMs ?: positionMs).coerceIn(0L, totalMs)
    SivSlider(
        value = displayPosition.toFloat(),
        onValueChange = { scrubMs = it.toLong() },
        valueRange = 0f..totalMs.toFloat(),
        onValueChangeFinished = {
            scrubMs?.let { controller.seekTo(it) }
            scrubMs = null
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = formatTime(displayPosition),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = formatTime(knownDuration),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
