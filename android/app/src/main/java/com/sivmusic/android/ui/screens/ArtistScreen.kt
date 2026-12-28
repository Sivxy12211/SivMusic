package com.sivmusic.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.ArtistPage
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.HorizontalSection
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCover
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.icons.SivIcons
import kotlinx.coroutines.launch

@Composable
fun ArtistScreen(browseId: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val repository = container.repository
    val playerState by container.controller.state.collectAsStateWithLifecycle()

    var artist by remember { mutableStateOf<ArtistPage?>(null) }
    var followed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var sheetSong by remember { mutableStateOf<Song?>(null) }
    var radioLoading by remember { mutableStateOf(false) }
    var descExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(browseId, reloadTick) {
        loading = true
        error = null
        when (val result = repository.artist(browseId)) {
            is Load.Ok -> {
                artist = result.value
                followed = repository.isArtistSaved(browseId)
            }
            is Load.Err -> {
                error = result.message
                if (artist == null) followed = repository.isArtistSaved(browseId)
            }
        }
        loading = false
    }

    val page = artist

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Artist",
            onBack = { nav.back() },
            actions = {
                IconAction(
                    icon = if (followed) SivIcons.HeartFilled else SivIcons.Heart,
                    contentDescription = if (followed) "Unfollow artist" else "Follow artist",
                    selected = followed,
                    enabled = page != null,
                    onClick = {
                        val current = page ?: return@IconAction
                        scope.launch {
                            followed = repository.toggleArtistSaved(
                                browseId = browseId,
                                name = current.name,
                                thumbnail = current.thumbnail ?: current.avatar,
                                subscribers = current.subscribers,
                            )
                            snackbar.showSnackbar(
                                if (followed) "Following ${current.name}" else "Unfollowed ${current.name}",
                            )
                        }
                    },
                )
            },
        )

        when {
            loading && page == null -> LoadingState(
                message = "Loading artist.",
                modifier = Modifier.padding(top = 64.dp),
            )
            error != null && page == null -> ErrorState(
                message = error ?: "Could not load this artist.",
                onRetry = { reloadTick += 1 },
                modifier = Modifier.padding(top = 64.dp),
            )
            page == null -> ErrorState(
                message = "This artist is unavailable.",
                onRetry = { nav.back() },
                modifier = Modifier.padding(top = 64.dp),
            )
            else -> {
                val hasContent = page.topSongs.isNotEmpty() || page.sections.any { it.items.isNotEmpty() }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 40.dp),
                ) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            SivCover(
                                model = page.avatar ?: page.thumbnail,
                                contentDescription = "Portrait of ${page.name}",
                                modifier = Modifier
                                    .width(132.dp)
                                    .height(132.dp),
                                shape = CircleShape,
                                placeholderIcon = SivIcons.Users,
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = page.name,
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            val meta = listOfNotNull(
                                page.subscribers?.takeIf { it.isNotBlank() },
                                page.monthlyListeners?.takeIf { it.isNotBlank() }?.let { "$it monthly listeners" },
                            ).joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            val description = page.description
                            if (!description.isNullOrBlank()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    maxLines = if (descExpanded) 12 else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { descExpanded = !descExpanded },
                                )
                                if (description.length > 120) {
                                    Text(
                                        text = if (descExpanded) "Show less" else "Read more",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .clickable { descExpanded = !descExpanded }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    )
                                }
                            }
                        }
                    }
                    item {
                        ActionButtonsRow(
                            onPlay = {
                                if (page.topSongs.isNotEmpty()) {
                                    playAndOpen(container, nav, page.topSongs, 0, page.name, browseId)
                                }
                            },
                            onShuffle = {
                                if (page.topSongs.isNotEmpty()) {
                                    shuffleAndOpen(container, nav, page.topSongs, page.name, browseId)
                                }
                            },
                            enabled = page.topSongs.isNotEmpty(),
                            extra = {
                                val radioId = page.radioPlaylistId
                                SivButton(
                                    text = if (radioLoading) "Starting radio" else "Radio",
                                    onClick = {
                                        if (radioId.isNullOrBlank() || radioLoading) return@SivButton
                                        radioLoading = true
                                        scope.launch {
                                            try {
                                                when (val result = repository.next(playlistId = radioId)) {
                                                    is Load.Ok -> {
                                                        val songs = result.value.items
                                                        if (songs.isEmpty()) {
                                                            snackbar.showSnackbar("No radio tracks were returned.")
                                                        } else {
                                                            playAndOpen(
                                                                container = container,
                                                                nav = nav,
                                                                songs = songs,
                                                                startIndex = 0,
                                                                sourceName = "${page.name} Radio",
                                                                sourceId = "artist-radio:$browseId",
                                                            )
                                                        }
                                                    }
                                                    is Load.Err -> snackbar.showSnackbar(result.message)
                                                }
                                            } finally {
                                                radioLoading = false
                                            }
                                        }
                                    },
                                    icon = SivIcons.Live,
                                    style = SivButtonStyle.SECONDARY,
                                    enabled = !radioId.isNullOrBlank() && !radioLoading,
                                )
                            },
                        )
                    }
                    if (page.topSongs.isNotEmpty()) {
                        item {
                            SectionHeader(
                                title = "Popular",
                                subtitle = "${page.topSongs.size} tracks · ${com.sivmusic.android.ui.components.formatDurationMs(page.topSongs.sumOf { it.durationMs })}",
                            )
                        }
                        itemsIndexed(
                            items = page.topSongs,
                            key = { index, song -> "artist-top-${song.videoId}:$index" },
                        ) { index, song ->
                            SongRow(
                                song = song,
                                onClick = {
                                    playAndOpen(container, nav, page.topSongs, index, page.name, browseId)
                                },
                                isCurrent = playerState.current?.videoId == song.videoId,
                                isPlaying = playerState.isPlaying,
                                onMore = { sheetSong = song },
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        }
                    }
                    itemsIndexed(
                        items = page.sections.filter { it.items.isNotEmpty() },
                        key = { index, section -> "artist-section-$index-${section.title}" },
                    ) { _, section ->
                        HorizontalSection(
                            title = section.title,
                            items = section.items,
                            onItemClick = { item ->
                                handleBrowseClick(container, nav, item, section.items, section.title)
                            },
                            onMore = {
                                val params = section.moreParams
                                val browse = section.moreBrowseId
                                when {
                                    !params.isNullOrBlank() -> nav.openMood(section.title, params)
                                    !browse.isNullOrBlank() -> nav.openMood(section.title, "browse:$browse")
                                }
                            },
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (!hasContent) {
                        item {
                            EmptyState(
                                icon = SivIcons.Users,
                                title = "No tracks from ${page.name} yet",
                                message = "This artist has no playable tracks in the catalog right now.",
                                actionLabel = "Explore home",
                                onAction = { nav.openTopLevel("home") },
                                modifier = Modifier.padding(top = 24.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    val active = sheetSong
    if (active != null) {
        SongActionsSheet(
            song = active,
            onDismiss = { sheetSong = null },
            onPlayNext = { container.controller.playNext(active) },
            onAddToQueue = { container.controller.addToQueue(active) },
        )
    }
}

@Suppress("unused")
private fun artistArrangement(): Arrangement.Horizontal = Arrangement.spacedBy(8.dp)
