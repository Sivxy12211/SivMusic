package com.sivmusic.android.playback

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.sivmusic.android.data.live.ListenPlayback
import com.sivmusic.android.data.live.ListenTogetherClient
import com.sivmusic.android.data.live.RoomState
import com.sivmusic.android.data.live.RoomTrack
import com.sivmusic.android.data.live.ServerEvent
import com.sivmusic.android.data.model.LocalTrack
import com.sivmusic.android.data.model.LyricsResult
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.data.repository.MusicRepository
import com.sivmusic.android.data.settings.SettingsStore
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class RepeatMode(val wire: String) {
    OFF("off"),
    ALL("all"),
    ONE("one");

    fun toExo(): Int = when (this) {
        OFF -> Player.REPEAT_MODE_OFF
        ALL -> Player.REPEAT_MODE_ALL
        ONE -> Player.REPEAT_MODE_ONE
    }

    companion object {
        fun fromExo(mode: Int): RepeatMode = when (mode) {
            Player.REPEAT_MODE_ALL -> ALL
            Player.REPEAT_MODE_ONE -> ONE
            else -> OFF
        }

        fun fromWire(value: String?): RepeatMode =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase(Locale.US) } ?: OFF
    }
}

/** Everything the UI needs to render the player; position and duration stream separately. */
data class PlayerState(
    val queue: List<Song> = emptyList(),
    val index: Int = 0,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val volume: Int = 100,
    val muted: Boolean = false,
    val sourceName: String = "",
    val sourceId: String? = null,
    val sleepTimerEndsAtMs: Long? = null,
    val lyrics: Load<LyricsResult>? = null,
    val lyricsLoading: Boolean = false,
    val radioLoading: Boolean = false,
    val error: String? = null,
) {
    val current: Song? get() = queue.getOrNull(index)
    val hasNext: Boolean
        get() = queue.isNotEmpty() && (repeat == RepeatMode.ALL || index < queue.lastIndex || (shuffle && queue.size > 1))
    val hasPrevious: Boolean
        get() = queue.isNotEmpty() && (index > 0 || repeat == RepeatMode.ALL)
}

@OptIn(UnstableApi::class)
private class EqRenderersFactory(
    context: Context,
    private val eq: EqualizerProcessor,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setAudioProcessors(arrayOf<AudioProcessor>(eq))
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .build()
}

/**
 * Owns the single ExoPlayer instance and the app's playback state: queue, radio, lyrics, listen
 * history, sleep timer, EQ/loudness and the Listen Together host/guest rules.
 *
 * All public methods and Media3 callbacks run on the main thread. History writes run on a
 * separate IO scope that is intentionally not cancelled when the UI goes away.
 */
@OptIn(UnstableApi::class)
class PlayerController(
    context: Context,
    private val repository: MusicRepository,
    private val settings: SettingsStore,
    private val listen: ListenTogetherClient,
    private val eq: EqualizerProcessor,
    dataSourceFactory: DataSource.Factory,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val historyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var lastNonZeroVolume: Int = prefs.getInt(K_LAST_NONZERO_VOLUME, 100).coerceIn(1, 100)
    private val initialVolume: Int = prefs.getInt(K_VOLUME, 100).coerceIn(0, 100)
    private val initialMuted: Boolean = prefs.getBoolean(K_MUTED, false)
    private val initialShuffle: Boolean = prefs.getBoolean(K_SHUFFLE, false)

    private val _state = MutableStateFlow(
        PlayerState(
            volume = initialVolume,
            muted = initialMuted,
            shuffle = initialShuffle,
        ),
    )
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(appContext)
        .setRenderersFactory(EqRenderersFactory(appContext, eq))
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(SEEK_BACK_MS)
        .setSeekForwardIncrementMs(SEEK_FORWARD_MS)
        .build()

    // Playback accounting for the active queue entry (identified by its unique MediaItem mediaId).
    private var itemSeq: Long = 0L
    private var activeMediaId: String? = null
    private var activeSong: Song? = null
    private var activeIndex: Int = -1
    private var playedAccumMs: Long = 0L
    private var historyRecorded: Boolean = false
    private var lastTickMs: Long = 0L

    private var consecutiveErrors: Int = 0
    private var radioRequestedFor: String? = null
    private var radioJob: Job? = null
    private var lyricsJob: Job? = null
    private var volumeAnnounceJob: Job? = null

    // Loudness cache (bounded) and the value for the active track. Null means unknown -> gain 1.
    private val loudnessCache = object : LinkedHashMap<String, Double?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Double?>?): Boolean = size > MAX_LOUDNESS_CACHE
    }
    private var currentLoudnessDb: Double? = null

    // Listen Together guards: outbound actions stamp this window so the callbacks they cause do not
    // auto-announce a second time; remote-applied changes never announce.
    private var applyingRemoteUntilMs: Long = 0L
    private var explicitAnnounceGuardUntilMs: Long = 0L

    // ---- Player.Listener ----------------------------------------------------------------------

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncCurrentTrack()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_IDLE -> Unit
                Player.STATE_BUFFERING -> Unit
                Player.STATE_READY -> consecutiveErrors = 0
                Player.STATE_ENDED -> handleEnded()
            }
            snapshotFlags()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            snapshotFlags()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            snapshotFlags()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            val mode = RepeatMode.fromExo(repeatMode)
            if (_state.value.repeat != mode) _state.update { it.copy(repeat = mode) }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (_state.value.shuffle != shuffleModeEnabled) _state.update { it.copy(shuffle = shuffleModeEnabled) }
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError(error)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            snapshotFlags()
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        exoPlayer.setShuffleModeEnabled(initialShuffle)
        applyEffectiveVolume()

        scope.launch {
            settings.state.collect { s ->
                eq.setBands(s.eqBands)
                eq.setEnabled(s.eqEnabled)
                applyEffectiveVolume()
            }
        }
        scope.launch {
            listen.events.collect { event -> handleServerEvent(event) }
        }
        scope.launch {
            while (isActive) {
                delay(TICK_MS)
                tick()
            }
        }
    }

    // ---- Public transport ----------------------------------------------------------------------

    /** Replace the queue with [songs], start at [startIndex] and play. */
    fun play(
        songs: List<Song>,
        startIndex: Int = 0,
        sourceName: String = "",
        sourceId: String? = null,
    ) {
        if (songs.isEmpty()) return
        val capped = if (songs.size > MAX_QUEUE) songs.take(MAX_QUEUE) else songs
        val start = startIndex.coerceIn(0, capped.lastIndex)

        finishTrack(forceComplete = false)
        cancelRadio()
        radioRequestedFor = null
        guardOutbound()
        explicitAnnounceGuardUntilMs = nowMs() + EXPLICIT_GUARD_MS

        val items = capped.map { buildMediaItem(it) }
        updateState {
            it.copy(
                queue = capped,
                index = start,
                sourceName = sourceName,
                sourceId = sourceId,
                radioLoading = false,
                lyrics = null,
                lyricsLoading = false,
                error = null,
            )
        }
        exoPlayer.setMediaItems(items, start, 0L)
        exoPlayer.prepare()
        exoPlayer.play()
        ensureServiceStarted()
        syncCurrentTrack()
        snapshotFlags()
        announceChangeTrack()
    }

    fun play(song: Song, sourceName: String = "", sourceId: String? = null) {
        play(listOf(song), 0, sourceName, sourceId)
    }

    fun toggle() {
        if (_state.value.queue.isEmpty()) return
        if (isEffectivelyPlaying()) pause() else resume()
    }

    fun resume() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        guardOutbound()
        explicitAnnounceGuardUntilMs = nowMs() + EXPLICIT_GUARD_MS
        if (exoPlayer.playbackState == Player.STATE_ENDED) {
            val idx = s.index.coerceIn(0, s.queue.lastIndex)
            exoPlayer.seekTo(idx, 0L)
            // Same MediaItem restarts without a media-item transition, so reset accounting here.
            activeSong = s.queue[idx]
            activeIndex = idx
            playedAccumMs = 0L
            historyRecorded = false
            lastTickMs = nowMs()
            currentLoudnessDb = if (loudnessCache.containsKey(activeSong?.videoId)) loudnessCache[activeSong?.videoId] else null
            updateState { it.copy(index = idx, error = null) }
            applyEffectiveVolume()
            exoPlayer.prepare()
            exoPlayer.play()
            ensureServiceStarted()
            snapshotFlags()
            announceChangeTrack()
        } else {
            if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
            updateState { it.copy(error = null) }
            exoPlayer.play()
            ensureServiceStarted()
            snapshotFlags()
            announcePlay()
        }
    }

    fun pause() {
        if (exoPlayer.playbackState == Player.STATE_IDLE) return
        guardOutbound()
        exoPlayer.pause()
        snapshotFlags()
        announcePause()
    }

    fun next() {
        val q = _state.value.queue
        if (q.isEmpty()) return
        val cur = exoPlayer.currentMediaItemIndex.coerceAtLeast(0)
        val timeline = exoPlayer.currentTimeline
        val repeat = if (exoPlayer.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else exoPlayer.repeatMode
        val target = timeline.getNextWindowIndex(cur, repeat, exoPlayer.shuffleModeEnabled)
        if (target < 0 || target >= q.size) return
        if (target == cur) {
            seekToQueueIndex(target, 0L, autoPlay = true)
        } else {
            seekToQueueIndex(target, 0L, autoPlay = true)
        }
    }

    fun previous() {
        val q = _state.value.queue
        if (q.isEmpty()) return
        val pos = currentPositionSafe()
        if (pos > RESTART_THRESHOLD_MS) {
            seekTo(0L)
            return
        }
        val cur = exoPlayer.currentMediaItemIndex.coerceAtLeast(0)
        val timeline = exoPlayer.currentTimeline
        val repeat = if (exoPlayer.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else exoPlayer.repeatMode
        val prev = timeline.getPreviousWindowIndex(cur, repeat, exoPlayer.shuffleModeEnabled)
        if (prev >= 0 && prev != cur && prev < q.size) {
            seekToQueueIndex(prev, 0L, autoPlay = exoPlayer.playWhenReady || exoPlayer.playbackState == Player.STATE_ENDED)
        } else {
            seekTo(0L)
        }
    }

    /** Seek within the current track (milliseconds, clamped to the track bounds). */
    fun seekTo(positionMs: Long) {
        if (_state.value.queue.isEmpty()) return
        val target = clampPosition(positionMs)
        guardOutbound()
        exoPlayer.seekTo(target)
        snapshotFlags()
        announceSeek(target)
    }

    /** Skip by [deltaMs] (negative for back); used by the 10 s / 30 s transport buttons. */
    fun seekBy(deltaMs: Long) {
        if (_state.value.queue.isEmpty()) return
        seekTo(currentPositionSafe() + deltaMs)
    }

    fun jumpTo(index: Int) {
        if (index !in _state.value.queue.indices) return
        seekToQueueIndex(index, 0L, autoPlay = true)
    }

    fun setVolume(volume: Int) {
        val v = volume.coerceIn(0, 100)
        if (v > 0) lastNonZeroVolume = v
        val wasMuted = _state.value.muted
        updateState {
            it.copy(
                volume = v,
                muted = if (v > 0) false else it.muted,
            )
        }
        persistVolume()
        applyEffectiveVolume()
        if (wasMuted && v > 0) cancelVolumeAnnounceAndSendNow() else scheduleVolumeAnnounce()
    }

    fun toggleMute() {
        val cur = _state.value
        val nextMuted = !cur.muted
        val nextVolume = if (!nextMuted && cur.volume == 0) lastNonZeroVolume.coerceIn(1, 100) else cur.volume
        updateState { it.copy(muted = nextMuted, volume = nextVolume) }
        persistVolume()
        applyEffectiveVolume()
        cancelVolumeAnnounceAndSendNow()
    }

    fun setShuffle(enabled: Boolean) {
        if (_state.value.shuffle == enabled) return
        _state.update { it.copy(shuffle = enabled) }
        prefs.edit { putBoolean(K_SHUFFLE, enabled) }
        exoPlayer.shuffleModeEnabled = enabled
        announceSyncQueue()
    }

    fun setRepeat(mode: RepeatMode) {
        if (_state.value.repeat == mode) return
        _state.update { it.copy(repeat = mode) }
        exoPlayer.repeatMode = mode.toExo()
        announceSyncQueue()
    }

    fun cycleRepeat() {
        val next = when (_state.value.repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        setRepeat(next)
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        val endsAt = if (minutes == null || minutes <= 0) null else nowMs() + minutes * 60_000L
        _state.update { it.copy(sleepTimerEndsAtMs = endsAt) }
    }

    // ---- Public queue editing ------------------------------------------------------------------

    fun playNext(song: Song) {
        val s = _state.value
        if (s.queue.isEmpty()) {
            play(listOf(song), 0, "Queue", null)
            return
        }
        guardOutbound()
        val cur = exoPlayer.currentMediaItemIndex.coerceAtLeast(0).coerceAtMost(s.queue.lastIndex)
        val insertAt = (cur + 1).coerceAtMost(s.queue.size)
        val capped = s.queue.size < MAX_QUEUE
        if (!capped) return
        val newQueue = s.queue.toMutableList().apply { add(insertAt, song) }
        val newIndex = if (insertAt <= s.index) s.index + 1 else s.index
        updateState { it.copy(queue = newQueue, index = newIndex) }
        if (insertAt <= activeIndex) activeIndex += 1
        exoPlayer.addMediaItems(insertAt, listOf(buildMediaItem(song)))
        syncCurrentTrack()
        snapshotFlags()
        announceSyncQueue()
    }

    fun addToQueue(song: Song) {
        val s = _state.value
        if (s.queue.isEmpty()) {
            play(listOf(song), 0, "Queue", null)
            return
        }
        if (s.queue.size >= MAX_QUEUE) return
        guardOutbound()
        val insertAt = s.queue.size
        updateState { it.copy(queue = s.queue + song) }
        exoPlayer.addMediaItems(insertAt, listOf(buildMediaItem(song)))
        snapshotFlags()
        announceSyncQueue()
    }

    fun removeQueueItem(index: Int) {
        val s = _state.value
        if (index !in s.queue.indices) return
        if (s.queue.size == 1) {
            clearQueue()
            return
        }
        guardOutbound()
        val cur = exoPlayer.currentMediaItemIndex.coerceAtLeast(0)
        if (index == cur || index == activeIndex) finishTrack(forceComplete = false)
        val newQueue = s.queue.toMutableList().apply { removeAt(index) }
        val newIndex = when {
            index < cur -> cur - 1
            index == cur -> cur.coerceAtMost(newQueue.lastIndex)
            else -> cur.coerceAtMost(newQueue.lastIndex)
        }
        updateState { it.copy(queue = newQueue, index = newIndex) }
        exoPlayer.removeMediaItem(index)
        syncCurrentTrack()
        snapshotFlags()
        announceSyncQueue()
    }

    fun moveQueueItem(from: Int, to: Int) {
        val s = _state.value
        if (from !in s.queue.indices || to !in s.queue.indices || from == to) return
        guardOutbound()
        val newQueue = s.queue.toMutableList().apply { add(to, removeAt(from)) }
        val activeOld = if (activeIndex in s.queue.indices) activeIndex else s.index
        val newActive = when {
            activeOld == from -> to
            from < activeOld && to >= activeOld -> activeOld - 1
            from > activeOld && to <= activeOld -> activeOld + 1
            else -> activeOld
        }
        updateState { it.copy(queue = newQueue, index = newActive) }
        activeIndex = newActive
        exoPlayer.moveMediaItem(from, to)
        syncCurrentTrack()
        snapshotFlags()
        announceSyncQueue()
    }

    fun clearQueue() {
        finishTrack(forceComplete = false)
        cancelRadio()
        lyricsJob?.cancel()
        lyricsJob = null
        activeMediaId = null
        activeSong = null
        activeIndex = -1
        radioRequestedFor = null
        volumeAnnounceJob?.cancel()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        exoPlayer.pause()
        updateState {
            it.copy(
                queue = emptyList(),
                index = 0,
                sourceName = "",
                sourceId = null,
                radioLoading = false,
                lyrics = null,
                lyricsLoading = false,
                error = null,
            )
        }
        _positionMs.value = 0L
        _durationMs.value = 0L
        snapshotFlags()
        announceClearRoom()
    }

    fun clearError() {
        if (_state.value.error != null) _state.update { it.copy(error = null) }
    }

    /** Called from the data-source loader thread whenever a stream reports its loudness. */
    fun onLoudnessResolved(videoId: String, loudnessDb: Double?) {
        scope.launch {
            loudnessCache[videoId] = loudnessDb
            val cur = activeSong ?: return@launch
            if (cur.videoId == videoId) {
                currentLoudnessDb = loudnessDb
                applyEffectiveVolume()
            }
        }
    }

    fun refreshLyrics() {
        val song = activeSong ?: _state.value.current ?: return
        loadLyrics(song)
    }

    fun dispose() {
        radioJob?.cancel()
        lyricsJob?.cancel()
        volumeAnnounceJob?.cancel()
        scope.cancel()
        historyScope.cancel()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
    }

    // ---- Track lifecycle -----------------------------------------------------------------------

    private fun buildMediaItem(song: Song): MediaItem {
        val isLocal = LocalTrack.isLocalId(song.videoId)
        val uri: Uri = if (isLocal) {
            TrackResolver.localUri(LocalTrack.localId(song.videoId))
        } else {
            TrackResolver.trackUri(song.videoId)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artists)
            .setIsPlayable(true)
            .apply {
                song.album?.let { setAlbumTitle(it) }
                song.thumbnail?.takeIf { it.isNotBlank() }?.let { setArtworkUri(it.toUri()) }
            }
            .build()
        return MediaItem.Builder()
            .setMediaId("${song.videoId}#${++itemSeq}")
            .setUri(uri)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun syncCurrentTrack() {
        val q = _state.value.queue
        if (q.isEmpty()) return
        val item = exoPlayer.currentMediaItem
        val idx = exoPlayer.currentMediaItemIndex
        if (item == null || idx !in q.indices) return
        val song = q[idx]

        if (item.mediaId != activeMediaId) {
            finishTrack(forceComplete = false)
            activeMediaId = item.mediaId
            activeSong = song
            activeIndex = idx
            playedAccumMs = 0L
            historyRecorded = false
            lastTickMs = nowMs()
            currentLoudnessDb = if (loudnessCache.containsKey(song.videoId)) loudnessCache[song.videoId] else null
            updateState {
                it.copy(
                    index = idx,
                    lyrics = null,
                    lyricsLoading = false,
                    radioLoading = false,
                    error = null,
                )
            }
            applyEffectiveVolume()
            loadLyrics(song)
            snapshotFlags()
            maybeAutoAnnounceTrackChange()
        } else {
            activeIndex = idx
            if (_state.value.index != idx) _state.update { it.copy(index = idx) }
            snapshotFlags()
        }
    }

    private fun handleEnded() {
        val ended = activeSong
        finishTrack(forceComplete = true)
        snapshotFlags()
        if (ended != null) maybeExpandRadio(ended)
    }

    private fun finishTrack(forceComplete: Boolean) {
        if (historyRecorded) return
        val song = activeSong ?: return
        val accum = playedAccumMs
        val duration = trackDurationMs(song)
        val completed = forceComplete || (duration > 0L && accum >= (duration * 0.9).toLong())
        val threshold = settings.current.skipThresholdSeconds * 1000L
        val shouldRecord = accum > 0L && (completed || accum >= threshold)
        historyRecorded = true
        if (!shouldRecord || !settings.current.saveHistory) return
        val source = _state.value.sourceName.takeIf { it.isNotBlank() }
        historyScope.launch {
            try {
                repository.recordListen(song, accum, completed, source)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // History is best-effort; playback must not fail because a write failed.
            }
        }
    }

    private fun maybeExpandRadio(ended: Song) {
        if (radioJob?.isActive == true || _state.value.radioLoading) return
        if (!settings.current.autoplay) return
        if (LocalTrack.isLocalId(ended.videoId)) return
        if (isGuestInRoom()) return
        if (_state.value.queue.size >= MAX_QUEUE) return
        if (radioRequestedFor == ended.videoId) return
        radioRequestedFor = ended.videoId
        updateState { it.copy(radioLoading = true) }
        radioJob = scope.launch {
            val result = repository.next(ended.videoId, null, useCache = false)
            var startedFromEnded = false
            when (result) {
                is Load.Ok -> {
                    val existing = _state.value.queue
                    val seen = existing.mapTo(HashSet()) { it.videoId }
                    val fresh = result.value.items.asSequence()
                        .filter { isShareableId(it.videoId) }
                        .filter { seen.add(it.videoId) }
                        .take(MAX_RADIO_APPEND)
                        .toList()
                    val room = (MAX_QUEUE - existing.size).coerceAtLeast(0)
                    val append = fresh.take(room)
                    if (append.isNotEmpty() && _state.value.queue.size == existing.size) {
                        val firstNew = existing.size
                        val newQueue = existing + append
                        updateState { it.copy(queue = newQueue) }
                        exoPlayer.addMediaItems(firstNew, append.map { buildMediaItem(it) })
                        if (exoPlayer.playbackState == Player.STATE_ENDED && activeSong?.videoId == ended.videoId) {
                            guardOutbound()
                            explicitAnnounceGuardUntilMs = nowMs() + EXPLICIT_GUARD_MS
                            exoPlayer.seekTo(firstNew, 0L)
                            exoPlayer.prepare()
                            exoPlayer.play()
                            ensureServiceStarted()
                            syncCurrentTrack()
                            snapshotFlags()
                            announceChangeTrack()
                            startedFromEnded = true
                        }
                    }
                }
                is Load.Err -> {
                    if (_state.value.queue.isNotEmpty()) {
                        updateState { it.copy(error = result.message) }
                    }
                }
            }
            if (!startedFromEnded) snapshotFlags()
            updateState { it.copy(radioLoading = false) }
        }
    }

    private fun handlePlayerError(error: PlaybackException) {
        val message = error.cause?.message?.takeIf { it.isNotBlank() }
            ?: error.message?.takeIf { it.isNotBlank() }
            ?: "Playback failed"
        updateState { it.copy(error = message) }
        consecutiveErrors += 1
        val q = _state.value.queue
        val cur = exoPlayer.currentMediaItemIndex
        val target = cur + 1
        if (consecutiveErrors <= MAX_CONSECUTIVE_ERRORS && target in q.indices) {
            scope.launch {
                delay(ERROR_ADVANCE_DELAY_MS)
                val q2 = _state.value.queue
                if (target !in q2.indices) return@launch
                if (exoPlayer.currentMediaItemIndex != cur && exoPlayer.playerError == null) return@launch
                guardOutbound()
                explicitAnnounceGuardUntilMs = nowMs() + EXPLICIT_GUARD_MS
                exoPlayer.seekTo(target, 0L)
                if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
                exoPlayer.play()
                ensureServiceStarted()
                syncCurrentTrack()
                snapshotFlags()
                announceChangeTrack()
            }
        }
        snapshotFlags()
    }

    private fun seekToQueueIndex(index: Int, startPositionMs: Long, autoPlay: Boolean) {
        val q = _state.value.queue
        if (index !in q.indices) return
        guardOutbound()
        explicitAnnounceGuardUntilMs = nowMs() + EXPLICIT_GUARD_MS
        val cur = exoPlayer.currentMediaItemIndex
        if (index == cur && activeIndex == index) {
            finishTrack(forceComplete = false)
            exoPlayer.seekTo(index, startPositionMs.coerceAtLeast(0L))
            activeSong = q[index]
            activeIndex = index
            playedAccumMs = 0L
            historyRecorded = false
            lastTickMs = nowMs()
            currentLoudnessDb = if (loudnessCache.containsKey(q[index].videoId)) loudnessCache[q[index].videoId] else null
            updateState { it.copy(index = index, error = null) }
            applyEffectiveVolume()
            if (autoPlay) {
                if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
                exoPlayer.play()
                ensureServiceStarted()
            } else if (exoPlayer.playbackState == Player.STATE_IDLE) {
                exoPlayer.prepare()
            }
        } else {
            exoPlayer.seekTo(index, startPositionMs.coerceAtLeast(0L))
            if (autoPlay) {
                if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
                exoPlayer.play()
                ensureServiceStarted()
            } else if (exoPlayer.playbackState == Player.STATE_IDLE) {
                exoPlayer.prepare()
            }
            syncCurrentTrack()
        }
        snapshotFlags()
        announceChangeTrack()
    }

    private fun tick() {
        val now = nowMs()
        if (exoPlayer.isPlaying && activeSong != null) {
            val last = lastTickMs
            if (last > 0L) {
                playedAccumMs += (now - last).coerceIn(0L, MAX_TICK_DELTA_MS)
            }
        }
        lastTickMs = now

        val sleepEnd = _state.value.sleepTimerEndsAtMs
        if (sleepEnd != null && now >= sleepEnd) {
            _state.update { it.copy(sleepTimerEndsAtMs = null) }
            if (exoPlayer.playWhenReady) pause()
        }
        snapshotFlags()
    }

    private fun snapshotFlags() {
        val st = exoPlayer.playbackState
        val pwr = exoPlayer.playWhenReady
        val playing = pwr && st != Player.STATE_ENDED && st != Player.STATE_IDLE
        val buffering = st == Player.STATE_BUFFERING
        val fallbackDur = activeSong?.let { trackDurationMs(it) } ?: 0L
        val exoDur = exoPlayer.duration
        val duration = if (exoDur != C.TIME_UNSET && exoDur > 0L) exoDur else fallbackDur
        val position = currentPositionSafe().let { if (duration > 0L) it.coerceAtMost(duration) else it }

        val s = _state.value
        if (s.isPlaying != playing || s.playWhenReady != pwr || s.isBuffering != buffering) {
            _state.update { it.copy(isPlaying = playing, playWhenReady = pwr, isBuffering = buffering) }
        }
        _positionMs.value = position
        _durationMs.value = duration.coerceAtLeast(0L)
    }

    private fun currentPositionSafe(): Long = runCatching { exoPlayer.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)

    private fun clampPosition(positionMs: Long): Long {
        var p = positionMs.coerceAtLeast(0L)
        val d = exoPlayer.duration
        if (d != C.TIME_UNSET && d > 0L) p = p.coerceAtMost(d)
        val songDur = activeSong?.let { trackDurationMs(it) } ?: 0L
        if (songDur > 0L) p = p.coerceAtMost(songDur)
        return p
    }

    private fun isEffectivelyPlaying(): Boolean {
        val st = exoPlayer.playbackState
        return exoPlayer.playWhenReady && st != Player.STATE_ENDED && st != Player.STATE_IDLE
    }

    private fun trackDurationMs(song: Song): Long {
        val fromSong = if (song.durationMs > 0L) song.durationMs else song.durationSeconds * 1000L
        if (fromSong > 0L) return fromSong
        val d = exoPlayer.duration
        return if (d != C.TIME_UNSET && d > 0L) d else 0L
    }

    private fun ensureServiceStarted() {
        try {
            appContext.startService(Intent(appContext, PlaybackService::class.java))
        } catch (_: Throwable) {
            // Service start is best effort; playback itself does not depend on it succeeding.
        }
    }

    // ---- Volume, EQ and loudness ---------------------------------------------------------------

    private fun applyEffectiveVolume() {
        val s = _state.value
        val base = (s.volume.coerceIn(0, 100) / 100.0).toFloat()
        val gain = if (settings.current.normalizeLoudness) loudnessGain(currentLoudnessDb) else 1.0
        val effective = if (s.muted) 0f else (base * gain).toFloat().coerceIn(0f, 1f)
        exoPlayer.volume = effective
    }

    private fun loudnessGain(loudnessDb: Double?): Double {
        if (loudnessDb == null || loudnessDb.isNaN() || loudnessDb.isInfinite()) return 1.0
        val target = 10.0.pow((-14.0 - loudnessDb) / 20.0)
        return if (target.isNaN() || target <= 0.0) 1.0 else min(1.0, target)
    }

    private fun effectiveWireVolume(): Double {
        val s = _state.value
        return if (s.muted) 0.0 else (s.volume.coerceIn(0, 100) / 100.0)
    }

    private fun persistVolume() {
        val s = _state.value
        prefs.edit {
            putInt(K_VOLUME, s.volume)
            putBoolean(K_MUTED, s.muted)
            putInt(K_LAST_NONZERO_VOLUME, lastNonZeroVolume)
        }
    }

    private fun scheduleVolumeAnnounce() {
        if (!canAnnounce()) return
        volumeAnnounceJob?.cancel()
        volumeAnnounceJob = scope.launch {
            delay(VOLUME_ANNOUNCE_DEBOUNCE_MS)
            announceVolumeNow()
        }
    }

    private fun cancelVolumeAnnounceAndSendNow() {
        volumeAnnounceJob?.cancel()
        volumeAnnounceJob = null
        announceVolumeNow()
    }

    // ---- Lyrics --------------------------------------------------------------------------------

    private fun loadLyrics(song: Song, force: Boolean = false) {
        lyricsJob?.cancel()
        lyricsJob = null
        if (LocalTrack.isLocalId(song.videoId)) {
            updateState { it.copy(lyrics = null, lyricsLoading = false) }
            return
        }
        updateState { it.copy(lyrics = null, lyricsLoading = true) }
        lyricsJob = scope.launch {
            val result = repository.lyrics(song.videoId)
            if (activeSong?.videoId == song.videoId) {
                updateState { it.copy(lyrics = result, lyricsLoading = false) }
            }
        }
    }

    // ---- Listen Together -----------------------------------------------------------------------

    private fun isHostInRoom(): Boolean {
        val room = listen.room.value ?: return false
        val me = listen.myUserId.value ?: return false
        return room.hostId == me
    }

    private fun isGuestInRoom(): Boolean {
        val room = listen.room.value ?: return false
        val me = listen.myUserId.value ?: return false
        return me.isNotEmpty() && room.hostId != me
    }

    /** True when this client is allowed to send playback updates (host or guest with control). */
    private fun canAnnounce(): Boolean {
        val room = listen.room.value ?: return false
        val me = listen.myUserId.value ?: return false
        if (me.isEmpty()) return false
        return room.hostId == me || room.guestControl
    }

    private fun guardOutbound() {
        applyingRemoteUntilMs = nowMs() + REMOTE_GUARD_MS
    }

    private fun isShareableId(id: String): Boolean = id.isNotBlank() && !LocalTrack.isLocalId(id)

    private fun Song.toRoomTrack(): RoomTrack = RoomTrack(
        id = videoId,
        title = title,
        artist = artists,
        thumbnail = thumbnail,
        durationMs = if (durationMs > 0L) durationMs else durationSeconds * 1000L,
    )

    private fun RoomTrack.toSong(): Song = Song(
        videoId = id,
        title = title,
        artists = artist,
        durationMs = durationMs,
        duration = formatDurationLabel(durationMs),
        thumbnail = thumbnail,
    )

    private fun formatDurationLabel(ms: Long): String? {
        if (ms <= 0L) return null
        val total = (ms + 500L) / 1000L
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    private fun upcomingRoomTracks(): List<RoomTrack> {
        val s = _state.value
        val from = (if (activeIndex in s.queue.indices) activeIndex else s.index) + 1
        if (from !in s.queue.indices) return emptyList()
        return s.queue.asSequence()
            .drop(from)
            .filter { isShareableId(it.videoId) }
            .take(MAX_ROOM_QUEUE)
            .map { it.toRoomTrack() }
            .toList()
    }

    private fun currentTrackSnapshot(): RoomTrack? {
        val song = activeSong ?: _state.value.current ?: return null
        if (!isShareableId(song.videoId)) return null
        return song.toRoomTrack()
    }

    private fun buildChangeTrackPlayback(): ListenPlayback? {
        val track = currentTrackSnapshot() ?: return null
        val s = _state.value
        return ListenPlayback(
            kind = KIND_CHANGE_TRACK,
            positionMs = currentPositionSafe(),
            track = track,
            queue = upcomingRoomTracks(),
            playing = isEffectivelyPlaying(),
            volume = effectiveWireVolume(),
            shuffle = s.shuffle,
            repeat = s.repeat.wire,
        )
    }

    private fun sendPlaybackNow(p: ListenPlayback) {
        guardOutbound()
        listen.sendPlayback(p)
    }

    private fun announceChangeTrack() {
        if (!canAnnounce()) return
        val p = buildChangeTrackPlayback() ?: return
        sendPlaybackNow(p)
    }

    private fun announcePlay() {
        if (!canAnnounce()) return
        sendPlaybackNow(
            ListenPlayback(
                kind = KIND_PLAY,
                positionMs = currentPositionSafe(),
                playing = true,
                volume = effectiveWireVolume(),
            ),
        )
    }

    private fun announcePause() {
        if (!canAnnounce()) return
        sendPlaybackNow(
            ListenPlayback(
                kind = KIND_PAUSE,
                positionMs = currentPositionSafe(),
                playing = false,
                volume = effectiveWireVolume(),
            ),
        )
    }

    private fun announceSeek(positionMs: Long) {
        if (!canAnnounce()) return
        sendPlaybackNow(
            ListenPlayback(
                kind = KIND_SEEK,
                positionMs = positionMs.coerceAtLeast(0L),
                playing = isEffectivelyPlaying(),
                volume = effectiveWireVolume(),
            ),
        )
    }

    private fun announceVolumeNow() {
        if (!canAnnounce()) return
        sendPlaybackNow(
            ListenPlayback(
                kind = KIND_SET_VOLUME,
                positionMs = currentPositionSafe(),
                playing = isEffectivelyPlaying(),
                volume = effectiveWireVolume(),
            ),
        )
    }

    private fun announceSyncQueue() {
        if (!canAnnounce()) return
        val s = _state.value
        sendPlaybackNow(
            ListenPlayback(
                kind = KIND_SYNC_QUEUE,
                positionMs = currentPositionSafe(),
                queue = upcomingRoomTracks(),
                playing = isEffectivelyPlaying(),
                volume = effectiveWireVolume(),
                shuffle = s.shuffle,
                repeat = s.repeat.wire,
            ),
        )
    }

    private fun announceClearRoom() {
        if (!canAnnounce()) return
        val s = _state.value
        sendPlaybackNow(
            ListenPlayback(
                kind = KIND_CHANGE_TRACK,
                positionMs = 0L,
                track = null,
                queue = emptyList(),
                playing = false,
                volume = effectiveWireVolume(),
                shuffle = s.shuffle,
                repeat = s.repeat.wire,
            ),
        )
    }

    /** Re-announce the full current state; used when we become host or reconnect as host. */
    private fun broadcastCurrent() {
        if (!canAnnounce()) return
        val p = buildChangeTrackPlayback() ?: return
        sendPlaybackNow(p)
    }

    private fun maybeAutoAnnounceTrackChange() {
        if (!canAnnounce()) return
        val now = nowMs()
        if (now < applyingRemoteUntilMs || now < explicitAnnounceGuardUntilMs) return
        val p = buildChangeTrackPlayback() ?: return
        sendPlaybackNow(p)
    }

    private fun cancelRadio() {
        radioJob?.cancel()
        radioJob = null
        if (_state.value.radioLoading) _state.update { it.copy(radioLoading = false) }
    }

    private fun handleServerEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.RoomCreated -> {
                // Host seeds the room with its current track, if any.
                if (activeSong != null) broadcastCurrent()
            }
            is ServerEvent.JoinApproved -> {
                val me = listen.myUserId.value
                if (me != null && event.state.hostId == me) {
                    if (activeSong != null) broadcastCurrent() else applyRemoteRoom(event.state, force = true, ignoreHostCheck = true, announceAfter = false)
                } else {
                    applyRemoteRoom(event.state, force = true)
                }
            }
            is ServerEvent.Reconnected -> {
                val me = listen.myUserId.value
                val host = event.isHost || (me != null && event.state.hostId == me)
                if (host) {
                    if (activeSong != null) {
                        broadcastCurrent()
                    } else {
                        applyRemoteRoom(event.state, force = true, ignoreHostCheck = true, announceAfter = false)
                    }
                } else {
                    applyRemoteRoom(event.state, force = true)
                }
            }
            is ServerEvent.SyncState -> {
                val me = listen.myUserId.value
                if (me != null && event.state.hostId == me) {
                    if (activeSong != null) {
                        broadcastCurrent()
                    } else {
                        applyRemoteRoom(event.state, force = true, ignoreHostCheck = true, announceAfter = false)
                    }
                } else {
                    applyRemoteRoom(event.state, force = false)
                }
            }
            is ServerEvent.HostChanged -> {
                val me = listen.myUserId.value
                if (me != null && event.hostId == me) {
                    if (activeSong != null) {
                        broadcastCurrent()
                    } else {
                        listen.room.value?.let { applyRemoteRoom(it, force = true, ignoreHostCheck = true, announceAfter = false) }
                    }
                }
            }
            is ServerEvent.SyncPlayback -> {
                if (!isHostInRoom()) applyRemotePlayback(event.playback)
            }
            else -> Unit
        }
    }

    private fun buildRemoteQueue(track: RoomTrack, upcoming: List<RoomTrack>): List<Song> {
        if (!isShareableId(track.id)) return emptyList()
        val out = ArrayList<Song>(1 + min(upcoming.size, MAX_ROOM_QUEUE))
        out += track.toSong()
        for (t in upcoming) {
            if (out.size > MAX_ROOM_QUEUE) break
            if (isShareableId(t.id)) out += t.toSong()
        }
        return out
    }

    private fun applyRemoteShuffle(shuffle: Boolean) {
        if (_state.value.shuffle == shuffle) return
        exoPlayer.shuffleModeEnabled = shuffle
        _state.update { it.copy(shuffle = shuffle) }
        prefs.edit { putBoolean(K_SHUFFLE, shuffle) }
    }

    private fun applyRemoteRepeat(wire: String?) {
        if (wire == null) return
        val mode = RepeatMode.fromWire(wire)
        if (_state.value.repeat == mode) return
        exoPlayer.repeatMode = mode.toExo()
        _state.update { it.copy(repeat = mode) }
    }

    private fun applyRemoteVolume(volume: Int) {
        val v = volume.coerceIn(0, 100)
        if (v > 0) lastNonZeroVolume = v
        _state.update {
            it.copy(
                volume = v,
                muted = if (v > 0) false else it.muted,
            )
        }
        persistVolume()
        applyEffectiveVolume()
    }

    private fun applyRemoteRoomSettings(state: RoomState) {
        applyRemoteShuffle(state.shuffle)
        applyRemoteRepeat(state.repeat)
        applyRemoteVolume((state.volume.coerceIn(0.0, 1.0) * 100.0).roundToInt())
    }

    private fun applyRemoteRoom(
        roomState: RoomState,
        force: Boolean,
        ignoreHostCheck: Boolean = false,
        announceAfter: Boolean = true,
    ) {
        if (!ignoreHostCheck && isHostInRoom()) return
        guardOutbound()
        applyRemoteRoomSettings(roomState)

        val track = roomState.currentTrack
        if (track == null) {
            if (exoPlayer.playWhenReady) {
                exoPlayer.pause()
                snapshotFlags()
            }
            return
        }
        val remoteQueue = buildRemoteQueue(track, roomState.queue)
        if (remoteQueue.isEmpty()) {
            if (exoPlayer.playWhenReady) {
                exoPlayer.pause()
                snapshotFlags()
            }
            return
        }

        val livePos = roomState.livePositionMs(nowMs()).coerceAtLeast(0L)
        val current = activeSong
        val loadedSameAtTop = exoPlayer.currentMediaItemIndex == 0 &&
            exoPlayer.currentMediaItem != null &&
            current?.videoId == remoteQueue.first().videoId

        if (loadedSameAtTop) {
            mirrorRemoteQueue(remoteQueue, roomState.roomCode)
            val target = clampPosition(livePos)
            val curPos = currentPositionSafe()
            val drift = abs(curPos - target)
            val shouldSeek = when {
                force -> target != curPos
                roomState.isPlaying -> drift > SYNC_STATE_PLAY_DRIFT_MS
                else -> drift > SYNC_STATE_PAUSE_DRIFT_MS
            }
            if (shouldSeek) exoPlayer.seekTo(0, target)
            if (roomState.isPlaying) {
                if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
                exoPlayer.play()
                ensureServiceStarted()
            } else {
                exoPlayer.pause()
            }
            snapshotFlags()
            if (announceAfter && !isHostInRoom()) announceChangeTrackIfControl()
        } else {
            loadRemoteQueueAtTop(
                queue = remoteQueue,
                startPositionMs = livePos,
                playWhenReady = roomState.isPlaying,
                sourceId = roomState.roomCode,
            )
        }
    }

    private fun announceChangeTrackIfControl() {
        // Only relevant after host recovery with guest control; host is excluded in applyRemoteRoom.
        announceChangeTrack()
    }

    /** Replaces upcoming items while preserving the active MediaItem at index 0. */
    private fun mirrorRemoteQueue(queue: List<Song>, roomCode: String) {
        updateState {
            it.copy(
                queue = queue,
                index = 0,
                sourceName = SOURCE_LISTEN_TOGETHER,
                sourceId = roomCode,
            )
        }
        activeIndex = 0
        val exoCount = exoPlayer.mediaItemCount
        if (exoCount > 1) exoPlayer.removeMediaItems(1, exoCount - 1)
        val rest = queue.drop(1).map { buildMediaItem(it) }
        if (rest.isNotEmpty()) exoPlayer.addMediaItems(1, rest)
    }

    private fun loadRemoteQueueAtTop(
        queue: List<Song>,
        startPositionMs: Long,
        playWhenReady: Boolean,
        sourceId: String?,
    ) {
        guardOutbound()
        applyingRemoteUntilMs = nowMs() + REMOTE_GUARD_MS
        clarifyCancelledWork()
        val items = queue.map { buildMediaItem(it) }
        val firstDur = queue.firstOrNull()?.let { trackDurationMs(it) } ?: 0L
        val start = if (firstDur > 0L) startPositionMs.coerceIn(0L, (firstDur - 1L).coerceAtLeast(0L)) else startPositionMs.coerceAtLeast(0L)
        updateState {
            it.copy(
                queue = queue,
                index = 0,
                sourceName = SOURCE_LISTEN_TOGETHER,
                sourceId = sourceId,
                radioLoading = false,
                lyrics = null,
                lyricsLoading = false,
                error = null,
            )
        }
        exoPlayer.setMediaItems(items, 0, start)
        exoPlayer.prepare()
        if (playWhenReady) {
            exoPlayer.play()
            ensureServiceStarted()
        } else {
            exoPlayer.pause()
        }
        syncCurrentTrack()
        snapshotFlags()
    }

    private fun clarifyCancelledWork() {
        cancelRadio()
        radioRequestedFor = null
        lyricsJob?.cancel()
        lyricsJob = null
    }

    private fun applyRemotePlayback(p: ListenPlayback) {
        if (isHostInRoom()) return
        guardOutbound()
        val roomCode = listen.room.value?.roomCode
        when (p.kind) {
            KIND_CHANGE_TRACK -> {
                val track = p.track
                p.shuffle?.let { applyRemoteShuffle(it) }
                p.repeat?.let { applyRemoteRepeat(it) }
                if (track == null) {
                    finishTrack(forceComplete = false)
                    clarifyCancelledWork()
                    activeMediaId = null
                    activeSong = null
                    activeIndex = -1
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                    exoPlayer.pause()
                    updateState {
                        it.copy(
                            queue = emptyList(),
                            index = 0,
                            sourceName = SOURCE_LISTEN_TOGETHER,
                            sourceId = roomCode,
                            radioLoading = false,
                            lyrics = null,
                            lyricsLoading = false,
                            error = null,
                        )
                    }
                    _positionMs.value = 0L
                    _durationMs.value = 0L
                    snapshotFlags()
                    return
                }
                val queue = buildRemoteQueue(track, p.queue ?: emptyList())
                if (queue.isEmpty()) return
                val startPos = (p.positionMs + if (p.playing) LOAD_ELAPSED_OFFSET_MS else 0L).coerceAtLeast(0L)
                loadRemoteQueueAtTop(
                    queue = queue,
                    startPositionMs = startPos,
                    playWhenReady = p.playing,
                    sourceId = roomCode,
                )
            }
            KIND_PLAY -> {
                if (_state.value.queue.isEmpty()) return
                val target = p.positionMs.coerceAtLeast(0L)
                if (abs(currentPositionSafe() - target) > PLAY_PAUSE_DRIFT_MS) {
                    exoPlayer.seekTo(clampPosition(target))
                }
                if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
                exoPlayer.play()
                ensureServiceStarted()
                snapshotFlags()
            }
            KIND_PAUSE -> {
                if (_state.value.queue.isEmpty()) return
                val target = p.positionMs.coerceAtLeast(0L)
                if (abs(currentPositionSafe() - target) > PLAY_PAUSE_DRIFT_MS) {
                    exoPlayer.seekTo(clampPosition(target))
                }
                exoPlayer.pause()
                snapshotFlags()
            }
            KIND_SEEK -> {
                if (_state.value.queue.isEmpty()) return
                val target = clampPosition(p.positionMs.coerceAtLeast(0L))
                if (abs(currentPositionSafe() - target) > SEEK_DRIFT_MS) {
                    exoPlayer.seekTo(target)
                    snapshotFlags()
                }
            }
            KIND_SET_VOLUME -> {
                applyRemoteVolume((p.volume.coerceIn(0.0, 1.0) * 100.0).roundToInt())
            }
            KIND_SYNC_QUEUE -> {
                p.shuffle?.let { applyRemoteShuffle(it) }
                p.repeat?.let { applyRemoteRepeat(it) }
                val upcomingTracks = p.queue ?: return
                val curSong = activeSong ?: return
                val s = _state.value
                val curIdx = (if (activeIndex in s.queue.indices) activeIndex else exoPlayer.currentMediaItemIndex)
                    .coerceIn(0, (s.queue.size - 1).coerceAtLeast(0))
                if (s.queue.isEmpty()) return
                val keep = s.queue.take(curIdx + 1).take(MAX_QUEUE)
                val room = (MAX_QUEUE - keep.size).coerceAtLeast(0)
                val upcoming = if (room == 0) {
                    emptyList()
                } else {
                    upcomingTracks.asSequence()
                        .filter { isShareableId(it.id) }
                        .take(min(MAX_ROOM_QUEUE, room))
                        .map { it.toSong() }
                        .toList()
                }
                val newQueue = keep + upcoming
                updateState { it.copy(queue = newQueue, index = curIdx) }
                val exoCount = exoPlayer.mediaItemCount
                if (exoCount > keep.size) exoPlayer.removeMediaItems(keep.size, exoCount - keep.size)
                val add = newQueue.drop(keep.size).map { buildMediaItem(it) }
                if (add.isNotEmpty()) exoPlayer.addMediaItems(keep.size, add)
                // Keep accounting tied to the current entry (unchanged by upcoming edits).
                if (activeSong?.videoId != curSong.videoId) activeSong = curSong
                snapshotFlags()
            }
            else -> Unit
        }
    }

    private fun updateState(transform: (PlayerState) -> PlayerState) {
        _state.update(transform)
    }

    companion object {
        const val MAX_QUEUE = 500
        const val MAX_ROOM_QUEUE = 50
        private const val MAX_RADIO_APPEND = 25
        private const val MAX_CONSECUTIVE_ERRORS = 3
        private const val MAX_LOUDNESS_CACHE = 64
        private const val TICK_MS = 250L
        private const val MAX_TICK_DELTA_MS = 5_000L
        private const val ERROR_ADVANCE_DELAY_MS = 120L
        private const val SEEK_BACK_MS = 10_000L
        private const val SEEK_FORWARD_MS = 30_000L
        private const val RESTART_THRESHOLD_MS = 3_000L
        private const val REMOTE_GUARD_MS = 350L
        private const val EXPLICIT_GUARD_MS = 400L
        private const val SYNC_STATE_PLAY_DRIFT_MS = 350L
        private const val SYNC_STATE_PAUSE_DRIFT_MS = 500L
        private const val PLAY_PAUSE_DRIFT_MS = 2_000L
        private const val SEEK_DRIFT_MS = 350L
        private const val LOAD_ELAPSED_OFFSET_MS = 80L
        private const val VOLUME_ANNOUNCE_DEBOUNCE_MS = 80L
        private const val SOURCE_LISTEN_TOGETHER = "Listen Together"

        const val KIND_PLAY = "play"
        const val KIND_PAUSE = "pause"
        const val KIND_SEEK = "seek"
        const val KIND_CHANGE_TRACK = "change_track"
        const val KIND_SYNC_QUEUE = "sync_queue"
        const val KIND_SET_VOLUME = "set_volume"

        private const val PREFS_NAME = "siv_player"
        private const val K_VOLUME = "volume"
        private const val K_MUTED = "muted"
        private const val K_LAST_NONZERO_VOLUME = "last_nonzero_volume"
        private const val K_SHUFFLE = "shuffle"
    }
}
