package com.sivmusic.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.EmptyState
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.MediaCard
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.icons.SivIcons

@Composable
fun MoodScreen(title: String, params: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val repository = container.repository

    var items by remember { mutableStateOf<List<BrowseItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    val rows = remember(items) { items.chunked(2) }

    LaunchedEffect(title, params, reloadTick) {
        loading = true
        error = null
        val result = if (params.startsWith("browse:")) {
            repository.moodShelves(params.removePrefix("browse:"), null)
        } else {
            repository.moodCategory(params)
        }
        when (result) {
            is Load.Ok -> items = result.value
            is Load.Err -> error = result.message
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = title.ifBlank { "Mood" },
            onBack = { nav.back() },
        )

        when {
            loading -> LoadingState(
                message = "Loading picks.",
                modifier = Modifier.padding(top = 64.dp),
            )
            error != null -> ErrorState(
                message = error ?: "Could not load this mood.",
                onRetry = { reloadTick += 1 },
                modifier = Modifier.padding(top = 64.dp),
            )
            items.isEmpty() -> EmptyState(
                icon = SivIcons.Sparkles,
                title = "Nothing here yet",
                message = "No picks were returned for this mood.",
                actionLabel = "Try again",
                onAction = { reloadTick += 1 },
                modifier = Modifier.padding(top = 64.dp),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Spacer(Modifier.height(0.dp)) }
                itemsIndexed(
                    items = rows,
                    key = { index, row ->
                        "row-$index-" + row.joinToString("|") { "${it.kind}:${it.id}" }
                    },
                ) { _, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEach { item ->
                            MediaCard(
                                item = item,
                                onClick = {
                                    handleBrowseClick(container, nav, item, items, title.ifBlank { "Mood" })
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (row.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
