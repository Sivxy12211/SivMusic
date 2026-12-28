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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.AppContainer
import com.sivmusic.android.data.stats.StatsEngine
import com.sivmusic.android.data.stats.WrappedSummary
import com.sivmusic.android.ui.components.ChipRow
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivChip
import com.sivmusic.android.ui.components.SivNavigator
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.StatTile
import com.sivmusic.android.ui.components.formatCount
import com.sivmusic.android.ui.icons.SivIcons
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException

private val MONTH_LABELS = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")

private val MONTH_NAMES = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

@Composable
fun WrappedScreen(year: Int) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val repository = container.repository

    var chosen by remember { mutableIntStateOf(year) }
    var years by remember { mutableStateOf<List<Int>>(emptyList()) }
    var yearsLoaded by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<WrappedSummary?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        years = try {
            repository.wrappedYears()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
        yearsLoaded = true
        if (chosen <= 0) {
            chosen = years.firstOrNull() ?: -1
        }
    }

    LaunchedEffect(chosen, reloadTick, yearsLoaded) {
        if (!yearsLoaded) return@LaunchedEffect
        error = null
        if (chosen <= 0) {
            summary = null
            loading = false
            return@LaunchedEffect
        }
        if (summary?.year != chosen) {
            summary = null
        }
        loading = true
        try {
            summary = repository.wrapped(chosen)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.message ?: "Could not load your Wrapped."
        } finally {
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(title = "Wrapped", onBack = { nav.back() })

        val yearOptions = (listOf(chosen) + years)
            .filter { it > 0 }
            .distinct()
            .sortedDescending()
        if (yearOptions.size > 1) {
            ChipRow {
                yearOptions.forEach { y ->
                    SivChip(
                        label = "$y",
                        selected = y == chosen,
                        onClick = { chosen = y },
                    )
                }
            }
        }

        when {
            loading && summary == null -> LoadingState(
                message = "Building your Wrapped…",
                modifier = Modifier.padding(top = 64.dp),
            )

            error != null -> ErrorState(
                message = error.orEmpty(),
                onRetry = { reloadTick++ },
            )

            chosen <= 0 -> EmptyState(
                icon = SivIcons.Sparkles,
                title = "No Wrapped yet",
                message = "Play some music and your year in listening appears here.",
                actionLabel = "Find music",
                onAction = { nav.openTopLevel("search") },
            )

            summary == null -> EmptyState(
                icon = SivIcons.Sparkles,
                title = "Nothing played in $chosen",
                message = "Pick another year or start listening.",
                actionLabel = "Back to stats",
                onAction = { nav.openStats() },
            )

            else -> {
                val current = summary
                if (current == null) {
                    LoadingState()
                } else {
                    WrappedBody(
                        container = container,
                        nav = nav,
                        chosen = chosen,
                        s = current,
                    )
                }
            }
        }
    }
}

@Composable
private fun WrappedBody(
    container: AppContainer,
    nav: SivNavigator,
    chosen: Int,
    s: WrappedSummary,
) {
    val monthValues = List(12) { s.byMonth.getOrElse(it) { 0L }.toFloat() }
    val monthPeak = peakIndex(monthValues)
    val hourValues = List(24) { s.byHour.getOrElse(it) { 0 }.toFloat() }
    val hourLabels = List(24) { String.format(Locale.US, "%02d", it) }
    val hourPeak = peakIndex(hourValues)
    val busiest = s.busiestDay
    val busiestTile = if (busiest != null) {
        val plays = "${formatCount(busiest.plays)} ${plural(busiest.plays, "play")}"
        "Busiest day · $plays" to formatDay(dayMillis(busiest.epochDay))
    } else {
        "Busiest day" to "—"
    }
    val tiles = listOf(
        "Listening time" to StatsEngine.formatDuration(s.totalMs),
        "Plays" to formatCount(s.totalPlays),
        "Unique songs" to formatCount(s.uniqueSongs),
        "Artists" to formatCount(s.uniqueArtists),
        "Top decade" to (s.topDecade?.title ?: "—"),
        busiestTile,
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 40.dp),
    ) {
        item(key = "wrapped-hero") {
            WrappedHero(year = chosen, summary = s)
        }

        tiles.chunked(2).forEachIndexed { rowIndex, row ->
            item(key = "wrapped-tiles-$rowIndex") {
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
                            accent = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    if (row.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        item(key = "wrapped-chart-month") {
            ChartCard(
                title = "Listening by month",
                detail = if (monthPeak >= 0) "Peak ${MONTH_NAMES[monthPeak]}" else null,
                values = monthValues,
                labels = MONTH_LABELS,
                labelEvery = 1,
                highlightIndex = monthPeak,
                emptyText = "No listening time recorded by month.",
            )
        }

        item(key = "wrapped-chart-hour") {
            ChartCard(
                title = "Listening by hour",
                detail = if (hourPeak >= 0) "Peak ${hourLabels[hourPeak]}:00" else null,
                values = hourValues,
                labels = hourLabels,
                labelEvery = 3,
                highlightIndex = hourPeak,
                emptyText = "No hourly listening data for $chosen.",
            )
        }

        if (s.topSongs.isNotEmpty()) {
            item(key = "wrapped-songs-header") {
                SectionHeader(title = "Top songs", subtitle = "Most played tracks of $chosen")
            }
            itemsIndexed(
                items = s.topSongs,
                key = { index, entry -> "wrapped-songs-$index-${entry.id}" },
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
                            songs = s.topSongs.map { it.toSong() },
                            startIndex = index,
                            sourceName = "Wrapped $chosen",
                        )
                    },
                )
            }
        }

        if (s.topArtists.isNotEmpty()) {
            item(key = "wrapped-artists-header") {
                SectionHeader(title = "Top artists", subtitle = "Most played artists of $chosen")
            }
            itemsIndexed(
                items = s.topArtists,
                key = { index, entry -> "wrapped-artists-$index-${entry.id}" },
            ) { index, entry ->
                TopEntryRow(
                    rank = index,
                    entry = entry,
                    artworkIcon = SivIcons.Users,
                    trailingLabel = StatsEngine.formatDuration(entry.msPlayed),
                )
            }
        }

        if (s.topAlbums.isNotEmpty()) {
            item(key = "wrapped-albums-header") {
                SectionHeader(title = "Top albums", subtitle = "Most played albums of $chosen")
            }
            itemsIndexed(
                items = s.topAlbums,
                key = { index, entry -> "wrapped-albums-$index-${entry.id}" },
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
    }
}

@Composable
private fun WrappedHero(
    year: Int,
    summary: WrappedSummary,
) {
    SivCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Your $year in music",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = StatsEngine.formatDuration(summary.totalMs),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${formatCount(summary.totalPlays)} ${plural(summary.totalPlays, "play")} · " +
                        "${formatCount(summary.uniqueSongs)} ${plural(summary.uniqueSongs, "song")} · " +
                        "${formatCount(summary.uniqueArtists)} ${plural(summary.uniqueArtists, "artist")}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f),
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = SivIcons.Sparkles,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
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
