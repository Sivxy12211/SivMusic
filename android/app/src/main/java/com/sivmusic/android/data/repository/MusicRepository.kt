package com.sivmusic.android.data.repository

import com.sivmusic.android.data.db.LibraryStore
import com.sivmusic.android.data.download.DownloadManager
import com.sivmusic.android.data.imports.ImportPlan
import com.sivmusic.android.data.imports.PlaylistImporter
import com.sivmusic.android.data.innertube.InnerTube
import com.sivmusic.android.data.live.ListenTogetherClient
import com.sivmusic.android.data.local.LocalMediaStore
import com.sivmusic.android.data.model.AlbumPage
import com.sivmusic.android.data.model.ArtistPage
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.DownloadEntry
import com.sivmusic.android.data.model.HistoryEntry
import com.sivmusic.android.data.model.HistoryGroup
import com.sivmusic.android.data.model.HomePage
import com.sivmusic.android.data.model.ListenEvent
import com.sivmusic.android.data.model.LocalPlaylist
import com.sivmusic.android.data.model.LocalTrack
import com.sivmusic.android.data.model.LyricsResult
import com.sivmusic.android.data.model.MoodSection
import com.sivmusic.android.data.model.NextResult
import com.sivmusic.android.data.model.PlaylistContinuation
import com.sivmusic.android.data.model.PlaylistPage
import com.sivmusic.android.data.model.SearchResults
import com.sivmusic.android.data.model.SearchSuggestions
import com.sivmusic.android.data.model.SmartPlaylist
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.smart.PoolSong
import com.sivmusic.android.data.smart.SmartMixes
import com.sivmusic.android.data.smart.SmartPreset
import com.sivmusic.android.data.smart.SmartRules
import com.sivmusic.android.data.stats.StatsEngine
import com.sivmusic.android.data.stats.StatsOverview
import com.sivmusic.android.data.stats.WrappedSummary
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Result wrapper carrying a human-readable failure without exceptions crossing the UI. */
sealed interface Load<out T> {
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String, val cause: Throwable? = null) : Load<Nothing>
}

/** One import outcome: a created playlist id (or null) and how many rows were skipped. */
data class ImportOutcome(
    val playlists: List<LocalPlaylist> = emptyList(),
    val addedToLibrary: Int = 0,
    val skipped: Int = 0,
    val errors: List<String> = emptyList(),
)

private class CacheEntry<T>(val value: T, val expiresAt: Long)

/**
 * Single seam between the UI and the data layer: InnerTube network calls, the SQLite library,
 * downloads, local files, smart mixes, stats and Listen Together rooms. All disk and network
 * work runs on [Dispatchers.IO]; results come back as [Load] or plain values.
 */
class MusicRepository(
    private val innerTube: InnerTube,
    private val store: LibraryStore,
    private val downloads: DownloadManager,
    private val localMedia: LocalMediaStore,
    private val listenTogether: ListenTogetherClient,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val homeCache = ConcurrentHashMap<String, CacheEntry<HomePage>>()
    private val lyricsCache = object : LinkedHashMap<String, LyricsResult>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsResult>?): Boolean = size > MAX_LYRICS_CACHE
    }
    private val lyricsLock = Any()
    private val nextCache = ConcurrentHashMap<String, CacheEntry<NextResult>>()

    private val _libraryVersion = MutableStateFlow(0L)
    /** Bumped after every library/download/playlist mutation so screens can refresh cheaply. */
    val libraryVersion: StateFlow<Long> = _libraryVersion.asStateFlow()

    private fun bump() {
        _libraryVersion.value = _libraryVersion.value + 1
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun <T> load(block: suspend () -> T): Load<T> = try {
        Load.Ok(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Load.Err(e.message ?: "Something went wrong", e)
    }

    // ---- catalog browse ----------------------------------------------------------------------

    suspend fun home(force: Boolean = false): Load<HomePage> = load {
        val key = "home"
        val cached = homeCache[key]
        if (!force && cached != null && cached.expiresAt > nowMs()) return@load cached.value
        val page = innerTube.home()
        if (homeCache.size >= MAX_HOME_CACHE) homeCache.clear()
        homeCache[key] = CacheEntry(page, nowMs() + HOME_TTL_MS)
        page
    }

    suspend fun moods(): Load<List<MoodSection>> = load { innerTube.moods() }

    suspend fun moodCategory(params: String): Load<List<BrowseItem>> = load { innerTube.moodCategory(params) }

    suspend fun moodShelves(browseId: String, params: String?): Load<List<BrowseItem>> = load { innerTube.browseGrid(browseId, params) }

    suspend fun album(browseId: String): Load<AlbumPage> = load { innerTube.album(browseId) }

    suspend fun artist(browseId: String): Load<ArtistPage> = load { innerTube.artist(browseId) }

    suspend fun playlist(browseId: String): Load<PlaylistPage> = load { innerTube.playlist(browseId) }

    suspend fun playlistContinuation(token: String): Load<PlaylistContinuation> = load { innerTube.playlistContinuation(token) }

    suspend fun searchAll(query: String): Load<SearchResults> = load {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) SearchResults() else innerTube.searchAll(trimmed)
    }

    suspend fun searchFiltered(query: String, filter: String?): Load<List<BrowseItem>> = load {
        innerTube.searchFiltered(query.trim(), filter)
    }

    suspend fun suggestions(input: String): Load<SearchSuggestions> = load {
        if (input.isBlank()) SearchSuggestions() else innerTube.searchSuggestions(input.trim())
    }

    suspend fun next(videoId: String? = null, playlistId: String? = null, useCache: Boolean = true): Load<NextResult> = load {
        val key = "${videoId.orEmpty()}|${playlistId.orEmpty()}"
        val cached = nextCache[key]
        if (useCache && cached != null && cached.expiresAt > nowMs()) return@load cached.value
        val result = innerTube.next(videoId, playlistId)
        if (nextCache.size >= MAX_NEXT_CACHE) nextCache.clear()
        nextCache[key] = CacheEntry(result, nowMs() + NEXT_TTL_MS)
        result
    }

    suspend fun radio(videoId: String): Load<List<Song>> = load {
        innerTube.next(videoId).items
    }

    /** Lyrics for a track: `/next` exposes the lyrics browse id, then `/browse` returns the lines. */
    suspend fun lyrics(videoId: String): Load<LyricsResult> {
        if (videoId.isBlank()) return Load.Err("No track selected")
        synchronized(lyricsLock) { lyricsCache[videoId] }?.let { return Load.Ok(it) }
        return load {
            val browseId = nextCache[videoId]?.value?.lyricsBrowseId
                ?: innerTube.next(videoId).lyricsBrowseId
            if (browseId.isNullOrBlank()) return@load LyricsResult()
            val result = innerTube.lyrics(browseId)
            synchronized(lyricsLock) { lyricsCache[videoId] = result }
            result
        }
    }

    // ---- saved songs / albums / artists ------------------------------------------------------

    suspend fun savedSongs(): List<Song> = io { store.savedSongs() }

    suspend fun savedSongIds(): Set<String> = io { store.savedSongIds() }

    suspend fun isSongSaved(videoId: String): Boolean = io { store.isSongSaved(videoId) }

    suspend fun setSongSaved(song: Song, saved: Boolean): Boolean = io {
        val changed = if (saved) store.saveSong(song) else store.removeSong(song.videoId)
        if (changed) bump()
        changed
    }

    suspend fun toggleSongSaved(song: Song): Boolean = io {
        val nowSaved = if (store.isSongSaved(song.videoId)) {
            store.removeSong(song.videoId)
            false
        } else {
            store.saveSong(song)
            true
        }
        bump()
        nowSaved
    }

    suspend fun savedAlbums(): List<Song> = io { store.savedAlbums() }

    suspend fun savedAlbumIds(): Set<String> = io { store.savedAlbumIds() }

    suspend fun isAlbumSaved(browseId: String): Boolean = io { store.isAlbumSaved(browseId) }

    suspend fun setAlbumSaved(album: AlbumPage, browseId: String, saved: Boolean): Boolean = io {
        val changed = if (saved) {
            store.saveAlbum(browseId, album.title, album.artist, album.artistId, album.thumbnail, album.year, album.explicit)
        } else {
            store.removeAlbum(browseId)
        }
        if (changed) bump()
        changed
    }

    suspend fun toggleAlbumSaved(album: AlbumPage, browseId: String): Boolean = io {
        val nowSaved = if (store.isAlbumSaved(browseId)) {
            store.removeAlbum(browseId)
            false
        } else {
            store.saveAlbum(browseId, album.title, album.artist, album.artistId, album.thumbnail, album.year, album.explicit)
            true
        }
        bump()
        nowSaved
    }

    /** Saved artists are returned as BrowseItem cards so the UI renders them with the same card. */
    suspend fun savedArtists(): List<BrowseItem> = io {
        store.savedArtists().map { t ->
            BrowseItem(
                kind = com.sivmusic.android.data.model.BrowseKind.ARTIST,
                id = t.id,
                title = t.title,
                subtitle = t.artists.takeIf { it.isNotBlank() },
                thumbnail = t.folder,
            )
        }
    }

    suspend fun savedArtistIds(): Set<String> = io { store.savedArtistIds() }

    suspend fun isArtistSaved(browseId: String): Boolean = io { store.isArtistSaved(browseId) }

    suspend fun toggleArtistSaved(browseId: String, name: String, thumbnail: String?, subscribers: String?): Boolean = io {
        val nowSaved = if (store.isArtistSaved(browseId)) {
            store.removeArtist(browseId)
            false
        } else {
            store.saveArtist(browseId, name, thumbnail, subscribers)
            true
        }
        bump()
        nowSaved
    }

    // ---- local playlists ---------------------------------------------------------------------

    suspend fun playlists(): List<LocalPlaylist> = io { store.localPlaylists() }

    suspend fun playlistById(id: String): LocalPlaylist? = io { store.playlist(id) }

    suspend fun createPlaylist(title: String, description: String? = null, songs: List<Song> = emptyList()): LocalPlaylist = io {
        val created = store.createPlaylist(title.trim().ifEmpty { "New playlist" }, description, songs)
        bump()
        created
    }

    suspend fun updatePlaylist(id: String, title: String, description: String?): Boolean = io {
        val ok = store.updatePlaylist(id, title.trim().ifEmpty { "New playlist" }, description)
        if (ok) bump()
        ok
    }

    suspend fun deletePlaylist(id: String): Boolean = io {
        val ok = store.deletePlaylist(id)
        if (ok) bump()
        ok
    }

    suspend fun addToPlaylist(id: String, songs: List<Song>): Int = io {
        val added = store.addSongsToPlaylist(id, songs)
        if (added > 0) bump()
        added
    }

    suspend fun removeFromPlaylist(id: String, videoId: String): Boolean = io {
        val ok = store.removeSongFromPlaylist(id, videoId)
        if (ok) bump()
        ok
    }

    suspend fun reorderPlaylist(id: String, orderedVideoIds: List<String>): Boolean = io {
        val ok = store.reorderPlaylist(id, orderedVideoIds)
        if (ok) bump()
        ok
    }

    // ---- downloads ---------------------------------------------------------------------------

    val downloadProgress get() = downloads.progress

    suspend fun downloads(): List<DownloadEntry> = io { store.downloads() }

    suspend fun downloadedIds(): Set<String> = io { store.downloadedIds() }

    fun enqueueDownload(song: Song) = downloads.enqueue(song)

    fun enqueueDownloads(songs: List<Song>) = downloads.enqueueAll(songs)

    fun cancelDownload(videoId: String) = downloads.cancel(videoId)

    suspend fun deleteDownload(videoId: String) {
        downloads.delete(videoId).join()
        bump()
    }

    fun localDownloadFile(videoId: String) = downloads.localFile(videoId)

    suspend fun downloadEntry(videoId: String): DownloadEntry? = io { downloads.entry(videoId) }

    // ---- history & search history ------------------------------------------------------------

    suspend fun recordListen(song: Song, msPlayed: Long, completed: Boolean, source: String?) = io {
        store.recordHistory(
            ListenEvent(
                videoId = song.videoId,
                title = song.title,
                artists = song.artists,
                album = song.album,
                albumId = song.albumId,
                durationMs = if (song.durationMs > 0L) song.durationMs else song.durationSeconds * 1000L,
                thumbnail = song.thumbnail,
                playedAt = nowMs(),
                msPlayed = msPlayed.coerceAtLeast(0L),
                completed = completed,
                source = source,
            ),
        )
    }

    suspend fun history(limit: Int = 300): List<HistoryEntry> = io { store.history(limit) }

    suspend fun recentDistinctSongs(limit: Int = 50): List<Song> = io { store.recentDistinctSongs(limit) }

    suspend fun removeHistoryEntry(id: Long): Boolean = io {
        val ok = store.removeHistoryEntry(id)
        bump()
        ok
    }

    suspend fun clearHistory() {
        io { store.clearHistory() }
        bump()
    }

    suspend fun historyGroups(): Load<List<HistoryGroup>> = load {
        innerTube.history()
    }

    suspend fun searchHistory(): List<String> = io { store.searchHistory() }

    suspend fun addSearchQuery(query: String) {
        val q = query.trim()
        if (q.isNotEmpty()) io { store.addSearchQuery(q) }
    }

    suspend fun removeSearchQuery(query: String): Boolean = io { store.removeSearchQuery(query) }

    suspend fun clearSearchHistory() = io { store.clearSearchHistory() }

    // ---- import ------------------------------------------------------------------------------

    fun parseImport(input: String): ImportPlan = PlaylistImporter.parse(input)

    /**
     * Resolve an [ImportPlan] against the network and write the results into the library.
     * Playlist links become local playlists, bare video ids become saved songs and text rows are
     * looked up through search (first song hit). Bounded by [MAX_IMPORT_SONGS].
     */
    suspend fun runImport(plan: ImportPlan): ImportOutcome {
        val created = ArrayList<LocalPlaylist>()
        val errors = ArrayList<String>()
        var libraryAdded = 0
        var skipped = 0
        var processed = 0
        var wrote = false

        try {
        for (playlistId in plan.playlistIds) {
            if (processed >= MAX_IMPORT_SONGS) { skipped++; continue }
            try {
                val page = innerTube.playlist(playlistId)
                val songs = page.songs.take(MAX_IMPORT_SONGS - processed)
                if (songs.isEmpty()) { skipped++; continue }
                wrote = true
                val local = io { store.createPlaylist(page.title.ifBlank { "Imported playlist" }, page.description ?: "Imported from YouTube Music", songs) }
                processed += songs.size
                created += local
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errors += "$playlistId: ${e.message ?: "Could not load playlist"}"
            }
        }

        for (videoId in plan.videoIds) {
            if (processed >= MAX_IMPORT_SONGS) { skipped++; continue }
            try {
                val album = runCatching { innerTube.next(videoId) }.getOrNull()
                val song = album?.let { n -> n.items.firstOrNull { it.videoId == videoId } }
                    ?: Song(videoId = videoId, title = videoId)
                wrote = true
                if (io { store.saveSong(song) }) libraryAdded++
                processed++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errors += "$videoId: ${e.message ?: "Could not save"}"
            }
        }

        for (row in plan.textRows) {
            if (processed >= MAX_IMPORT_SONGS) { skipped++; continue }
            val query = listOfNotNull(row.title, row.artist).joinToString(" ").trim()
            if (query.isEmpty()) { skipped++; continue }
            try {
                val results = innerTube.searchAll(query)
                val hit = results.songs.firstOrNull()?.toSong()
                if (hit == null) { skipped++; continue }
                wrote = true
                if (io { store.saveSong(hit) }) libraryAdded++
                processed++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errors += "$query: ${e.message ?: "Search failed"}"
            }
        }
        } finally {
            if (wrote) bump()
        }
        return ImportOutcome(created, libraryAdded, skipped, errors)
    }

    // ---- local files -------------------------------------------------------------------------

    fun hasLocalAudioPermission(): Boolean = localMedia.hasPermission()

    suspend fun scanLocalFiles(): Int {
        val count = localMedia.scan()
        if (count >= 0) bump()
        return count
    }

    suspend fun localTracks(): List<LocalTrack> = io { localMedia.tracks() }

    fun localCoverUri(track: LocalTrack) = localMedia.coverUri(track)

    suspend fun removeLocalTrack(id: String): Boolean = io {
        val ok = store.removeLocalTrack(id)
        if (ok) bump()
        ok
    }

    // ---- smart mixes -------------------------------------------------------------------------

    suspend fun smartPlaylists(): List<SmartPlaylist> = io { store.smartPlaylists() }

    suspend fun saveSmartPlaylist(id: Long?, name: String, icon: String, rules: SmartRules): Long = io {
        val saved = store.saveSmartPlaylist(id, name.trim().ifEmpty { "Smart mix" }, icon, rules.toJson())
        bump()
        saved
    }

    suspend fun deleteSmartPlaylist(id: Long): Boolean = io {
        val ok = store.deleteSmartPlaylist(id)
        if (ok) bump()
        ok
    }

    fun presets(): List<SmartPreset> = SmartMixes.PRESETS

    /** Join saved songs with history play counts and download state for rule evaluation. */
    suspend fun smartPool(): List<PoolSong> = io {
        val saved = store.savedSongs()
        val events = store.historyEvents(limit = 20000)
        val downloaded = store.downloadedIds()
        val agg = HashMap<String, Pair<Int, Long>>()
        for (e in events) {
            val prev = agg[e.videoId]
            agg[e.videoId] = Pair((prev?.first ?: 0) + 1, maxOf(prev?.second ?: 0L, e.playedAt))
        }
        // Saved rows are ordered newest first; approximate addedAt from position for sorting.
        saved.mapIndexed { index, song ->
            val a = agg[song.videoId]
            PoolSong(
                song = song,
                addedAtMs = saved.size - index.toLong(),
                plays = a?.first ?: 0,
                lastPlayedAtMs = a?.second ?: 0L,
                downloaded = song.videoId in downloaded,
            )
        }
    }

    suspend fun smartMix(rules: SmartRules, seed: Long = nowMs()): List<Song> = SmartMixes.select(smartPool(), rules, nowMs(), seed)

    suspend fun presetMix(key: String, seed: Long = nowMs()): List<Song> {
        val preset = SmartMixes.preset(key) ?: return emptyList()
        return smartMix(preset.rules, seed)
    }

    // ---- stats -------------------------------------------------------------------------------

    suspend fun stats(): StatsOverview = io { StatsEngine.overview(store.historyEvents(limit = 20000)) }

    suspend fun wrapped(year: Int): WrappedSummary? = io {
        StatsEngine.wrapped(store.historyEvents(limit = 20000), year)
    }

    suspend fun wrappedYears(): List<Int> = io {
        StatsEngine.availableYears(store.historyEvents(limit = 20000))
    }

    // ---- listen together ---------------------------------------------------------------------

    val listenConnection get() = listenTogether.connection

    fun listenClient(): ListenTogetherClient = listenTogether

    val listenRoom get() = listenTogether.room

    companion object {
        const val HOME_TTL_MS = 10 * 60 * 1000L
        const val NEXT_TTL_MS = 3 * 60 * 1000L
        const val MAX_HOME_CACHE = 4
        const val MAX_NEXT_CACHE = 16
        const val MAX_LYRICS_CACHE = 24
        const val MAX_IMPORT_SONGS = 500
    }
}
