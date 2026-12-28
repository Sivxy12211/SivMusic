package com.sivmusic.android.ui.screens

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.repository.ImportOutcome
import com.sivmusic.android.data.repository.MusicRepository
import com.sivmusic.android.ui.components.ActionRow
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.LocalSnackbarScope
import com.sivmusic.android.ui.components.MetaPill
import com.sivmusic.android.ui.components.ProgressLine
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivDivider
import com.sivmusic.android.ui.components.SivTextField
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.icons.SivIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val MAX_IMPORT_INPUT_CHARS = 50_000
private const val PREVIEW_ROW_LIMIT = 5
private const val ERROR_ROW_LIMIT = 10

@Composable
fun ImportScreen() {
    val container = LocalContainer.current
    val repository = container.repository
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val snackbarScope = LocalSnackbarScope.current
    val context = LocalContext.current

    var input by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<ImportOutcome?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val plan = remember(input) { repository.parseImport(input) }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(title = "Import", onBack = { nav.back() })

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "input") {
                SivTextField(
                    value = input,
                    onValueChange = { input = it.take(MAX_IMPORT_INPUT_CHARS) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    label = "Links or track list",
                    placeholder = "Playlist links, video links, M3U or CSV",
                    enabled = !running,
                    singleLine = false,
                    minLines = 6,
                    maxLines = 12,
                    trailingIcon = {
                        IconAction(
                            icon = SivIcons.Close,
                            contentDescription = "Clear import text",
                            onClick = { input = "" },
                            enabled = !running && input.isNotEmpty(),
                        )
                    },
                )
            }

            item(key = "paste") {
                SivButton(
                    text = "Paste from clipboard",
                    onClick = {
                        val pasted = runCatching {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.primaryClip
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                        }.getOrNull()
                        if (pasted.isNullOrBlank()) {
                            snackbarScope.launch { snackbar.showSnackbar("Nothing to paste") }
                        } else {
                            input = pasted.take(MAX_IMPORT_INPUT_CHARS)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    style = SivButtonStyle.SECONDARY,
                    enabled = !running,
                )
            }

            item(key = "preview") {
                ImportPreviewCard(
                    blank = input.isBlank(),
                    plan = plan,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                )
            }

            item(key = "import") {
                SivButton(
                    text = if (running) "Importing…" else "Import",
                    onClick = {
                        if (!running) {
                            scope.launch {
                                running = true
                                error = null
                                outcome = null
                                try {
                                    outcome = repository.runImport(plan)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    error = t.message ?: "Import failed."
                                } finally {
                                    running = false
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    icon = SivIcons.Import,
                    enabled = !running && !plan.isEmpty,
                )
            }

            if (running) {
                item(key = "running") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ProgressLine(progress = null)
                        Text(
                            text = "Resolving links and saving to your library…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            error?.let { message ->
                item(key = "error") {
                    ErrorBanner(
                        message = message,
                        modifier = Modifier.padding(horizontal = 20.dp),
                        onDismiss = { error = null },
                    )
                }
            }

            outcome?.let { result ->
                item(key = "outcome") {
                    ImportOutcomeCard(
                        outcome = result,
                        onOpenPlaylist = { id -> nav.openLocalPlaylist(id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportPreviewCard(
    blank: Boolean,
    plan: com.sivmusic.android.data.imports.ImportPlan,
    modifier: Modifier = Modifier,
) {
    SivCard(modifier = modifier) {
        Text(
            text = "Preview",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        when {
            blank -> Text(
                text = "Paste YouTube or YouTube Music playlist links, video links, an M3U playlist or a CSV track list. Up to ${MusicRepository.MAX_IMPORT_SONGS} tracks are imported at a time.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            plan.isEmpty -> Text(
                text = "No links or tracks recognised yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            else -> {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (plan.playlistIds.isNotEmpty()) {
                        MetaPill("${plan.playlistIds.size} playlist${if (plan.playlistIds.size == 1) "" else "s"}")
                    }
                    if (plan.videoIds.isNotEmpty()) {
                        MetaPill("${plan.videoIds.size} video${if (plan.videoIds.size == 1) "" else "s"}")
                    }
                    if (plan.textRows.isNotEmpty()) {
                        MetaPill("${plan.textRows.size} text row${if (plan.textRows.size == 1) "" else "s"}")
                    }
                }

                val previews = buildList {
                    plan.playlistIds.forEach { add("Playlist · $it") }
                    plan.videoIds.forEach { add("Video · $it") }
                    plan.textRows.forEach { row ->
                        val artist = row.artist?.trim().orEmpty()
                        add(if (artist.isEmpty()) row.title else "${row.title} · $artist")
                    }
                }

                Spacer(Modifier.height(10.dp))
                previews.take(PREVIEW_ROW_LIMIT).forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (previews.size > PREVIEW_ROW_LIMIT) {
                    Text(
                        text = "and ${previews.size - PREVIEW_ROW_LIMIT} more",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                if (plan.totalHint > MusicRepository.MAX_IMPORT_SONGS) {
                    Text(
                        text = "Only the first ${MusicRepository.MAX_IMPORT_SONGS} tracks are imported.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportOutcomeCard(
    outcome: ImportOutcome,
    onOpenPlaylist: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    SivCard(modifier = modifier) {
        Text(
            text = "Import complete",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetaPill("${outcome.playlists.size} playlist${if (outcome.playlists.size == 1) "" else "s"} created")
            MetaPill("${outcome.addedToLibrary} song${if (outcome.addedToLibrary == 1) "" else "s"} added")
            MetaPill("${outcome.skipped} skipped")
        }

        if (outcome.playlists.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            SivDivider()
            outcome.playlists.forEach { playlist ->
                ActionRow(
                    icon = SivIcons.Queue,
                    title = playlist.title,
                    subtitle = "${playlist.songs.size} songs",
                    onClick = { onOpenPlaylist(playlist.id) },
                )
            }
        }

        if (outcome.errors.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Issues",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            outcome.errors.take(ERROR_ROW_LIMIT).forEach { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            val more = outcome.errors.size - ERROR_ROW_LIMIT
            if (more > 0) {
                Text(
                    text = "and $more more issue${if (more == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = "Signed out: playlists are saved to this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
