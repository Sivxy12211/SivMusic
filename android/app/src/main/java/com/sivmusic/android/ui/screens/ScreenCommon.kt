package com.sivmusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sivmusic.android.AppContainer
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.BrowseKind
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.stats.TopEntry
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivNavigator
import com.sivmusic.android.ui.components.formatCount
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Replace the queue with [songs], start at [startIndex] and open the full-screen Now Playing route. */
fun playAndOpen(
    container: AppContainer,
    nav: SivNavigator,
    songs: List<Song>,
    startIndex: Int = 0,
    sourceName: String = "",
    sourceId: String? = null,
    shuffle: Boolean = false,
) {
    if (songs.isEmpty()) return
    val controller = container.controller
    controller.setShuffle(shuffle)
    controller.play(
        songs = songs,
        startIndex = startIndex.coerceIn(0, songs.lastIndex),
        sourceName = sourceName,
        sourceId = sourceId,
    )
    nav.openPlayer()
}

fun shuffleAndOpen(
    container: AppContainer,
    nav: SivNavigator,
    songs: List<Song>,
    sourceName: String = "",
    sourceId: String? = null,
) = playAndOpen(container, nav, songs, 0, sourceName, sourceId, shuffle = true)

/** Route a card tap: songs play in the context of their siblings, containers open their own screen. */
fun handleBrowseClick(
    container: AppContainer,
    nav: SivNavigator,
    item: BrowseItem,
    siblings: List<BrowseItem> = emptyList(),
    sourceName: String = "",
) {
    when (item.kind) {
        BrowseKind.SONG -> {
            val songs = siblings.filter { it.kind == BrowseKind.SONG }.map { it.toSong() }
                .ifEmpty { listOf(item.toSong()) }
            val index = songs.indexOfFirst { it.videoId == item.id }.coerceAtLeast(0)
            playAndOpen(container, nav, songs, index, sourceName)
        }
        BrowseKind.ALBUM -> nav.openAlbum(item.id)
        BrowseKind.ARTIST -> nav.openArtist(item.id)
        BrowseKind.PLAYLIST -> nav.openPlaylist(item.id)
    }
}

@Composable
fun ActionButtonsRow(
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    playLabel: String = "Play",
    shuffleLabel: String = "Shuffle",
    onShuffle: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    downloadLabel: String = "Download",
    downloading: Boolean = false,
    extra: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SivButton(
            text = playLabel,
            onClick = onPlay,
            icon = SivIcons.Play,
            enabled = enabled,
        )
        if (onShuffle != null) {
            SivButton(
                text = shuffleLabel,
                onClick = onShuffle,
                icon = SivIcons.Shuffle,
                style = SivButtonStyle.SECONDARY,
                enabled = enabled,
            )
        }
        if (onDownload != null) {
            SivButton(
                text = if (downloading) "Downloading" else downloadLabel,
                onClick = onDownload,
                icon = if (downloading) SivIcons.DownloadDone else SivIcons.Download,
                style = SivButtonStyle.SECONDARY,
                enabled = enabled && !downloading,
            )
        }
        extra?.invoke(this)
    }
}

/** Lightweight labelled bar chart used by Stats and Wrapped. Values are counts or milliseconds. */
@Composable
fun BarChart(
    values: List<Float>,
    modifier: Modifier = Modifier,
    labels: List<String>? = null,
    height: Dp = 120.dp,
    highlightIndex: Int = -1,
    tint: Color = MaterialTheme.colorScheme.primary,
    labelEvery: Int = 1,
) {
    if (values.isEmpty()) return
    val max = values.maxOrNull()?.coerceAtLeast(0f) ?: 0f
    val summary = if (max <= 0f) "Chart with no recorded values" else {
        val peak = values.indexOf(max)
        val peakLabel = labels?.getOrNull(peak)
        "Bar chart, ${values.size} bars, peak ${max.roundToInt()}${if (peakLabel != null) " at $peakLabel" else ""}"
    }
    val barShape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = summary },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(height),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            values.forEachIndexed { index, value ->
                val fraction = if (max <= 0f) 0f else (value.coerceAtLeast(0f) / max).coerceIn(0f, 1f)
                val highlighted = index == highlightIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .fillMaxHeight(fraction)
                            .clip(barShape)
                            .background(if (highlighted) tint else tint.copy(alpha = 0.72f)),
                    )
                }
            }
        }
        if (labels != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                labels.forEachIndexed { index, label ->
                    val show = index % labelEvery.coerceAtLeast(1) == 0 || index == labels.lastIndex
                    Text(
                        text = if (show) label else "",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** Maps a smart mix icon key to the matching vector icon. */
fun smartMixIcon(key: String): ImageVector = when (key) {
    "clock" -> SivIcons.Clock
    "fire" -> SivIcons.Sparkles
    "sparkles" -> SivIcons.Sparkles
    "bolt" -> SivIcons.Forward
    "wave" -> SivIcons.Equalizer
    "check" -> SivIcons.Check
    "download" -> SivIcons.Download
    "shuffle" -> SivIcons.Shuffle
    else -> SivIcons.Sparkles
}

/** Human label for a smart mix icon key. */
fun smartMixLabel(key: String): String = when (key) {
    "clock" -> "Recent"
    "fire" -> "Most played"
    "sparkles" -> "Sparkles"
    "bolt" -> "Quick"
    "wave" -> "Long"
    "check" -> "Clean"
    "download" -> "Offline"
    "shuffle" -> "Shuffle"
    else -> key.replaceFirstChar { it.uppercase() }
}

/** Convert a stats top entry into a playable song. */
fun TopEntry.toSong(): Song = Song(
    videoId = id,
    title = title,
    artists = subtitle,
    thumbnail = thumbnail,
    durationMs = msPlayed,
)

/** Ranked row for stats and wrapped lists. */
@Composable
fun TopEntryRow(
    rank: Int,
    entry: TopEntry,
    modifier: Modifier = Modifier,
    artworkIcon: ImageVector = SivIcons.Note,
    onClick: (() -> Unit)? = null,
    trailingLabel: String? = null,
) {
    val base = modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .padding(horizontal = 20.dp, vertical = 6.dp)
    val rowModifier = if (onClick != null) {
        base
            .clip(RoundedCornerShape(SivRadius.artwork))
            .clickable(role = Role.Button, onClick = onClick)
    } else {
        base
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "#${rank + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(32.dp),
        )
        SivCover(
            model = entry.thumbnail,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            placeholderIcon = artworkIcon,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val playsText = "${formatCount(entry.plays)} play${if (entry.plays == 1) "" else "s"}"
            val subtitle = listOf(entry.subtitle, playsText).filter { it.isNotBlank() }.joinToString(" · ")
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailingLabel != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailingLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Inline error banner with an optional dismiss action. */
@Composable
fun ErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier.padding(
                start = 16.dp,
                top = 4.dp,
                bottom = 4.dp,
                end = if (onDismiss != null) 4.dp else 16.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = SivIcons.Warning,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Assertive }
                    .padding(vertical = if (onDismiss != null) 8.dp else 12.dp),
            )
            if (onDismiss != null) {
                IconAction(
                    icon = SivIcons.Close,
                    contentDescription = "Dismiss",
                    onClick = onDismiss,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

fun formatRelativeTime(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (ms <= 0L) return "Never"
    val diff = (nowMs - ms).coerceAtLeast(0L)
    val minutes = diff / 60_000L
    val hours = diff / 3_600_000L
    val days = diff / 86_400_000L
    return when {
        minutes < 1L -> "Just now"
        minutes < 60L -> "$minutes min ago"
        hours < 24L -> "$hours hr ago"
        days < 7L -> "$days d ago"
        else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ms))
    }
}

fun formatDateTime(ms: Long): String =
    if (ms <= 0L) "Unknown" else SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(ms))

fun formatDay(ms: Long): String =
    if (ms <= 0L) "Unknown" else SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(ms))
