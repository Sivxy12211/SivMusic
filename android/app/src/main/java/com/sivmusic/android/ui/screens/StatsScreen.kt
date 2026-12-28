package com.sivmusic.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.AppContainer
import com.sivmusic.android.data.stats.StatsEngine
import com.sivmusic.android.data.stats.StatsOverview
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivNavigator
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.StatTile
import com.sivmusic.android.ui.components.formatCount
import com.sivmusic.android.ui.components.percentText
import com.sivmusic.android.ui.icons.SivIcons
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException

@Composable
fun StatsScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val repository = container.repository
    val libraryVersion by repository.libraryVersion.collectAsStateWithLifecycle()

    var overview by remember { mutableStateOf<StatsOverview?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(libraryVersion, reloadTick) {
        loading = true
        error = null
        try {
            overview = repository.stats()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.message ?: "Could not load your listening stats."
        } finally {
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(title = "Stats", onBack = { nav.back() })

        when {
            loading && overview == null -> LoadingState(
                message = "Loading your stats…",
                modifier = Modifier.padding(top = 64.dp),
            )

            error != null -> ErrorState(
                message = error.orEmpty(),
                onRetry = { reloadTick++ },
            )

            overview == null -> LoadingState()

            else -> {
                val current = overview
                if (current == null) {
                    LoadingState()
                } else {
                    StatsBody(container = container, nav = nav, o = current)
                }
            }
        }
    }
}

@Composable
private fun StatsBody(
    container: AppContainer,
    nav: SivNavigator,
    o: StatsOverview,
) {
    if (o.totalPlays == 0) {
        EmptyState(
            icon = SivIcons.Chart,
            title = "No listening stats yet",
            message = "Play something and your listening time, top songs and streaks show up here.",
            actionLabel = "Find music",
            onAction = { nav.openTopLevel("search") },
        )
        return
    }

    val hourValues = List(24) { o.byHour.getOrElse(it) { 0 }.toFloat() }
    val hourLabels = List(24) { String.format(Locale.US, "%02d", it) }
    val hourPeak = peakIndex(hourValues)
    val weekdayValues = List(7) { o.byWeekday.getOrElse(it) { 0 }.toFloat() }
    val weekdayLabels = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val weekdayPeak = peakIndex(weekdayValues)
    val recent = o.last30Days
    val recentValues = recent.map { it.plays.toFloat() }
    val recentLabels = recent.map { dayOfMonth(it.epochDay) }
    val recentPeak = peakIndex(recentValues)
    val recentDetail = when {
        recent.isEmpty() -> null
        recent.size == 1 -> formatEpochDay(recent.first().epochDay)
        else -> "${formatEpochDay(recent.first().epochDay)} – ${formatEpochDay(recent.last().epochDay)}"
    }
    val topSource = o.bySource.firstOrNull()?.title
        ?.takeIf { it.isNotBlank() }
        ?.replaceFirstChar { it.uppercase() }
        ?: "—"
    val tiles = listOf(
        "Listening time" to StatsEngine.formatDuration(o.totalMs),
        "Plays" to formatCount(o.totalPlays),
        "Unique songs" to formatCount(o.uniqueSongs),
        "Artists" to formatCount(o.uniqueArtists),
        "Albums" to formatCount(o.uniqueAlbums),
        "Day streak" to "${formatCount(o.currentStreakDays)} ${plural(o.currentStreakDays, "day")}",
        "Longest streak" to "${formatCount(o.longestStreakDays)} ${plural(o.longestStreakDays, "day")}",
        "Top source" to topSource,
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 40.dp),
    ) {
        item(key = "stats-hero") {
            StatHero(
                caption = "All-time listening",
                value = StatsEngine.formatDuration(o.totalMs),
                subtitle = "${formatCount(o.totalPlays)} ${plural(o.totalPlays, "play")} · " +
                    "${formatCount(o.uniqueSongs)} ${plural(o.uniqueSongs, "song")}",
                icon = SivIcons.Chart,
            )
        }

        tiles.chunked(2).forEachIndexed { rowIndex, row ->
            item(key = "stats-tiles-$rowIndex") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEach { (label, value) ->
                        StatTile(
                            value = value,
                            label = label,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        item(key = "stats-wrapped-cta") {
            WrappedCallToAction(
                year = LocalDate.now().year,
                onClick = { nav.openWrapped() },
            )
        }

        item(key = "stats-chart-hour") {
            ChartCard(
                title = "Listening by hour",
                detail = if (hourPeak >= 0) "Peak ${hourLabels[hourPeak]}:00" else null,
                values = hourValues,
                labels = hourLabels,
                labelEvery = 3,
                highlightIndex = hourPeak,
                emptyText = "No hourly listening data yet.",
            )
        }

        item(key = "stats-chart-weekday") {
            ChartCard(
                title = "Listening by weekday",
                detail = if (weekdayPeak >= 0) "Peak ${weekdayLabels[weekdayPeak]}" else null,
                values = weekdayValues,
                labels = weekdayLabels,
                labelEvery = 1,
                highlightIndex = weekdayPeak,
                emptyText = "No weekday listening data yet.",
            )
        }

        item(key = "stats-chart-recent") {
            ChartCard(
                title = "Last 30 days",
                detail = recentDetail,
                values = recentValues,
                labels = recentLabels,
                labelEvery = 5,
                highlightIndex = recentPeak,
                emptyText = "No plays in the last 30 days.",
            )
        }

        if (o.topSongs.isNotEmpty()) {
            item(key = "stats-songs-header") {
                SectionHeader(title = "Top songs", subtitle = "Most played tracks")
            }
            itemsIndexed(
                items = o.topSongs,
                key = { index, entry -> "stats-songs-$index-${entry.id}" },
            ) { index, entry ->
                TopEntryRow(
                    rank = index,
                    entry = entry,
                    artworkIcon = SivIcons.Note,
                    trailingLabel = StatsEngine.formatDuration(entry.msPlayed),
                    onClick = {
                        playAndOpen(
                            container = container,
                            nav = nav,
                            songs = o.topSongs.map { it.toSong() },
                            startIndex = index,
                            sourceName = "Stats",
                        )
                    },
                )
            }
        }

        if (o.topArtists.isNotEmpty()) {
            item(key = "stats-artists-header") {
                SectionHeader(title = "Top artists", subtitle = "Most played artists")
            }
            itemsIndexed(
                items = o.topArtists,
                key = { index, entry -> "stats-artists-$index-${entry.id}" },
            ) { index, entry ->
                TopEntryRow(
                    rank = index,
                    entry = entry,
                    artworkIcon = SivIcons.Users,
                    trailingLabel = StatsEngine.formatDuration(entry.msPlayed),
                )
            }
        }

        if (o.topAlbums.isNotEmpty()) {
            item(key = "stats-albums-header") {
                SectionHeader(title = "Top albums", subtitle = "Most played albums")
            }
            itemsIndexed(
                items = o.topAlbums,
                key = { index, entry -> "stats-albums-$index-${entry.id}" },
            ) { index, entry ->
                val onAlbumClick: (() -> Unit)? = if (isAlbumId(entry.id)) {
                    { nav.openAlbum(entry.id) }
                } else {
                    null
                }
                TopEntryRow(
                    rank = index,
                    entry = entry,
                    artworkIcon = SivIcons.Library,
                    trailingLabel = StatsEngine.formatDuration(entry.msPlayed),
                    onClick = onAlbumClick,
                )
            }
        }

        if (o.topDecades.isNotEmpty()) {
            item(key = "stats-decades-header") {
                SectionHeader(title = "Top decades", subtitle = "Decades ranked by plays")
            }
            itemsIndexed(
                items = o.topDecades,
                key = { index, entry -> "stats-decades-$index-${entry.id}" },
            ) { index, entry ->
                TopEntryRow(
                    rank = index,
                    entry = entry,
                    artworkIcon = SivIcons.Clock,
                )
            }
        }

        if (o.bySource.isNotEmpty()) {
            item(key = "stats-sources-header") {
                SectionHeader(title = "Sources", subtitle = "Where your plays came from")
            }
            itemsIndexed(
                items = o.bySource,
                key = { index, entry -> "stats-sources-$index-${entry.id}" },
            ) { index, entry ->
                TopEntryRow(
                    rank = index,
                    entry = entry.copy(title = entry.title.replaceFirstChar { it.uppercase() }),
                    artworkIcon = SivIcons.Cast,
                    trailingLabel = if (o.totalPlays > 0) {
                        percentText(entry.plays.toFloat() / o.totalPlays.toFloat())
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun StatHero(
    caption: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    SivCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelLarge,
                    color = accent,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Surface(
                shape = CircleShape,
                color = accent.copy(alpha = 0.12f),
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WrappedCallToAction(
    year: Int,
    onClick: () -> Unit,
) {
    SivCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f),
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = SivIcons.Sparkles,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Your $year Wrapped",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Top songs, artists and listening time this year",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = SivIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ChartCard(
    title: String,
    detail: String?,
    values: List<Float>,
    labels: List<String>,
    labelEvery: Int,
    highlightIndex: Int,
    emptyText: String,
) {
    SivCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        ChartHeading(title = title, detail = detail)
        Spacer(Modifier.height(12.dp))
        if (values.isEmpty() || values.none { it > 0f }) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            BarChart(
                values = values,
                labels = labels,
                labelEvery = labelEvery,
                highlightIndex = highlightIndex,
            )
        }
    }
}

@Composable
private fun ChartHeading(
    title: String,
    detail: String?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (!detail.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun plural(count: Int, word: String): String = if (count == 1) word else "${word}s"

private fun peakIndex(values: List<Float>): Int {
    val max = values.maxOrNull() ?: return -1
    if (!(max > 0f)) return -1
    return values.indexOf(max)
}

private fun isAlbumId(id: String): Boolean = id.startsWith("MPRE")

private fun dayMillis(epochDay: Long): Long =
    LocalDate.ofEpochDay(epochDay).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun formatEpochDay(epochDay: Long): String = formatDay(dayMillis(epochDay))

private fun dayOfMonth(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).dayOfMonth.toString()
