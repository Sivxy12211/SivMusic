package com.sivmusic.android.data.model

/** A playable YouTube Music track. */
data class Song(
    val videoId: String,
    val title: String,
    val artists: String = "",
    val artistId: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val duration: String? = null,
    val durationMs: Long = 0L,
    val thumbnail: String? = null,
    val isVideo: Boolean = false,
    val isUpload: Boolean = false,
    val isEpisode: Boolean = false,
    val explicit: Boolean = false,
    val year: String? = null,
    val playCount: String? = null,
) {
    /** Duration in seconds parsed from the "3:02" / "1:04:11" display string. */
    val durationSeconds: Int
        get() = parseDuration(duration)

    companion object {
        fun parseDuration(text: String?): Int {
            if (text.isNullOrBlank()) return 0
            val parts = text.trim().split(':')
            if (parts.size !in 1..3) return 0
            var total = 0
            for (p in parts) {
                val n = p.toIntOrNull() ?: return 0
                total = total * 60 + n
            }
            return total
        }
    }
}

/** Turn a display duration string into milliseconds; 0 when unknown. */
fun durationTextToMs(text: String?): Long = Song.parseDuration(text) * 1000L

enum class BrowseKind { SONG, ALBUM, ARTIST, PLAYLIST }

/** A catalog entry rendered as a card: a song, album, artist or playlist. */
data class BrowseItem(
    val kind: BrowseKind,
    /** Song: videoId. Album: `MPRE...` browseId. Artist: `UC...`. Playlist: browseId (`VL...` / `MPLA...`). */
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val duration: String? = null,
    val isVideo: Boolean = false,
    val explicit: Boolean = false,
) {
    fun toSong(): Song = Song(
        videoId = id,
        title = title,
        artists = subtitle.orEmpty(),
        duration = duration,
        durationMs = durationTextToMs(duration),
        thumbnail = thumbnail,
        isVideo = isVideo,
        explicit = explicit,
    )
}

data class HomeChip(val title: String, val params: String)

data class HomeSection(
    val title: String,
    val items: List<BrowseItem> = emptyList(),
    val moreBrowseId: String? = null,
    val moreParams: String? = null,
)

data class HomePage(
    val chips: List<HomeChip> = emptyList(),
    val sections: List<HomeSection> = emptyList(),
    val continuation: String? = null,
)

data class AlbumPage(
    val title: String,
    val artist: String? = null,
    val artistId: String? = null,
    val thumbnail: String? = null,
    val year: String? = null,
    val description: String? = null,
    val playlistId: String? = null,
    val inLibrary: Boolean = false,
    val explicit: Boolean = false,
    val songs: List<Song> = emptyList(),
    val sections: List<HomeSection> = emptyList(),
)

data class PlaylistPage(
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val description: String? = null,
    val owned: Boolean = false,
    val collaborative: Boolean = false,
    val explicit: Boolean = false,
    val songs: List<Song> = emptyList(),
    val continuation: String? = null,
    val suggestionsToken: String? = null,
)

data class PlaylistContinuation(
    val songs: List<Song> = emptyList(),
    val continuation: String? = null,
)

data class ArtistPage(
    val name: String,
    val description: String? = null,
    val thumbnail: String? = null,
    val avatar: String? = null,
    val channelId: String? = null,
    val subscribed: Boolean = false,
    val subscribers: String? = null,
    val monthlyListeners: String? = null,
    val radioPlaylistId: String? = null,
    val topSongs: List<Song> = emptyList(),
    val topSongsId: String? = null,
    val sections: List<HomeSection> = emptyList(),
)

data class SearchResults(
    val top: List<BrowseItem> = emptyList(),
    val songs: List<BrowseItem> = emptyList(),
    val albums: List<BrowseItem> = emptyList(),
    val artists: List<BrowseItem> = emptyList(),
    val playlists: List<BrowseItem> = emptyList(),
)

data class QuerySuggestion(val text: String, val history: Boolean = false)

data class SearchSuggestions(
    val queries: List<QuerySuggestion> = emptyList(),
    val items: List<BrowseItem> = emptyList(),
)

data class NextResult(
    val items: List<Song> = emptyList(),
    val continuation: String? = null,
    val lyricsBrowseId: String? = null,
    val automixPlaylistId: String? = null,
)

data class HistoryGroup(val title: String, val items: List<Song> = emptyList())

data class MoodTile(val title: String, val params: String, val colorHex: String = "#50E8C0")

data class MoodSection(val title: String, val items: List<MoodTile> = emptyList())

data class LyricsLine(val timeMs: Long, val text: String)

data class LyricsResult(
    val lines: List<LyricsLine> = emptyList(),
    val plain: String? = null,
    val footer: String? = null,
    val source: String = "youtube",
) {
    val isSynced: Boolean get() = lines.isNotEmpty()
}

/** A stream resolved from InnerTube `/player`, playable by ExoPlayer. */
data class ResolvedStream(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val itag: Int,
    val isHls: Boolean = false,
    val durationMs: Long = 0L,
    val loudnessDb: Double? = null,
    val title: String? = null,
    val author: String? = null,
    val isLive: Boolean = false,
    val isVideo: Boolean = false,
    val thumbnail: String? = null,
)
