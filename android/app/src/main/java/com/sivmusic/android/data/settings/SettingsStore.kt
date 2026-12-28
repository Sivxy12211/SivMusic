package com.sivmusic.android.data.settings

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.sivmusic.android.ui.theme.AccentPreset
import com.sivmusic.android.ui.theme.ThemeMode

/** All user-tunable playback, appearance and library preferences. */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accent: AccentPreset = AccentPreset.AURORA,
    val dynamicColor: Boolean = false,
    val reducedMotion: Boolean = false,
    val lowQuality: Boolean = false,
    val downloadHighQuality: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    val gapless: Boolean = true,
    val normalizeLoudness: Boolean = false,
    val crossfadeMs: Int = 0,
    val autoplay: Boolean = true,
    val saveHistory: Boolean = true,
    val hideVideos: Boolean = false,
    val skipThresholdSeconds: Int = 30,
    val eqEnabled: Boolean = false,
    val eqPreset: String = "flat",
    val eqBands: List<Float> = List(10) { 0f },
    val listenTogetherUrl: String = "wss://sync.sivmusic.app/ws",
    val listenTogetherName: String = "Android",
) {
    companion object {
        val EQ_BAND_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
        val EQ_PRESETS: Map<String, List<Float>> = linkedMapOf(
            "flat" to List(10) { 0f },
            "bass" to listOf(6f, 5f, 4f, 2.5f, 1f, 0f, 0f, 0f, 0f, 0f),
            "treble" to listOf(0f, 0f, 0f, 0f, 0f, 1.5f, 3f, 4.5f, 5.5f, 6f),
            "vocal" to listOf(-1f, -1f, 0f, 1.5f, 3f, 3f, 2f, 1f, 0f, -1f),
            "rock" to listOf(4f, 3f, 2f, 0f, -1f, 0f, 1.5f, 3f, 4f, 4f),
            "pop" to listOf(-1f, 1f, 2.5f, 3f, 2f, 0f, -1f, 1f, 2f, 2.5f),
            "loudness" to listOf(5f, 4f, 2f, 0f, -1f, 0f, 1f, 3f, 4.5f, 5.5f),
            "podcast" to listOf(-2f, -1f, 1f, 2.5f, 3.5f, 3.5f, 2.5f, 1f, 0f, -1f),
        )
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("siv_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val current: AppSettings get() = _state.value

    private fun load(): AppSettings {
        val d = AppSettings()
        val presetName = prefs.getString(K_EQ_PRESET, d.eqPreset) ?: d.eqPreset
        val bandsRaw = prefs.getString(K_EQ_BANDS, null)
        val bands = bandsRaw?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 10 }
            ?: AppSettings.EQ_PRESETS[presetName]
            ?: d.eqBands
        return AppSettings(
            themeMode = enumOr(prefs.getString(K_THEME, null), d.themeMode),
            accent = enumOr(prefs.getString(K_ACCENT, null), d.accent),
            dynamicColor = prefs.getBoolean(K_DYNAMIC, d.dynamicColor),
            reducedMotion = prefs.getBoolean(K_REDUCED_MOTION, d.reducedMotion),
            lowQuality = prefs.getBoolean(K_LOW_QUALITY, d.lowQuality),
            downloadHighQuality = prefs.getBoolean(K_DL_HIGH, d.downloadHighQuality),
            wifiOnlyDownloads = prefs.getBoolean(K_WIFI_ONLY, d.wifiOnlyDownloads),
            gapless = prefs.getBoolean(K_GAPLESS, d.gapless),
            normalizeLoudness = prefs.getBoolean(K_NORMALIZE, d.normalizeLoudness),
            crossfadeMs = prefs.getInt(K_CROSSFADE, d.crossfadeMs).coerceIn(0, 12000),
            autoplay = prefs.getBoolean(K_AUTOPLAY, d.autoplay),
            saveHistory = prefs.getBoolean(K_HISTORY, d.saveHistory),
            hideVideos = prefs.getBoolean(K_HIDE_VIDEOS, d.hideVideos),
            skipThresholdSeconds = prefs.getInt(K_SKIP, d.skipThresholdSeconds).coerceIn(0, 300),
            eqEnabled = prefs.getBoolean(K_EQ_ENABLED, d.eqEnabled),
            eqPreset = presetName,
            eqBands = bands,
            listenTogetherUrl = prefs.getString(K_LT_URL, d.listenTogetherUrl) ?: d.listenTogetherUrl,
            listenTogetherName = prefs.getString(K_LT_NAME, d.listenTogetherName) ?: d.listenTogetherName,
        )
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
        if (name.isNullOrEmpty()) fallback else runCatching { enumValueOf<T>(name) }.getOrDefault(fallback)

    private fun commit(transform: (AppSettings) -> AppSettings) {
        val next = transform(_state.value)
        _state.value = next
        save(next)
    }

    private fun save(s: AppSettings) {
        prefs.edit {
            putString(K_THEME, s.themeMode.name)
            putString(K_ACCENT, s.accent.name)
            putBoolean(K_DYNAMIC, s.dynamicColor)
            putBoolean(K_REDUCED_MOTION, s.reducedMotion)
            putBoolean(K_LOW_QUALITY, s.lowQuality)
            putBoolean(K_DL_HIGH, s.downloadHighQuality)
            putBoolean(K_WIFI_ONLY, s.wifiOnlyDownloads)
            putBoolean(K_GAPLESS, s.gapless)
            putBoolean(K_NORMALIZE, s.normalizeLoudness)
            putInt(K_CROSSFADE, s.crossfadeMs)
            putBoolean(K_AUTOPLAY, s.autoplay)
            putBoolean(K_HISTORY, s.saveHistory)
            putBoolean(K_HIDE_VIDEOS, s.hideVideos)
            putInt(K_SKIP, s.skipThresholdSeconds)
            putBoolean(K_EQ_ENABLED, s.eqEnabled)
            putString(K_EQ_PRESET, s.eqPreset)
            putString(K_EQ_BANDS, s.eqBands.joinToString(",") { it.toString() })
            putString(K_LT_URL, s.listenTogetherUrl)
            putString(K_LT_NAME, s.listenTogetherName)
        }
    }

    fun setThemeMode(v: ThemeMode) = commit { it.copy(themeMode = v) }
    fun setAccent(v: AccentPreset) = commit { it.copy(accent = v) }
    fun setDynamicColor(v: Boolean) = commit { it.copy(dynamicColor = v) }
    fun setReducedMotion(v: Boolean) = commit { it.copy(reducedMotion = v) }
    fun setLowQuality(v: Boolean) = commit { it.copy(lowQuality = v) }
    fun setDownloadHighQuality(v: Boolean) = commit { it.copy(downloadHighQuality = v) }
    fun setWifiOnlyDownloads(v: Boolean) = commit { it.copy(wifiOnlyDownloads = v) }
    fun setGapless(v: Boolean) = commit { it.copy(gapless = v) }
    fun setNormalizeLoudness(v: Boolean) = commit { it.copy(normalizeLoudness = v) }
    fun setCrossfadeMs(v: Int) = commit { it.copy(crossfadeMs = v.coerceIn(0, 12000)) }
    fun setAutoplay(v: Boolean) = commit { it.copy(autoplay = v) }
    fun setSaveHistory(v: Boolean) = commit { it.copy(saveHistory = v) }
    fun setHideVideos(v: Boolean) = commit { it.copy(hideVideos = v) }
    fun setSkipThresholdSeconds(v: Int) = commit { it.copy(skipThresholdSeconds = v.coerceIn(0, 300)) }
    fun setEqEnabled(v: Boolean) = commit { it.copy(eqEnabled = v) }
    fun setEqPreset(name: String) {
        val bands = AppSettings.EQ_PRESETS[name] ?: return
        commit { it.copy(eqPreset = name, eqBands = bands) }
    }
    fun setEqBand(index: Int, gain: Float) {
        if (index !in 0..9) return
        val clamped = gain.coerceIn(-12f, 12f)
        commit {
            val next = it.eqBands.toMutableList()
            next[index] = clamped
            val preset = AppSettings.EQ_PRESETS.entries.firstOrNull { (_, bands) -> bands == next }?.key ?: "custom"
            it.copy(eqBands = next, eqPreset = preset)
        }
    }
    fun setListenTogetherUrl(v: String) = commit { it.copy(listenTogetherUrl = v.trim()) }
    fun setListenTogetherName(v: String) = commit { it.copy(listenTogetherName = v.trim().take(32)) }

    private companion object {
        const val K_THEME = "theme_mode"
        const val K_ACCENT = "accent"
        const val K_DYNAMIC = "dynamic_color"
        const val K_REDUCED_MOTION = "reduced_motion"
        const val K_LOW_QUALITY = "low_quality"
        const val K_DL_HIGH = "download_high_quality"
        const val K_WIFI_ONLY = "wifi_only_downloads"
        const val K_GAPLESS = "gapless"
        const val K_NORMALIZE = "normalize_loudness"
        const val K_CROSSFADE = "crossfade_ms"
        const val K_AUTOPLAY = "autoplay"
        const val K_HISTORY = "save_history"
        const val K_HIDE_VIDEOS = "hide_videos"
        const val K_SKIP = "skip_threshold_seconds"
        const val K_EQ_ENABLED = "eq_enabled"
        const val K_EQ_PRESET = "eq_preset"
        const val K_EQ_BANDS = "eq_bands"
        const val K_LT_URL = "lt_url"
        const val K_LT_NAME = "lt_name"
    }
}
