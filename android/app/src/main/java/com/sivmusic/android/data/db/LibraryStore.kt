package com.sivmusic.android.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sivmusic.android.data.model.DownloadEntry
import com.sivmusic.android.data.model.HistoryEntry
import com.sivmusic.android.data.model.ListenEvent
import com.sivmusic.android.data.model.LocalPlaylist
import com.sivmusic.android.data.model.LocalTrack
import com.sivmusic.android.data.model.SmartPlaylist
import com.sivmusic.android.data.model.Song
import com.sivmusic.android.data.model.SongJson
import java.util.UUID

/**
 * Blocking DAO over [SivDatabase]. Every call is synchronous; callers (MusicRepository) wrap it in
 * `Dispatchers.IO`. All SQL is parameterized.
 */
class LibraryStore(private val db: SivDatabase) {

    companion object {
        const val LOCAL_PLAYLIST_PREFIX = "local:"
        const val SAVED_SONGS_ID = "local:saved-songs"
        const val MAX_HISTORY = 5000
        const val MAX_SEARCH_HISTORY = 50
    }

    // ---- saved songs -------------------------------------------------------------------------

    fun savedSongs(limit: Int = 2000): List<Song> = db.read { d ->
        d.rawQuery(
            "SELECT * FROM library_songs ORDER BY added_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            val out = ArrayList<Song>(c.count)
            while (c.moveToNext()) out += c.toLibrarySong()
            out
        }
    }

    fun savedSongIds(): Set<String> = db.read { d ->
        d.rawQuery("SELECT video_id FROM library_songs", null).use { c ->
            val out = HashSet<String>(c.count)
            while (c.moveToNext()) c.str("video_id")?.let(out::add)
            out
        }
    }

    fun isSongSaved(videoId: String): Boolean = db.read { d ->
        d.rawQuery("SELECT 1 FROM library_songs WHERE video_id = ? LIMIT 1", arrayOf(videoId)).use { it.moveToFirst() }
    }

    fun saveSong(song: Song, now: Long = System.currentTimeMillis()): Boolean = db.write { d ->
        val cv = ContentValues().apply {
            put("video_id", song.videoId)
            put("title", song.title)
            put("artists", song.artists)
            put("artist_id", song.artistId)
            put("album", song.album)
            put("album_id", song.albumId)
            put("duration", song.duration)
            put("duration_ms", song.durationMs)
            put("thumbnail", song.thumbnail)
            putBool("is_video", song.isVideo)
            putBool("is_upload", song.isUpload)
            putBool("is_episode", song.isEpisode)
            putBool("explicit", song.explicit)
            put("year", song.year)
            put("play_count", song.playCount)
            put("added_at", now)
        }
        d.insertWithOnConflict("library_songs", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    fun removeSong(videoId: String): Boolean = db.write { d ->
        d.delete("library_songs", "video_id = ?", arrayOf(videoId)) > 0
    }

    private fun android.database.Cursor.toLibrarySong(): Song = Song(
        videoId = strOr("video_id"),
        title = strOr("title"),
        artists = strOr("artists"),
        artistId = str("artist_id"),
        album = str("album"),
        albumId = str("album_id"),
        duration = str("duration"),
        durationMs = longOr("duration_ms"),
        thumbnail = str("thumbnail"),
        isVideo = bool("is_video"),
        isUpload = bool("is_upload"),
        isEpisode = bool("is_episode"),
        explicit = bool("explicit"),
        year = str("year"),
        playCount = str("play_count"),
    )

    // ---- saved albums ------------------------------------------------------------------------

    fun savedAlbums(): List<Song> = db.read { d ->
        d.rawQuery("SELECT * FROM library_albums ORDER BY added_at DESC", null).use { c ->
            val out = ArrayList<Song>(c.count)
            while (c.moveToNext()) {
                // Albums are returned as Song-shaped cards; videoId holds the browse id, isVideo marks a container.
                out += Song(
                    videoId = c.strOr("browse_id"),
                    title = c.strOr("title"),
                    artists = c.strOr("artist"),
                    artistId = c.str("artist_id"),
                    thumbnail = c.str("thumbnail"),
                    year = c.str("year"),
                    explicit = c.bool("explicit"),
                    isVideo = true,
                )
            }
            out
        }
    }

    fun savedAlbumIds(): Set<String> = db.read { d ->
        d.rawQuery("SELECT browse_id FROM library_albums", null).use { c ->
            val out = HashSet<String>(c.count)
            while (c.moveToNext()) c.str("browse_id")?.let(out::add)
            out
        }
    }

    fun isAlbumSaved(browseId: String): Boolean = db.read { d ->
        d.rawQuery("SELECT 1 FROM library_albums WHERE browse_id = ? LIMIT 1", arrayOf(browseId)).use { it.moveToFirst() }
    }

    fun saveAlbum(browseId: String, title: String, artist: String?, artistId: String?, thumbnail: String?, year: String?, explicit: Boolean, now: Long = System.currentTimeMillis()): Boolean = db.write { d ->
        val cv = ContentValues().apply {
            put("browse_id", browseId)
            put("title", title)
            put("artist", artist)
            put("artist_id", artistId)
            put("thumbnail", thumbnail)
            put("year", year)
            putBool("explicit", explicit)
            put("added_at", now)
        }
        d.insertWithOnConflict("library_albums", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    fun removeAlbum(browseId: String): Boolean = db.write { d ->
        d.delete("library_albums", "browse_id = ?", arrayOf(browseId)) > 0
    }

    // ---- saved artists -----------------------------------------------------------------------

    fun savedArtists(): List<LocalTrack> = db.read { d ->
        d.rawQuery("SELECT * FROM library_artists ORDER BY added_at DESC", null).use { c ->
            val out = ArrayList<LocalTrack>(c.count)
            while (c.moveToNext()) {
                out += LocalTrack(
                    id = c.strOr("browse_id"),
                    uri = "",
                    title = c.strOr("name"),
                    artists = c.str("subscribers").orEmpty(),
                    album = null,
                    albumId = null,
                    durationMs = 0L,
                    trackNo = 0,
                    fileName = "",
                    folder = c.str("thumbnail"),
                    addedAt = c.longOr("added_at"),
                )
            }
            out
        }
    }

    fun savedArtistIds(): Set<String> = db.read { d ->
        d.rawQuery("SELECT browse_id FROM library_artists", null).use { c ->
            val out = HashSet<String>(c.count)
            while (c.moveToNext()) c.str("browse_id")?.let(out::add)
            out
        }
    }

    fun isArtistSaved(browseId: String): Boolean = db.read { d ->
        d.rawQuery("SELECT 1 FROM library_artists WHERE browse_id = ? LIMIT 1", arrayOf(browseId)).use { it.moveToFirst() }
    }

    fun saveArtist(browseId: String, name: String, thumbnail: String?, subscribers: String?, now: Long = System.currentTimeMillis()): Boolean = db.write { d ->
        val cv = ContentValues().apply {
            put("browse_id", browseId)
            put("name", name)
            put("thumbnail", thumbnail)
            put("subscribers", subscribers)
            put("added_at", now)
        }
        d.insertWithOnConflict("library_artists", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    fun removeArtist(browseId: String): Boolean = db.write { d ->
        d.delete("library_artists", "browse_id = ?", arrayOf(browseId)) > 0
    }

    // ---- playlists ---------------------------------------------------------------------------

    fun localPlaylists(): List<LocalPlaylist> = db.read { d ->
        val out = ArrayList<LocalPlaylist>()
        d.rawQuery("SELECT * FROM playlists ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) {
                val id = c.strOr("id")
                out += LocalPlaylist(
                    id = id,
                    title = c.strOr("title"),
                    description = c.str("description"),
                    thumbnail = c.str("thumbnail"),
                    owned = c.bool("owned"),
                    createdAt = c.longOr("created_at"),
                    updatedAt = c.longOr("updated_at"),
                    songs = playlistSongs(d, id),
                )
            }
        }
        out
    }

    fun playlist(id: String): LocalPlaylist? = db.read { d ->
        d.rawQuery("SELECT * FROM playlists WHERE id = ? LIMIT 1", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return@use null
            LocalPlaylist(
                id = c.strOr("id"),
                title = c.strOr("title"),
                description = c.str("description"),
                thumbnail = c.str("thumbnail"),
                owned = c.bool("owned"),
                createdAt = c.longOr("created_at"),
                updatedAt = c.longOr("updated_at"),
                songs = playlistSongs(d, id),
            )
        }
    }

    fun createPlaylist(title: String, description: String? = null, songs: List<Song> = emptyList(), now: Long = System.currentTimeMillis()): LocalPlaylist = db.write { d ->
        val id = LOCAL_PLAYLIST_PREFIX + UUID.randomUUID().toString()
        val cv = ContentValues().apply {
            put("id", id)
            put("title", title)
            put("description", description)
            put("thumbnail", songs.firstOrNull()?.thumbnail)
            putBool("owned", true)
            put("created_at", now)
            put("updated_at", now)
        }
        d.insertOrThrow("playlists", null, cv)
        songs.forEachIndexed { index, song -> insertPlaylistSong(d, id, song, index, now) }
        LocalPlaylist(id, title, description, songs.firstOrNull()?.thumbnail, true, now, now, songs)
    }

    fun updatePlaylist(id: String, title: String, description: String?, now: Long = System.currentTimeMillis()): Boolean = db.write { d ->
        val cv = ContentValues().apply {
            put("title", title)
            put("description", description)
            put("updated_at", now)
        }
        d.update("playlists", cv, "id = ?", arrayOf(id)) > 0
    }

    fun deletePlaylist(id: String): Boolean = db.write { d ->
        d.delete("playlists", "id = ?", arrayOf(id)) > 0
    }

    fun addSongsToPlaylist(id: String, songs: List<Song>, now: Long = System.currentTimeMillis()): Int = db.write { d ->
        var maxPos = -1
        d.rawQuery("SELECT COALESCE(MAX(position), -1) FROM playlist_songs WHERE playlist_id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) maxPos = c.getInt(0)
        }
        var added = 0
        for (song in songs) {
            val next = maxPos + 1
            val cv = ContentValues().apply {
                put("playlist_id", id)
                put("video_id", song.videoId)
                put("position", next)
                put("added_at", now)
                put("song_json", SongJson.toString(song))
            }
            val row = d.insertWithOnConflict("playlist_songs", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            if (row != -1L) {
                maxPos = next
                added++
            }
        }
        if (added > 0) touchPlaylist(d, id, now)
        added
    }

    fun removeSongFromPlaylist(id: String, videoId: String, now: Long = System.currentTimeMillis()): Boolean = db.write { d ->
        val removed = d.delete("playlist_songs", "playlist_id = ? AND video_id = ?", arrayOf(id, videoId)) > 0
        if (removed) {
            renumber(d, id)
            touchPlaylist(d, id, now)
        }
        removed
    }

    fun reorderPlaylist(id: String, orderedVideoIds: List<String>, now: Long = System.currentTimeMillis()): Boolean = db.write { d ->
        orderedVideoIds.forEachIndexed { index, videoId ->
            val cv = ContentValues().apply { put("position", index) }
            d.update("playlist_songs", cv, "playlist_id = ? AND video_id = ?", arrayOf(id, videoId))
        }
        touchPlaylist(d, id, now)
        true
    }

    private fun renumber(d: SQLiteDatabase, playlistId: String) {
        val ids = ArrayList<String>()
        d.rawQuery("SELECT video_id FROM playlist_songs WHERE playlist_id = ? ORDER BY position ASC", arrayOf(playlistId)).use { c ->
            while (c.moveToNext()) c.str("video_id")?.let(ids::add)
        }
        ids.forEachIndexed { index, videoId ->
            d.execSQL("UPDATE playlist_songs SET position = ? WHERE playlist_id = ? AND video_id = ?", arrayOf<Any?>(index, playlistId, videoId))
        }
    }

    private fun touchPlaylist(d: SQLiteDatabase, id: String, now: Long) {
        d.update("playlists", ContentValues().apply { put("updated_at", now) }, "id = ?", arrayOf(id))
        val cover = d.rawQuery(
            "SELECT song_json FROM playlist_songs WHERE playlist_id = ? ORDER BY position ASC LIMIT 1",
            arrayOf(id),
        ).use { c -> if (c.moveToFirst()) c.str("song_json") else null }
        val thumb = cover?.let { SongJson.fromJson(it)?.thumbnail }
        if (thumb != null) {
            d.update("playlists", ContentValues().apply { put("thumbnail", thumb) }, "id = ?", arrayOf(id))
        }
    }

    private fun insertPlaylistSong(d: SQLiteDatabase, playlistId: String, song: Song, position: Int, now: Long) {
        val cv = ContentValues().apply {
            put("playlist_id", playlistId)
            put("video_id", song.videoId)
            put("position", position)
            put("added_at", now)
            put("song_json", SongJson.toString(song))
        }
        d.insertWithOnConflict("playlist_songs", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun playlistSongs(d: SQLiteDatabase, playlistId: String): List<Song> =
        d.rawQuery("SELECT song_json FROM playlist_songs WHERE playlist_id = ? ORDER BY position ASC", arrayOf(playlistId)).use { c ->
            val out = ArrayList<Song>(c.count)
            while (c.moveToNext()) SongJson.fromJson(c.str("song_json"))?.let(out::add)
            out
        }

    // ---- downloads ---------------------------------------------------------------------------

    fun downloads(): List<DownloadEntry> = db.read { d ->
        d.rawQuery("SELECT * FROM downloads ORDER BY downloaded_at DESC", null).use { c ->
            val out = ArrayList<DownloadEntry>(c.count)
            while (c.moveToNext()) out += c.toDownload()
            out
        }
    }

    fun download(videoId: String): DownloadEntry? = db.read { d ->
        d.rawQuery("SELECT * FROM downloads WHERE video_id = ? LIMIT 1", arrayOf(videoId)).use { c ->
            if (c.moveToFirst()) c.toDownload() else null
        }
    }

    fun downloadedIds(): Set<String> = db.read { d ->
        d.rawQuery("SELECT video_id FROM downloads", null).use { c ->
            val out = HashSet<String>(c.count)
            while (c.moveToNext()) c.str("video_id")?.let(out::add)
            out
        }
    }

    fun putDownload(entry: DownloadEntry): Boolean = db.write { d ->
        val cv = ContentValues().apply {
            put("video_id", entry.videoId)
            put("title", entry.title)
            put("artists", entry.artists)
            put("album", entry.album)
            put("album_id", entry.albumId)
            put("duration_ms", entry.durationMs)
            put("thumbnail", entry.thumbnail)
            put("file_path", entry.filePath)
            put("file_size", entry.fileSize)
            put("mime", entry.mime)
            put("bitrate", entry.bitrate)
            put("downloaded_at", entry.downloadedAt)
        }
        d.insertWithOnConflict("downloads", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    fun deleteDownload(videoId: String): Boolean = db.write { d ->
        d.delete("downloads", "video_id = ?", arrayOf(videoId)) > 0
    }

    private fun android.database.Cursor.toDownload(): DownloadEntry = DownloadEntry(
        videoId = strOr("video_id"),
        title = strOr("title"),
        artists = strOr("artists"),
        album = str("album"),
        albumId = str("album_id"),
        durationMs = longOr("duration_ms"),
        thumbnail = str("thumbnail"),
        filePath = strOr("file_path"),
        fileSize = longOr("file_size"),
        mime = strOr("mime", "audio/mp4"),
        bitrate = intOr("bitrate"),
        downloadedAt = longOr("downloaded_at"),
    )

    // ---- history -----------------------------------------------------------------------------

    fun recordHistory(event: ListenEvent): Long = db.write { d ->
        val cv = ContentValues().apply {
            put("video_id", event.videoId)
            put("title", event.title)
            put("artists", event.artists)
            put("album", event.album)
            put("album_id", event.albumId)
            put("duration_ms", event.durationMs)
            put("thumbnail", event.thumbnail)
            put("played_at", event.playedAt)
            put("ms_played", event.msPlayed)
            putBool("completed", event.completed)
            put("source", event.source)
        }
        val id = d.insert("history", null, cv)
        // Bound the history table to the newest MAX_HISTORY rows.
        d.execSQL(
            "DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY played_at DESC LIMIT ?)",
            arrayOf(MAX_HISTORY),
        )
        id
    }

    fun history(limit: Int = 300): List<HistoryEntry> = db.read { d ->
        d.rawQuery("SELECT * FROM history ORDER BY played_at DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            val out = ArrayList<HistoryEntry>(c.count)
            while (c.moveToNext()) out += c.toHistory()
            out
        }
    }

    fun recentDistinctSongs(limit: Int = 50): List<Song> = db.read { d ->
        d.rawQuery(
            """SELECT video_id, title, artists, album, album_id, duration_ms, thumbnail, MAX(played_at) AS last_at
               FROM history GROUP BY video_id ORDER BY last_at DESC LIMIT ?""",
            arrayOf(limit.toString()),
        ).use { c ->
            val out = ArrayList<Song>(c.count)
            while (c.moveToNext()) {
                out += Song(
                    videoId = c.strOr("video_id"),
                    title = c.strOr("title"),
                    artists = c.strOr("artists"),
                    album = c.str("album"),
                    albumId = c.str("album_id"),
                    durationMs = c.longOr("duration_ms"),
                    thumbnail = c.str("thumbnail"),
                )
            }
            out
        }
    }

    fun historyEvents(sinceMs: Long = 0L, limit: Int = 20000): List<ListenEvent> = db.read { d ->
        d.rawQuery(
            "SELECT * FROM history WHERE played_at >= ? ORDER BY played_at ASC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString()),
        ).use { c ->
            val out = ArrayList<ListenEvent>(c.count)
            while (c.moveToNext()) {
                out += ListenEvent(
                    videoId = c.strOr("video_id"),
                    title = c.strOr("title"),
                    artists = c.strOr("artists"),
                    album = c.str("album"),
                    albumId = c.str("album_id"),
                    durationMs = c.longOr("duration_ms"),
                    thumbnail = c.str("thumbnail"),
                    playedAt = c.longOr("played_at"),
                    msPlayed = c.longOr("ms_played"),
                    completed = c.bool("completed"),
                    source = c.str("source"),
                )
            }
            out
        }
    }

    fun clearHistory(): Int = db.write { it.delete("history", null, null) }

    fun removeHistoryEntry(id: Long): Boolean = db.write { it.delete("history", "id = ?", arrayOf(id.toString())) > 0 }

    private fun android.database.Cursor.toHistory(): HistoryEntry = HistoryEntry(
        id = longOr("id"),
        videoId = strOr("video_id"),
        title = strOr("title"),
        artists = strOr("artists"),
        album = str("album"),
        albumId = str("album_id"),
        durationMs = longOr("duration_ms"),
        thumbnail = str("thumbnail"),
        playedAt = longOr("played_at"),
        msPlayed = longOr("ms_played"),
        completed = bool("completed"),
        source = str("source"),
    )

    // ---- search history ----------------------------------------------------------------------

    fun addSearchQuery(query: String, now: Long = System.currentTimeMillis()): Unit = db.write { d ->
        val q = query.trim()
        if (q.isEmpty()) return@write
        val cv = ContentValues().apply {
            put("query", q)
            put("searched_at", now)
        }
        d.insertWithOnConflict("search_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        d.execSQL(
            "DELETE FROM search_history WHERE query NOT IN (SELECT query FROM search_history ORDER BY searched_at DESC LIMIT ?)",
            arrayOf(MAX_SEARCH_HISTORY),
        )
    }

    fun searchHistory(): List<String> = db.read { d ->
        d.rawQuery("SELECT query FROM search_history ORDER BY searched_at DESC LIMIT ?", arrayOf(MAX_SEARCH_HISTORY.toString())).use { c ->
            val out = ArrayList<String>(c.count)
            while (c.moveToNext()) c.str("query")?.let(out::add)
            out
        }
    }

    fun removeSearchQuery(query: String): Boolean = db.write { it.delete("search_history", "query = ?", arrayOf(query)) > 0 }
    fun clearSearchHistory(): Int = db.write { it.delete("search_history", null, null) }

    // ---- local tracks ------------------------------------------------------------------------

    fun localTracks(): List<LocalTrack> = db.read { d ->
        d.rawQuery("SELECT * FROM local_tracks ORDER BY artists COLLATE NOCASE, album COLLATE NOCASE, track_no ASC", null).use { c ->
            val out = ArrayList<LocalTrack>(c.count)
            while (c.moveToNext()) out += c.toLocalTrack()
            out
        }
    }

    fun localTrack(id: String): LocalTrack? = db.read { d ->
        d.rawQuery("SELECT * FROM local_tracks WHERE id = ? LIMIT 1", arrayOf(id)).use { c ->
            if (c.moveToFirst()) c.toLocalTrack() else null
        }
    }

    fun upsertLocalTracks(tracks: List<LocalTrack>): Int = db.write { d ->
        var count = 0
        for (t in tracks) {
            val cv = ContentValues().apply {
                put("id", t.id)
                put("uri", t.uri)
                put("title", t.title)
                put("artists", t.artists)
                put("album", t.album)
                put("album_id", t.albumId)
                put("duration_ms", t.durationMs)
                put("track_no", t.trackNo)
                put("file_name", t.fileName)
                put("folder", t.folder)
                put("added_at", t.addedAt)
            }
            if (d.insertWithOnConflict("local_tracks", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L) count++
        }
        count
    }

    fun removeLocalTrack(id: String): Boolean = db.write { it.delete("local_tracks", "id = ?", arrayOf(id)) > 0 }

    fun clearLocalTracks(): Int = db.write { it.delete("local_tracks", null, null) }

    private fun android.database.Cursor.toLocalTrack(): LocalTrack = LocalTrack(
        id = strOr("id"),
        uri = strOr("uri"),
        title = strOr("title"),
        artists = strOr("artists"),
        album = str("album"),
        albumId = str("album_id"),
        durationMs = longOr("duration_ms"),
        trackNo = intOr("track_no"),
        fileName = strOr("file_name"),
        folder = str("folder"),
        addedAt = longOr("added_at"),
    )

    // ---- smart playlists ---------------------------------------------------------------------

    fun smartPlaylists(): List<SmartPlaylist> = db.read { d ->
        d.rawQuery("SELECT * FROM smart_playlists ORDER BY name COLLATE NOCASE ASC", null).use { c ->
            val out = ArrayList<SmartPlaylist>(c.count)
            while (c.moveToNext()) {
                out += SmartPlaylist(
                    id = c.longOr("id"),
                    name = c.strOr("name"),
                    icon = c.strOr("icon", "sparkles"),
                    rulesJson = c.strOr("rules_json", "{}"),
                    createdAt = c.longOr("created_at"),
                    updatedAt = c.longOr("updated_at"),
                )
            }
            out
        }
    }

    fun smartPlaylist(id: Long): SmartPlaylist? = smartPlaylists().firstOrNull { it.id == id }

    fun saveSmartPlaylist(id: Long?, name: String, icon: String, rulesJson: String, now: Long = System.currentTimeMillis()): Long = db.write { d ->
        if (id == null || id <= 0L) {
            val cv = ContentValues().apply {
                put("name", name)
                put("icon", icon)
                put("rules_json", rulesJson)
                put("created_at", now)
                put("updated_at", now)
            }
            d.insertOrThrow("smart_playlists", null, cv)
        } else {
            val cv = ContentValues().apply {
                put("name", name)
                put("icon", icon)
                put("rules_json", rulesJson)
                put("updated_at", now)
            }
            d.update("smart_playlists", cv, "id = ?", arrayOf(id.toString()))
            id
        }
    }

    fun deleteSmartPlaylist(id: Long): Boolean = db.write { it.delete("smart_playlists", "id = ?", arrayOf(id.toString())) > 0 }

    // ---- key/value ---------------------------------------------------------------------------

    fun kvGet(key: String): String? = db.read { d ->
        d.rawQuery("SELECT value FROM kv WHERE key = ? LIMIT 1", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.str("value") else null
        }
    }

    fun kvPut(key: String, value: String): Unit = db.write { d ->
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        d.insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun kvDelete(key: String): Unit = db.write { it.delete("kv", "key = ?", arrayOf(key)) }
}
