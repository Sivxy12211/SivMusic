package com.sivmusic.android.data.model

import org.json.JSONObject

/** JSON round-trips for [Song] so playlists and downloads keep a full snapshot offline. */
object SongJson {
    fun toJson(song: Song): JSONObject = JSONObject().apply {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artists", song.artists)
        song.artistId?.let { put("artistId", it) }
        song.album?.let { put("album", it) }
        song.albumId?.let { put("albumId", it) }
        song.duration?.let { put("duration", it) }
        put("durationMs", song.durationMs)
        song.thumbnail?.let { put("thumbnail", it) }
        put("isVideo", song.isVideo)
        put("isUpload", song.isUpload)
        put("isEpisode", song.isEpisode)
        put("explicit", song.explicit)
        song.year?.let { put("year", it) }
        song.playCount?.let { put("playCount", it) }
    }

    fun toString(song: Song): String = toJson(song).toString()

    fun fromJson(raw: String?): Song? {
        if (raw.isNullOrBlank()) return null
        return try {
            fromJson(JSONObject(raw))
        } catch (_: Throwable) {
            null
        }
    }

    fun fromJson(o: JSONObject): Song? {
        val id = o.optString("videoId").takeIf { it.isNotEmpty() } ?: return null
        return Song(
            videoId = id,
            title = o.optString("title"),
            artists = o.optString("artists"),
            artistId = o.optString("artistId").takeIf { it.isNotEmpty() && !o.isNull("artistId") },
            album = o.optString("album").takeIf { it.isNotEmpty() && !o.isNull("album") },
            albumId = o.optString("albumId").takeIf { it.isNotEmpty() && !o.isNull("albumId") },
            duration = o.optString("duration").takeIf { it.isNotEmpty() && !o.isNull("duration") },
            durationMs = o.optLong("durationMs", 0L),
            thumbnail = o.optString("thumbnail").takeIf { it.isNotEmpty() && !o.isNull("thumbnail") },
            isVideo = o.optBoolean("isVideo", false),
            isUpload = o.optBoolean("isUpload", false),
            isEpisode = o.optBoolean("isEpisode", false),
            explicit = o.optBoolean("explicit", false),
            year = o.optString("year").takeIf { it.isNotEmpty() && !o.isNull("year") },
            playCount = o.optString("playCount").takeIf { it.isNotEmpty() && !o.isNull("playCount") },
        )
    }
}

/** A saved local playlist (owned by the user or mirrored) with its ordered songs. */
data class LocalPlaylist(
    val id: String,
    val title: String,
    val description: String? = null,
    val thumbnail: String? = null,
    val owned: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val songs: List<Song> = emptyList(),
)

data class DownloadEntry(
    val videoId: String,
    val title: String,
    val artists: String,
    val album: String?,
    val albumId: String?,
    val durationMs: Long,
    val thumbnail: String?,
    val filePath: String,
    val fileSize: Long,
    val mime: String,
    val bitrate: Int,
    val downloadedAt: Long,
) {
    fun toSong(): Song = Song(
        videoId = videoId,
        title = title,
        artists = artists,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        thumbnail = thumbnail,
    )
}

data class HistoryEntry(
    val id: Long,
    val videoId: String,
    val title: String,
    val artists: String,
    val album: String?,
    val albumId: String?,
    val durationMs: Long,
    val thumbnail: String?,
    val playedAt: Long,
    val msPlayed: Long,
    val completed: Boolean,
    val source: String?,
) {
    fun toSong(): Song = Song(
        videoId = videoId,
        title = title,
        artists = artists,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        thumbnail = thumbnail,
    )
}

data class LocalTrack(
    val id: String,
    val uri: String,
    val title: String,
    val artists: String,
    val album: String?,
    val albumId: String?,
    val durationMs: Long,
    val trackNo: Int,
    val fileName: String,
    val folder: String?,
    val addedAt: Long,
) {
    fun toSong(): Song = Song(
        videoId = LOCAL_PREFIX + id,
        title = title,
        artists = artists,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        thumbnail = null,
    )

    companion object {
        const val LOCAL_PREFIX = "local:"
        fun isLocalId(videoId: String): Boolean = videoId.startsWith(LOCAL_PREFIX)
        fun localId(videoId: String): String = videoId.removePrefix(LOCAL_PREFIX)
    }
}

data class SmartPlaylist(
    val id: Long,
    val name: String,
    val icon: String,
    val rulesJson: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A single listen event used by Stats / Wrapped. */
data class ListenEvent(
    val videoId: String,
    val title: String,
    val artists: String,
    val album: String?,
    val albumId: String?,
    val durationMs: Long,
    val thumbnail: String?,
    val playedAt: Long,
    val msPlayed: Long,
    val completed: Boolean,
    val source: String?,
)
