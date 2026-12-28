package com.sivmusic.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sivmusic.android.data.settings.AppSettings
import com.sivmusic.android.ui.components.ChipRow
import com.sivmusic.android.ui.components.IconAction
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.SivCard
import com.sivmusic.android.ui.components.SivChip
import com.sivmusic.android.ui.components.SivSlider
import com.sivmusic.android.ui.components.SivTopBar
import com.sivmusic.android.ui.components.SwitchRow
import com.sivmusic.android.ui.icons.SivIcons
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun EqualizerScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val settingsStore = container.settings
    val settings by settingsStore.state.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        SivTopBar(
            title = "Equalizer",
            onBack = { nav.back() },
            actions = {
                IconAction(
                    icon = SivIcons.Replay,
                    contentDescription = "Reset equalizer",
                    onClick = {
                        settingsStore.setEqPreset("flat")
                        scope.launch { snackbar.showSnackbar("Equalizer reset") }
                    },
                )
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            SwitchRow(
                title = "Enable equalizer",
                subtitle = "Apply a 10-band graphic EQ to every track",
                checked = settings.eqEnabled,
                onCheckedChange = settingsStore::setEqEnabled,
                modifier = Modifier.padding(horizontal = 12.dp),
            )

            if (!settings.eqEnabled) {
                SivCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "The equalizer is off. Turn it on to shape the sound of every track.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                text = "Preset",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
            )
            ChipRow {
                AppSettings.EQ_PRESETS.keys.forEach { key ->
                    SivChip(
                        label = key.replaceFirstChar { it.uppercase() },
                        selected = settings.eqPreset == key,
                        onClick = { settingsStore.setEqPreset(key) },
                        enabled = settings.eqEnabled,
                    )
                }
                if (settings.eqPreset == "custom") {
                    SivChip(
                        label = "Custom",
                        selected = true,
                        onClick = {},
                        enabled = false,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            SivCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp,
                    end = 12.dp,
                    top = 8.dp,
                    bottom = 8.dp,
                ),
            ) {
                AppSettings.EQ_BAND_LABELS.forEachIndexed { index, label ->
                    val gain = settings.eqBands.getOrElse(index) { 0f }
                    var draft by remember(index) { mutableStateOf<Float?>(null) }
                    LaunchedEffect(gain) { draft = null }
                    val shown = draft ?: gain
                    val gainText = String.format(Locale.US, "%+.1f dB", shown)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "$label Hz",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.widthIn(min = 64.dp),
                        )
                        SivSlider(
                            value = shown,
                            onValueChange = { draft = it },
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "${label} Hz band gain" },
                            enabled = settings.eqEnabled,
                            valueRange = -12f..12f,
                            steps = 23,
                            onValueChangeFinished = {
                                draft?.let { settingsStore.setEqBand(index, it) }
                                draft = null
                            },
                        )
                        Text(
                            text = gainText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.widthIn(min = 68.dp),
                        )
                    }
                }
            }

            Text(
                text = "Gains range from -12 dB to +12 dB. Editing any band switches the preset to Custom; reset returns all bands to flat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}
