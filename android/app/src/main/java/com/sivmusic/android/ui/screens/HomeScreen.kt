package com.sivmusic.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.HomeChip
import com.sivmusic.android.data.model.HomePage
import com.sivmusic.android.data.model.HomeSection
import com.sivmusic.android.data.model.MoodSection
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.HorizontalSection
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivChip
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import com.sivmusic.android.ui.theme.contrastText
import java.util.Calendar
import kotlinx.coroutines.launch

private fun greetingForHour(hour: Int): String = when (hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Late night session"
}

private fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(hex.toColorInt()) }.getOrDefault(fallback)

@Composable
fun HomeScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val repository = container.repository

    var home by remember { mutableStateOf<HomePage?>(null) }
    var moods by remember { mutableStateOf<List<MoodSection>>(emptyList()) }
    var recent by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshTick) {
        loading = true
        error = null
        val force = refreshTick > 0
        when (val result = repository.home(force = force)) {
            is Load.Ok -> home = result.value
            is Load.Err -> error = result.message
        }
        if (moods.isEmpty()) {
            (repository.moods() as? Load.Ok)?.let { moods = it.value }
        }
        recent = repository.recentDistinctSongs(limit = 8)
        loading = false
    }

    val greeting = remember(refreshTick) {
        greetingForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Column(modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = greeting,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "What do you want to hear?",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    IconAction(
                        icon = SivIcons.Replay,
                        contentDescription = "Refresh home",
                        onClick = { refreshTick += 1 },
                    )
                    IconAction(
                        icon = SivIcons.Settings,
                        contentDescription = "Settings",
                        onClick = { nav.openSettings() },
                    )
                }
                Spacer(Modifier.height(12.dp))
                SivCard(
                    onClick = { nav.openSearch() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = SivIcons.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Songs, artists, albums, podcasts",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (loading && home == null) {
            item { LoadingState(message = "Tuning your home feed.", modifier = Modifier.padding(top = 48.dp)) }
        } else if (error != null && home == null) {
            item {
                com.sivmusic.android.ui.components.ErrorState(
                    message = error ?: "Could not load home.",
                    onRetry = { refreshTick += 1 },
                    modifier = Modifier.padding(top = 32.dp),
                )
            }
        } else {
            val page = home
            if (page != null && page.chips.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        page.chips.forEach { chip ->
                            SivChip(
                                label = chip.title,
                                selected = false,
                                onClick = { nav.openMood(chip.title, chip.params) },
                            )
                        }
                    }
                }
            }

            if (moods.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Moods & genres",
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                items(moods, key = { "mood-${it.title}" }) { section ->
                    MoodShelf(section = section, onOpen = { tile -> nav.openMood(tile.title, tile.params) })
                }
            }

            if (recent.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Jump back in",
                        subtitle = "Picked up from your recent listening",
                        actionLabel = "History",
                        onAction = { nav.openHistory() },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(recent.take(5), key = { "recent-${it.videoId}" }) { song ->
                    SongRow(
                        song = song,
                        onClick = {
                            val queue = recent
                            val start = queue.indexOfFirst { it.videoId == song.videoId }.coerceAtLeast(0)
                            playAndOpen(container, nav, queue, start, sourceName = "Recently played")
                        },
                        onMore = {
                            scope.launch {
                                snackbar.showSnackbar("Use the player queue to manage ${song.title}.")
                            }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }

            val sections = page?.sections.orEmpty()
            items(sections, key = { "section-${it.title}" }) { section ->
                HomeSectionBlock(
                    section = section,
                    onItemClick = { item ->
                        handleBrowseClick(container, nav, item, section.items, section.title)
                    },
                    onMore = {
                        val params = section.moreParams
                        if (!params.isNullOrBlank()) {
                            nav.openMood(section.title, params)
                        } else if (!section.moreBrowseId.isNullOrBlank()) {
                            nav.openMood(section.title, "browse:${section.moreBrowseId}")
                        }
                    },
                )
            }

            if (page != null && sections.isEmpty() && recent.isEmpty() && moods.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Nothing to show right now",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Check your connection or pull fresh picks.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        SivButton(
                            text = "Try again",
                            onClick = { refreshTick += 1 },
                            icon = SivIcons.Replay,
                            style = SivButtonStyle.SECONDARY,
                        )
                    }
                }
            }

            item {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HomeShortcut(icon = SivIcons.Chart, label = "Stats", modifier = Modifier.weight(1f)) { nav.openStats() }
                    HomeShortcut(icon = SivIcons.Sparkles, label = "Smart mixes", modifier = Modifier.weight(1f)) { nav.openSmart("recent") }
                    HomeShortcut(icon = SivIcons.Users, label = "Listen Together", modifier = Modifier.weight(1f)) { nav.openListenTogether() }
                }
            }
        }
    }
}

@Composable
private fun MoodShelf(section: MoodSection, onOpen: (com.sivmusic.android.data.model.MoodTile) -> Unit) {
    if (section.items.isEmpty()) return
    Column(modifier = Modifier.padding(top = 4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            section.items.forEach { tile ->
                val base = parseHexColor(tile.colorHex, MaterialTheme.colorScheme.primary)
                val textColor = base.contrastText()
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(SivRadius.artwork))
                        .background(base)
                        .clickable { onOpen(tile) }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text(
                        text = tile.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeSectionBlock(
    section: HomeSection,
    onItemClick: (BrowseItem) -> Unit,
    onMore: () -> Unit,
) {
    if (section.items.isEmpty()) return
    val hasMore = !section.moreParams.isNullOrBlank() || !section.moreBrowseId.isNullOrBlank()
    HorizontalSection(
        title = section.title,
        items = section.items,
        onItemClick = onItemClick,
        modifier = Modifier.padding(top = 6.dp),
        onMore = if (hasMore) onMore else null,
    )
}

@Composable
private fun HomeShortcut(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    SivCard(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
