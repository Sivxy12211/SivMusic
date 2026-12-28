package com.sivmusic.android.ui.screens

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.BrowseKind
import com.sivmusic.android.data.model.SearchResults
import com.sivmusic.android.data.model.SearchSuggestions
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.HorizontalSection
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.MediaCard
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivChip
import com.sivmusic.android.ui.components.SivTextField
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.formatCount
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.SivRadius
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.rememberCoroutineScope

private val SEARCH_FILTERS = listOf(
    "all" to "All",
    "songs" to "Songs",
    "albums" to "Albums",
    "artists" to "Artists",
    "playlists" to "Playlists",
)

@Composable
fun SearchScreen(initialQuery: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val repository = container.repository

    var query by remember { mutableStateOf(initialQuery) }
    var submitted by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var suggestions by remember { mutableStateOf(SearchSuggestions()) }
    var history by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var filtered by remember { mutableStateOf<List<BrowseItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var requestTick by remember { mutableIntStateOf(0) }

    fun refreshHistory() {
        scope.launch { history = repository.searchHistory() }
    }

    LaunchedEffect(Unit) {
        history = repository.searchHistory()
        if (initialQuery.isNotBlank()) {
            submitted = initialQuery.trim()
        }
    }

    LaunchedEffect(query) {
        if (query.isBlank()) {
            suggestions = SearchSuggestions()
            return@LaunchedEffect
        }
        delay(220)
        when (val r = repository.suggestions(query.trim())) {
            is Load.Ok -> suggestions = r.value
            is Load.Err -> Unit
        }
    }

    LaunchedEffect(submitted, filter, requestTick) {
        val q = submitted.trim()
        if (q.isEmpty()) return@LaunchedEffect
        loading = true
        error = null
        try {
            if (filter == "all") {
                when (val r = repository.searchAll(q)) {
                    is Load.Ok -> {
                        results = r.value
                        filtered = emptyList()
                    }
                    is Load.Err -> error = r.message
                }
            } else {
                when (val r = repository.searchFiltered(q, filter)) {
                    is Load.Ok -> filtered = r.value
                    is Load.Err -> error = r.message
                }
            }
        } finally {
            loading = false
        }
    }

    fun submit(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        focusManager.clearFocus()
        query = q
        submitted = q
        results = null
        filtered = emptyList()
        error = null
        requestTick += 1
        scope.launch {
            repository.addSearchQuery(q)
            history = repository.searchHistory()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Search",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            IconButton(onClick = { nav.openSettings() }) {
                Icon(
                    imageVector = SivIcons.Settings,
                    contentDescription = "Search settings",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SivTextField(
            value = query,
            onValueChange = { query = it.take(200) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            placeholder = "Songs, artists, albums or podcasts",
            leadingIcon = SivIcons.Search,
            singleLine = true,
            shape = RoundedCornerShape(SivRadius.artwork),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit(query) }),
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            query = ""
                            submitted = ""
                            results = null
                            filtered = emptyList()
                            error = null
                        },
                    ) {
                        Icon(
                            imageVector = SivIcons.Close,
                            contentDescription = "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )

        if (submitted.isBlank()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                if (query.isBlank() && history.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 8.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Recent searches",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        repository.clearSearchHistory()
                                        history = emptyList()
                                    }
                                },
                            ) { Text("Clear") }
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            history.take(16).forEach { term ->
                                SivChip(
                                    label = term,
                                    selected = false,
                                    onClick = { submit(term) },
                                    leadingIcon = SivIcons.Search,
                                )
                            }
                        }
                    }
                }

                if (query.isNotBlank() && suggestions.queries.isNotEmpty()) {
                    item {
                        SectionHeader(title = "Suggestions", modifier = Modifier.padding(top = 8.dp))
                    }
                    itemsIndexed(
                        items = suggestions.queries.take(8),
                        key = { index, item -> "sq-$index-${item.text}" },
                    ) { _, suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { submit(suggestion.text) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (suggestion.history) SivIcons.Clock else SivIcons.Search,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.size(12.dp))
                                    Text(
                                        text = suggestion.text,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (suggestion.history) {
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            repository.removeSearchQuery(suggestion.text)
                                            history = repository.searchHistory()
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = SivIcons.Close,
                                        contentDescription = "Remove ${suggestion.text} from history",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (query.isNotBlank() && suggestions.items.isNotEmpty()) {
                    item {
                        SectionHeader(title = "Jump to", modifier = Modifier.padding(top = 4.dp))
                    }
                    itemsIndexed(
                        items = suggestions.items.take(6),
                        key = { index, item -> "si-${item.kind}:${item.id}:$index" },
                    ) { _, item ->
                        SearchItemRow(item = item) {
                            when (item.kind) {
                                BrowseKind.ALBUM -> nav.openAlbum(item.id)
                                BrowseKind.ARTIST -> nav.openArtist(item.id)
                                BrowseKind.PLAYLIST -> nav.openPlaylist(item.id)
                                BrowseKind.SONG -> submit(item.title)
                            }
                        }
                    }
                }

                if (query.isBlank() && history.isEmpty() && suggestions.items.isEmpty()) {
                    item {
                        EmptyState(
                            icon = SivIcons.Search,
                            title = "Find your next favorite",
                            message = "Search across songs, albums, artists and playlists. Your recent searches stay on this device.",
                            modifier = Modifier.padding(top = 40.dp),
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SEARCH_FILTERS.forEach { (key, label) ->
                    SivChip(
                        label = label,
                        selected = filter == key,
                        onClick = {
                            if (filter != key) {
                                filter = key
                                if (key == "all") results = null else filtered = emptyList()
                                error = null
                                requestTick += 1
                            }
                        },
                    )
                }
            }

            when {
                loading -> LoadingState(
                    message = "Searching for \"$submitted\".",
                    modifier = Modifier.padding(top = 40.dp),
                )
                error != null -> ErrorState(
                    message = error ?: "Search failed.",
                    onRetry = { requestTick += 1 },
                    modifier = Modifier.padding(top = 40.dp),
                )
                filter == "all" -> {
                    val r = results
                    if (r == null) {
                        LoadingState(message = "Searching for \"$submitted\".", modifier = Modifier.padding(top = 40.dp))
                    } else if (r.top.isEmpty() && r.songs.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty() && r.playlists.isEmpty()) {
                        EmptyState(
                            icon = SivIcons.Search,
                            title = "No results for \"$submitted\"",
                            message = "Try a different spelling or a broader artist name.",
                            modifier = Modifier.padding(top = 40.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 32.dp),
                        ) {
                            if (r.top.isNotEmpty()) {
                                item {
                                    HorizontalSection(
                                        title = "Top result",
                                        items = r.top,
                                        onItemClick = { item ->
                                            handleBrowseClick(container, nav, item, r.top, "Search")
                                        },
                                    )
                                }
                            }
                            if (r.songs.isNotEmpty()) {
                                item {
                                    SectionHeader(
                                        title = "Songs",
                                        subtitle = "${formatCount(r.songs.size)} matches",
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                                itemsIndexed(
                                    items = r.songs,
                                    key = { index, item -> "song-${item.id}:$index" },
                                ) { index, item ->
                                    val song = item.toSong()
                                    SongRow(
                                        song = song,
                                        onClick = {
                                            val queue = r.songs.map { it.toSong() }
                                            playAndOpen(container, nav, queue, index, sourceName = "Search: $submitted")
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                    )
                                }
                            }
                            if (r.albums.isNotEmpty()) {
                                item {
                                    HorizontalSection(
                                        title = "Albums",
                                        items = r.albums,
                                        onItemClick = { handleBrowseClick(container, nav, it, r.albums, "Search") },
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                            }
                            if (r.artists.isNotEmpty()) {
                                item {
                                    HorizontalSection(
                                        title = "Artists",
                                        items = r.artists,
                                        onItemClick = { handleBrowseClick(container, nav, it, r.artists, "Search") },
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                            }
                            if (r.playlists.isNotEmpty()) {
                                item {
                                    HorizontalSection(
                                        title = "Playlists",
                                        items = r.playlists,
                                        onItemClick = { handleBrowseClick(container, nav, it, r.playlists, "Search") },
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    if (filtered.isEmpty()) {
                        EmptyState(
                            icon = SivIcons.Search,
                            title = "No ${SEARCH_FILTERS.firstOrNull { it.first == filter }?.second?.lowercase() ?: "matches"} for \"$submitted\"",
                            message = "Try the All tab for every result type.",
                            modifier = Modifier.padding(top = 40.dp),
                        )
                    } else {
                        val songs = filtered.filter { it.kind == BrowseKind.SONG }
                        val cards = filtered.filter { it.kind != BrowseKind.SONG }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 32.dp),
                        ) {
                            if (songs.isNotEmpty()) {
                                itemsIndexed(songs, key = { index, item -> "fs-${item.id}:$index" }) { index, item ->
                                    SongRow(
                                        song = item.toSong(),
                                        onClick = {
                                            val queue = songs.map { it.toSong() }
                                            playAndOpen(container, nav, queue, index, sourceName = "Search: $submitted")
                                        },
                                        onMore = {
                                            scope.launch {
                                                snackbar.showSnackbar("Open the player to add ${item.title} to a playlist.")
                                            }
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                    )
                                }
                            }
                            if (cards.isNotEmpty()) {
                                itemsIndexed(
                                    items = cards.chunked(2),
                                    key = { index, pair -> "fg-$index-${pair.joinToString { it.id }}" },
                                ) { _, pair ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        pair.forEach { item ->
                                            MediaCard(
                                                item = item,
                                                onClick = {
                                                    handleBrowseClick(container, nav, item, filtered, "Search")
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchItemRow(item: BrowseItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
    ) {
        com.sivmusic.android.ui.components.ActionRow(
            icon = when (item.kind) {
                BrowseKind.ALBUM -> SivIcons.Library
                BrowseKind.ARTIST -> SivIcons.Users
                BrowseKind.PLAYLIST -> SivIcons.PlaylistAdd
                BrowseKind.SONG -> SivIcons.Note
            },
            title = item.title,
            subtitle = item.subtitle,
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
