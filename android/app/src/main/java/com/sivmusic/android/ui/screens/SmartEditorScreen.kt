package com.sivmusic.android.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.smart.SmartCondition
import com.sivmusic.android.data.smart.SmartRules
import com.sivmusic.android.ui.components.ChipRow
import com.sivmusic.android.ui.components.ErrorState
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LoadingState
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.LocalSnackbarScope
import com.sivmusic.android.ui.components.ProgressLine
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivButton
import com.sivmusic.android.ui.components.SivButtonStyle
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivChip
import com.sivmusic.android.ui.components.SivConfirmDialog
import com.sivmusic.android.ui.components.SivSegmented
import com.sivmusic.android.ui.components.SivSlider
import com.sivmusic.android.ui.components.SivTextField
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SongActionsSheet
import com.sivmusic.android.ui.components.SongRow
import com.sivmusic.android.ui.components.SwitchRow
import com.sivmusic.android.ui.icons.SivIcons
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val NAME_MAX_LENGTH = 60
private const val VALUE_MAX_LENGTH = 80
private const val MAX_CONDITIONS = 12
private const val LIMIT_MIN = 1
private const val LIMIT_MAX = 1000
private const val PREVIEW_LIMIT = 20

private val ICON_KEYS = listOf("clock", "fire", "sparkles", "bolt", "wave", "check", "download", "shuffle")
private val TEXT_OPS = listOf("contains", "not_contains", "eq", "not_eq")
private val NUMBER_OPS = listOf("eq", "not_eq", "gt", "gte", "lt", "lte", "between")
private val BOOL_OPS = listOf("is_true", "is_false")

@Composable
fun SmartEditorScreen(editId: Long) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val snackbarScope = LocalSnackbarScope.current
    val repository = container.repository
    val libraryVersion by repository.libraryVersion.collectAsStateWithLifecycle()
    val playerState by container.controller.state.collectAsStateWithLifecycle()

    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf("sparkles") }
    var matchAll by remember { mutableStateOf(true) }
    var conditions by remember { mutableStateOf<List<SmartCondition>>(listOf(SmartCondition("title", "contains", ""))) }
    var sort by remember { mutableStateOf("added") }
    var descending by remember { mutableStateOf(true) }
    var limit by remember { mutableIntStateOf(100) }
    var loaded by remember { mutableStateOf(editId < 0L) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<List<Song>?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var previewTick by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var showDelete by remember { mutableStateOf(false) }
    var sheetSong by remember { mutableStateOf<Song?>(null) }

    LaunchedEffect(editId) {
        if (editId < 0L) return@LaunchedEffect
        try {
            val playlist = repository.smartPlaylists().firstOrNull { it.id == editId }
            if (playlist == null) {
                loadError = "This smart mix no longer exists."
            } else {
                val saved = SmartRules.fromJson(playlist.rulesJson)
                name = playlist.name
                icon = playlist.icon
                matchAll = saved.matchAll
                conditions = saved.conditions.ifEmpty { listOf(SmartCondition("title", "contains", "")) }
                sort = saved.sort
                descending = saved.descending
                limit = saved.limit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            loadError = t.message ?: "Could not load this smart mix."
        } finally {
            loaded = true
        }
    }

    val rules = remember(matchAll, conditions, sort, descending, limit) {
        SmartRules(
            matchAll = matchAll,
            conditions = conditions,
            sort = sort,
            descending = descending,
            limit = limit.coerceIn(LIMIT_MIN, LIMIT_MAX),
        )
    }

    LaunchedEffect(rules, loaded, libraryVersion, previewTick) {
        if (!loaded || loadError != null) return@LaunchedEffect
        previewLoading = true
        previewError = null
        try {
            delay(250L)
            preview = repository.smartMix(rules.copy(limit = PREVIEW_LIMIT))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            previewError = t.message ?: "Could not test these rules."
        } finally {
            previewLoading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = if (editId >= 0L) "Edit smart mix" else "New smart mix",
            onBack = { nav.back() },
            actions = {
                if (editId >= 0L && loaded && loadError == null) {
                    IconAction(
                        icon = SivIcons.Delete,
                        contentDescription = "Delete smart mix",
                        onClick = { showDelete = true },
                    )
                }
            },
        )

        when {
            !loaded -> LoadingState(
                message = "Loading smart mix…",
                modifier = Modifier.padding(top = 48.dp),
            )

            loadError != null -> ErrorState(
                message = loadError ?: "Could not load this smart mix.",
                onRetry = { nav.back() },
                modifier = Modifier.padding(top = 48.dp),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                item(key = "name") {
                    SivTextField(
                        value = name,
                        onValueChange = { name = it.take(NAME_MAX_LENGTH) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        label = "Name",
                        placeholder = "Late night favourites",
                        enabled = !saving,
                    )
                }

                item(key = "icon") {
                    FieldLabel("Icon")
                    ChipRow {
                        ICON_KEYS.forEach { key ->
                            SivChip(
                                label = smartMixLabel(key),
                                selected = icon == key,
                                onClick = { icon = key },
                                leadingIcon = smartMixIcon(key),
                                enabled = !saving,
                            )
                        }
                    }
                }

                item(key = "match") {
                    FieldLabel("Match")
                    SivSegmented(
                        options = listOf("All conditions", "Any condition"),
                        selectedIndex = if (matchAll) 0 else 1,
                        onSelect = { matchAll = it == 0 },
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }

                if (conditions.isEmpty()) {
                    item(key = "no-conditions") {
                        Text(
                            text = "No conditions yet. Every saved song is included.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }

                itemsIndexed(
                    items = conditions,
                    key = { index, _ -> "cond-$index" },
                ) { index, condition ->
                    ConditionCard(
                        index = index,
                        condition = condition,
                        enabled = !saving,
                        onFieldChange = { newField ->
                            conditions = updateCondition(conditions, index) { current ->
                                current.copy(
                                    field = newField,
                                    op = opsFor(newField).first(),
                                    value = if (fieldIsBool(newField)) "" else current.value,
                                )
                            }
                        },
                        onOpChange = { newOp ->
                            conditions = updateCondition(conditions, index) { current ->
                                current.copy(
                                    op = newOp,
                                    value = if (isBoolOp(newOp)) "" else current.value,
                                )
                            }
                        },
                        onValueChange = { newValue ->
                            conditions = updateCondition(conditions, index) { current ->
                                current.copy(value = newValue.take(VALUE_MAX_LENGTH))
                            }
                        },
                        onRemove = {
                            conditions = conditions.filterIndexed { i, _ -> i != index }
                        },
                    )
                }

                item(key = "add-condition") {
                    SivButton(
                        text = "Add condition",
                        onClick = { conditions = conditions + SmartCondition("title", "contains", "") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        icon = SivIcons.Plus,
                        style = SivButtonStyle.SECONDARY,
                        enabled = conditions.size < MAX_CONDITIONS,
                    )
                }

                item(key = "sort") {
                    FieldLabel("Sort by")
                    ChipRow {
                        SmartRules.SORTS.forEach { key ->
                            SivChip(
                                label = sortLabel(key),
                                selected = sort == key,
                                onClick = { sort = key },
                                enabled = !saving,
                            )
                        }
                    }
                }

                item(key = "descending") {
                    SwitchRow(
                        title = "Descending order",
                        checked = descending,
                        onCheckedChange = { descending = it },
                        subtitle = "Highest or latest first",
                        modifier = Modifier.padding(horizontal = 4.dp),
                        enabled = !saving,
                    )
                }

                item(key = "limit") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Limit",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (limit == 1) "1 track" else "$limit tracks",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SivSlider(
                        value = limit.toFloat(),
                        onValueChange = { limit = it.roundToInt().coerceIn(LIMIT_MIN, LIMIT_MAX) },
                        modifier = Modifier.padding(horizontal = 20.dp),
                        enabled = !saving,
                        valueRange = LIMIT_MIN.toFloat()..LIMIT_MAX.toFloat(),
                    )
                }

                val errorText = saveError
                if (errorText != null) {
                    item(key = "save-error") {
                        ErrorBanner(
                            message = errorText,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                            onDismiss = { saveError = null },
                        )
                    }
                }

                item(key = "save") {
                    SivButton(
                        text = "Save smart mix",
                        onClick = {
                            if (!saving) {
                                saving = true
                                saveError = null
                                scope.launch {
                                    try {
                                        repository.saveSmartPlaylist(
                                            id = editId.takeIf { it >= 0L },
                                            name = name.trim(),
                                            icon = icon,
                                            rules = rules,
                                        )
                                        snackbarScope.launch {
                                            snackbar.showSnackbar(if (editId >= 0L) "Smart mix updated" else "Smart mix saved")
                                        }
                                        nav.back()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (t: Throwable) {
                                        saveError = t.message ?: "Could not save this smart mix."
                                    } finally {
                                        saving = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        icon = SivIcons.Check,
                        enabled = loaded && loadError == null && !saving && name.isNotBlank(),
                    )
                }

                item(key = "preview") {
                    PreviewSection(
                        preview = preview,
                        previewLoading = previewLoading,
                        previewError = previewError,
                        limit = rules.limit,
                        currentVideoId = playerState.current?.videoId,
                        isPlaying = playerState.isPlaying,
                        onRetry = { previewTick += 1 },
                        onPlay = { songs, index ->
                            playAndOpen(container, nav, songs, index, sourceName = "Smart mix")
                        },
                        onMore = { song -> sheetSong = song },
                    )
                }
            }
        }
    }

    val activeSong = sheetSong
    if (activeSong != null) {
        SongActionsSheet(
            song = activeSong,
            onDismiss = { sheetSong = null },
            onPlayNext = {
                container.controller.playNext(activeSong)
                sheetSong = null
            },
            onAddToQueue = {
                container.controller.addToQueue(activeSong)
                sheetSong = null
            },
        )
    }

    if (showDelete) {
        SivConfirmDialog(
            title = "Delete smart mix?",
            message = "\"$name\" will be removed. Your saved songs are kept.",
            confirmLabel = "Delete",
            onConfirm = {
                showDelete = false
                scope.launch {
                    try {
                        repository.deleteSmartPlaylist(editId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                    nav.back()
                }
            },
            onDismiss = { showDelete = false },
            destructive = true,
        )
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun ConditionCard(
    index: Int,
    condition: SmartCondition,
    enabled: Boolean,
    onFieldChange: (String) -> Unit,
    onOpChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val booleanField = fieldIsBool(condition.field)
    val numericField = isNumericField(condition.field)
    SivCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        contentPadding = PaddingValues(vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Condition ${index + 1}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconAction(
                icon = SivIcons.Close,
                contentDescription = "Remove condition ${index + 1}",
                onClick = onRemove,
                enabled = enabled,
            )
        }
        ChipRow {
            SmartRules.FIELDS.forEach { field ->
                SivChip(
                    label = fieldLabel(field),
                    selected = condition.field == field,
                    onClick = { if (condition.field != field) onFieldChange(field) },
                    enabled = enabled,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        ChipRow {
            opsFor(condition.field).forEach { op ->
                SivChip(
                    label = opLabel(op),
                    selected = condition.op == op,
                    onClick = { if (condition.op != op) onOpChange(op) },
                    enabled = enabled,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (booleanField) {
            Text(
                text = "No value needed for this rule.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        } else {
            SivTextField(
                value = condition.value,
                onValueChange = { onValueChange(it.take(VALUE_MAX_LENGTH)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                label = "Value",
                placeholder = valueHint(condition.field, condition.op),
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (numericField && condition.op != "between") {
                        KeyboardType.Number
                    } else {
                        KeyboardType.Text
                    },
                ),
            )
        }
    }
}

@Composable
private fun PreviewSection(
    preview: List<Song>?,
    previewLoading: Boolean,
    previewError: String?,
    limit: Int,
    currentVideoId: String?,
    isPlaying: Boolean,
    onRetry: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onMore: (Song) -> Unit,
) {
    SectionHeader(
        title = "Preview",
        subtitle = if (preview != null) "${preview.size} of $limit tracks" else null,
    )
    when {
        previewLoading -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            ProgressLine(progress = null)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Testing rules…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        previewError != null -> ErrorState(
            message = previewError,
            onRetry = onRetry,
        )

        preview.isNullOrEmpty() -> Text(
            text = "No saved songs match these rules yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )

        else -> {
            val songs = preview.orEmpty()
            songs.forEachIndexed { index, song ->
                SongRow(
                    song = song,
                    isCurrent = currentVideoId == song.videoId,
                    isPlaying = isPlaying,
                    onClick = { onPlay(songs, index) },
                    onMore = { onMore(song) },
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

private fun updateCondition(
    conditions: List<SmartCondition>,
    index: Int,
    transform: (SmartCondition) -> SmartCondition,
): List<SmartCondition> = conditions.mapIndexed { i, condition ->
    if (i == index) transform(condition) else condition
}

private fun fieldIsBool(field: String): Boolean = field == "explicit" || field == "downloaded"

private fun isNumericField(field: String): Boolean = when (field) {
    "year", "duration", "plays", "last_played" -> true
    else -> false
}

private fun isBoolOp(op: String): Boolean = op == "is_true" || op == "is_false"

private fun opsFor(field: String): List<String> = when {
    fieldIsBool(field) -> BOOL_OPS
    isNumericField(field) -> NUMBER_OPS
    else -> TEXT_OPS
}

private fun fieldLabel(field: String): String = when (field) {
    "title" -> "Title"
    "artist" -> "Artist"
    "album" -> "Album"
    "year" -> "Year"
    "duration" -> "Duration (s)"
    "plays" -> "Play count"
    "last_played" -> "Days since last play"
    "explicit" -> "Explicit"
    "downloaded" -> "Downloaded"
    else -> field.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun opLabel(op: String): String = when (op) {
    "contains" -> "contains"
    "not_contains" -> "doesn't contain"
    "eq" -> "equals"
    "not_eq" -> "not equal"
    "gt" -> "greater than"
    "gte" -> "at least"
    "lt" -> "less than"
    "lte" -> "at most"
    "is_true" -> "is on"
    "is_false" -> "is off"
    "between" -> "between"
    else -> op.replace('_', ' ')
}

private fun sortLabel(key: String): String = when (key) {
    "added" -> "Date added"
    "title" -> "Title"
    "artist" -> "Artist"
    "album" -> "Album"
    "year" -> "Year"
    "duration" -> "Duration"
    "plays" -> "Play count"
    "last_played" -> "Last played"
    "shuffle" -> "Random"
    else -> key.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun valueHint(field: String, op: String): String = when {
    op == "between" -> "min, max"
    field == "year" -> "e.g. 1998"
    field == "duration" -> "seconds, e.g. 180"
    field == "plays" -> "e.g. 5"
    field == "last_played" -> "Days since last play"
    else -> "Text to match"
}
