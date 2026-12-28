package com.sivmusic.android.ui.screens

import android.os.Build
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sivmusic.android.BuildConfig
import com.sivmusic.android.data.model.SmartPlaylist
import com.sivmusic.android.data.smart.SmartRules
import com.sivmusic.android.ui.components.ActionRow
import com.sivmusic.android.ui.components.ChipRow
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.LocalSnackbarScope
import com.sivmusic.android.ui.components.SectionHeader
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivChip
import com.sivmusic.android.ui.components.SivConfirmDialog
import com.sivmusic.android.ui.components.SivDivider
import com.sivmusic.android.ui.components.SivSegmented
import com.sivmusic.android.ui.components.SivSlider
import com.sivmusic.android.ui.components.SivTextField
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SwitchRow
import com.sivmusic.android.ui.icons.SivIcons
import com.sivmusic.android.ui.theme.AccentPreset
import com.sivmusic.android.ui.theme.ThemeMode
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val settingsStore = container.settings
    val repository = container.repository
    val snackbar = LocalSnackbar.current
    val snackbarScope = LocalSnackbarScope.current
    val scope = rememberCoroutineScope()
    val settings by settingsStore.state.collectAsStateWithLifecycle()
    val libraryVersion by repository.libraryVersion.collectAsStateWithLifecycle()

    var savedPlaylists by remember { mutableStateOf<List<SmartPlaylist>>(emptyList()) }
    var savedTick by remember { mutableIntStateOf(0) }
    var pendingDelete by remember { mutableStateOf<SmartPlaylist?>(null) }

    LaunchedEffect(libraryVersion, savedTick) {
        savedPlaylists = try {
            repository.smartPlaylists()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Settings",
            onBack = { nav.back() },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            item(key = "appearance-header") {
                SectionHeader(title = "Appearance")
            }
            item(key = "appearance-theme") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(8.dp))
                    SivSegmented(
                        options = ThemeMode.entries.map { it.label },
                        selectedIndex = settings.themeMode.ordinal,
                        onSelect = { index -> settingsStore.setThemeMode(ThemeMode.entries[index]) },
                    )
                }
            }
            item(key = "appearance-accent") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                ) {
                    Text(
                        text = "Accent",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    ChipRow {
                        AccentPreset.entries.forEach { preset ->
                            SivChip(
                                label = preset.label,
                                selected = settings.accent == preset,
                                onClick = { settingsStore.setAccent(preset) },
                            )
                        }
                    }
                }
            }
            item(key = "appearance-switches") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    SwitchRow(
                        title = "Dynamic color",
                        checked = settings.dynamicColor,
                        onCheckedChange = { settingsStore.setDynamicColor(it) },
                        subtitle = "Use wallpaper colors on Android 12 and newer",
                        enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                    )
                    SivDivider()
                    SwitchRow(
                        title = "Reduce motion",
                        checked = settings.reducedMotion,
                        onCheckedChange = { settingsStore.setReducedMotion(it) },
                        subtitle = "Shorten or skip screen transitions",
                    )
                }
            }

            item(key = "playback-header") {
                SectionHeader(title = "Playback")
            }
            item(key = "playback-switches") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    SwitchRow(
                        title = "Low quality streams",
                        checked = settings.lowQuality,
                        onCheckedChange = { settingsStore.setLowQuality(it) },
                        subtitle = "Use less data when streaming",
                    )
                    SivDivider()
                    SwitchRow(
                        title = "Autoplay",
                        checked = settings.autoplay,
                        onCheckedChange = { settingsStore.setAutoplay(it) },
                        subtitle = "Keep playing similar songs when the queue ends",
                    )
                    SivDivider()
                    SwitchRow(
                        title = "Gapless playback",
                        checked = settings.gapless,
                        onCheckedChange = { settingsStore.setGapless(it) },
                        subtitle = "Saved preference; not applied by the player in this build",
                    )
                    SivDivider()
                    SwitchRow(
                        title = "Normalize loudness",
                        checked = settings.normalizeLoudness,
                        onCheckedChange = { settingsStore.setNormalizeLoudness(it) },
                        subtitle = "Even out volume between tracks",
                    )
                }
            }
            item(key = "playback-sliders") {
                var crossfadeDraft by remember(settings.crossfadeMs) {
                    mutableFloatStateOf(settings.crossfadeMs.toFloat())
                }
                var skipDraft by remember(settings.skipThresholdSeconds) {
                    mutableFloatStateOf(settings.skipThresholdSeconds.toFloat())
                }
                val crossfadeSeconds = (crossfadeDraft / 1000f).roundToInt()
                val crossfadeLabel = if (crossfadeSeconds <= 0) "Off" else "$crossfadeSeconds s"
                val skipSeconds = skipDraft.roundToInt()
                val skipLabel = if (skipSeconds <= 0) "Immediately" else "$skipSeconds s"
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    SettingsSliderRow(
                        label = "Crossfade",
                        valueText = crossfadeLabel,
                        value = crossfadeDraft,
                        onValueChange = { crossfadeDraft = it },
                        valueRange = 0f..12000f,
                        steps = 11,
                        onCommit = { settingsStore.setCrossfadeMs(crossfadeDraft.roundToInt()) },
                        supportingText = "Saved preference; crossfade is not applied by the player in this build.",
                    )
                    SivDivider()
                    SettingsSliderRow(
                        label = "History threshold",
                        valueText = skipLabel,
                        value = skipDraft,
                        onValueChange = { skipDraft = it },
                        valueRange = 0f..300f,
                        steps = 29,
                        onCommit = { settingsStore.setSkipThresholdSeconds(skipDraft.roundToInt()) },
                        supportingText = "Minimum time a song must play before it counts as a listen",
                    )
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Equalizer,
                        title = "Equalizer",
                        subtitle = if (settings.eqEnabled) "On · ${settings.eqPreset}" else "Off",
                        onClick = { nav.openEqualizer() },
                    )
                }
            }

            item(key = "library-header") {
                SectionHeader(title = "Library & downloads")
            }
            item(key = "library-switches") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    SwitchRow(
                        title = "Save listening history",
                        checked = settings.saveHistory,
                        onCheckedChange = { settingsStore.setSaveHistory(it) },
                        subtitle = "Record plays for history, stats and Wrapped",
                    )
                    SivDivider()
                    SwitchRow(
                        title = "Hide videos",
                        checked = settings.hideVideos,
                        onCheckedChange = { settingsStore.setHideVideos(it) },
                        subtitle = "Saved preference; not applied in this build",
                    )
                    SivDivider()
                    SwitchRow(
                        title = "High-quality downloads",
                        checked = settings.downloadHighQuality,
                        onCheckedChange = { settingsStore.setDownloadHighQuality(it) },
                        subtitle = "Use the best available audio when downloading",
                    )
                    SivDivider()
                    SwitchRow(
                        title = "Download over Wi-Fi only",
                        checked = settings.wifiOnlyDownloads,
                        onCheckedChange = { settingsStore.setWifiOnlyDownloads(it) },
                    )
                }
            }

            item(key = "data-header") {
                SectionHeader(title = "Your data")
            }
            item(key = "data-rows") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    ActionRow(
                        icon = SivIcons.Clock,
                        title = "Listening history",
                        onClick = { nav.openHistory() },
                    )
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Download,
                        title = "Downloads",
                        onClick = { nav.openDownloads() },
                    )
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Folder,
                        title = "Local files",
                        onClick = { nav.openLocal() },
                    )
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Import,
                        title = "Import playlists",
                        onClick = { nav.openImport() },
                    )
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Chart,
                        title = "Listening stats",
                        onClick = { nav.openStats() },
                    )
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Sparkles,
                        title = "Wrapped",
                        onClick = { nav.openWrapped() },
                    )
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Live,
                        title = "Listen Together",
                        onClick = { nav.openListenTogether() },
                    )
                }
            }

            item(key = "smart-header") {
                SectionHeader(title = "Smart mixes")
            }
            item(key = "smart-presets") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    val presets = repository.presets()
                    presets.forEachIndexed { index, preset ->
                        if (index > 0) SivDivider()
                        ActionRow(
                            icon = smartMixIcon(preset.icon),
                            title = preset.name,
                            subtitle = preset.description,
                            onClick = { nav.openSmart(preset.key) },
                        )
                    }
                    SivDivider()
                    ActionRow(
                        icon = SivIcons.Plus,
                        title = "New smart mix",
                        subtitle = "Build your own rules",
                        onClick = { nav.openSmartEditor() },
                    )
                }
            }
            if (savedPlaylists.isNotEmpty()) {
                item(key = "smart-saved-header") {
                    Text(
                        text = "Saved smart mixes",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp),
                    )
                }
                item(key = "smart-saved") {
                    SivCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        savedPlaylists.forEachIndexed { index, playlist ->
                            if (index > 0) SivDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ActionRow(
                                    icon = SivIcons.Queue,
                                    title = playlist.name,
                                    subtitle = SmartRules.fromJson(playlist.rulesJson).let { rules ->
                                        "${rules.conditions.size} condition(s) · ${rules.sort}"
                                    },
                                    onClick = { nav.openSmartEditor(playlist.id) },
                                    modifier = Modifier.weight(1f),
                                )
                                IconAction(
                                    icon = SivIcons.Delete,
                                    contentDescription = "Delete ${playlist.name}",
                                    onClick = { pendingDelete = playlist },
                                    modifier = Modifier.padding(end = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "listen-header") {
                SectionHeader(title = "Listen Together server")
            }
            item(key = "listen-fields") {
                var urlDraft by remember(settings.listenTogetherUrl) { mutableStateOf(settings.listenTogetherUrl) }
                var nameDraft by remember(settings.listenTogetherName) { mutableStateOf(settings.listenTogetherName) }
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SivTextField(
                            value = urlDraft,
                            onValueChange = { urlDraft = it.take(200) },
                            modifier = Modifier.fillMaxWidth(),
                            label = "Server address",
                            placeholder = "wss://…",
                            leadingIcon = SivIcons.Cloud,
                            trailingIcon = {
                                IconAction(
                                    icon = SivIcons.Check,
                                    contentDescription = "Save server address",
                                    onClick = {
                                        val trimmed = urlDraft.trim()
                                        urlDraft = trimmed
                                        settingsStore.setListenTogetherUrl(trimmed)
                                        snackbarScope.launch { snackbar.showSnackbar("Server address saved") }
                                    },
                                )
                            },
                        )
                        SivTextField(
                            value = nameDraft,
                            onValueChange = { nameDraft = it.take(32) },
                            modifier = Modifier.fillMaxWidth(),
                            label = "Display name",
                            leadingIcon = SivIcons.Edit,
                            trailingIcon = {
                                IconAction(
                                    icon = SivIcons.Check,
                                    contentDescription = "Save display name",
                                    onClick = {
                                        val trimmed = nameDraft.trim()
                                        nameDraft = trimmed
                                        settingsStore.setListenTogetherName(trimmed)
                                        snackbarScope.launch { snackbar.showSnackbar("Display name saved") }
                                    },
                                )
                            },
                        )
                    }
                }
            }

            item(key = "about-header") {
                SectionHeader(title = "About")
            }
            item(key = "about-card") {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "SivMusic",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Version ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = "Signed out: no YouTube account is connected on Android.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    Text(
                        text = "No mini player: playback stays in the full player screen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }

    val deleting = pendingDelete
    if (deleting != null) {
        SivConfirmDialog(
            title = "Delete smart mix?",
            message = "\"${deleting.name}\" will be removed. Your saved songs are kept.",
            confirmLabel = "Delete",
            onConfirm = {
                pendingDelete = null
                scope.launch {
                    repository.deleteSmartPlaylist(deleting.id)
                    savedTick += 1
                }
            },
            onDismiss = { pendingDelete = null },
            destructive = true,
        )
    }
}

@Composable
private fun SettingsSliderRow(
    label: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onCommit: () -> Unit,
    supportingText: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        SivSlider(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onCommit,
        )
        Text(
            text = supportingText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
