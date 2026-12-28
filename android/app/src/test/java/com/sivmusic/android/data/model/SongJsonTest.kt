package com.sivmusic.android.data.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongJsonTest {

    private val fullSong = Song(
        videoId = "vid12345678",
        title = "Title",
        artists = "Artist A, Artist B",
        artistId = "UC1",
        album = "Album",
        albumId = "MPRE1",
        duration = "3:02",
        durationMs = 182000L,
        thumbnail = "https://img/x.jpg",
        isVideo = true,
        isUpload = true,
        isEpisode = true,
        explicit = true,
        year = "2001",
        playCount = "1,234",
    )

    private val minimalSong = Song(videoId = "v", title = "T")

    // --- 1. SongJson round trips ---

    @Test
    fun fullSong_roundTripsThroughStringAndJsonObject() {
        val raw = SongJson.toString(fullSong)
        assertEquals(fullSong, SongJson.fromJson(raw))

        val json = SongJson.toJson(fullSong)
        assertEquals(fullSong, SongJson.fromJson(json))
    }

    @Test
    fun fullSong_toJsonContainsExpectedFields() {
        val json = SongJson.toJson(fullSong)

        assertEquals("vid12345678", json.getString("videoId"))
        assertEquals("Title", json.getString("title"))
        assertEquals("Artist A, Artist B", json.getString("artists"))
        assertEquals("UC1", json.getString("artistId"))
        assertEquals("Album", json.getString("album"))
        assertEquals("MPRE1", json.getString("albumId"))
        assertEquals("3:02", json.getString("duration"))
        assertEquals(182000L, json.getLong("durationMs"))
        assertEquals("https://img/x.jpg", json.getString("thumbnail"))
        assertTrue(json.getBoolean("isVideo"))
        assertTrue(json.getBoolean("isUpload"))
        assertTrue(json.getBoolean("isEpisode"))
        assertTrue(json.getBoolean("explicit"))
        assertEquals("2001", json.getString("year"))
        assertEquals("1,234", json.getString("playCount"))
    }

    @Test
    fun minimalSong_roundTripsThroughStringAndJsonObject() {
        val raw = SongJson.toString(minimalSong)
        assertEquals(minimalSong, SongJson.fromJson(raw))

        val json = SongJson.toJson(minimalSong)
        assertEquals(minimalSong, SongJson.fromJson(json))
    }

    @Test
    fun minimalSong_toJsonOmitsOptionalKeysAndUsesDefaults() {
        val json = SongJson.toJson(minimalSong)

        assertEquals("v", json.getString("videoId"))
        assertEquals("T", json.getString("title"))
        assertEquals("", json.getString("artists"))
        assertEquals(0L, json.getLong("durationMs"))
        assertFalse(json.getBoolean("isVideo"))
        assertFalse(json.getBoolean("isUpload"))
        assertFalse(json.getBoolean("isEpisode"))
        assertFalse(json.getBoolean("explicit"))

        for (key in listOf("artistId", "album", "albumId", "duration", "thumbnail", "year", "playCount")) {
            assertFalse("unexpected key: $key", json.has(key))
        }
    }

    @Test
    fun explicitJsonNulls_parseToNullOptionalFields() {
        val raw = """{"videoId":"v","title":"T","album":null,"year":null,"duration":null,"playCount":null,"artistId":null,"albumId":null,"thumbnail":null}"""

        val song = SongJson.fromJson(raw)
        assertNotNull(song)
        song!!
        assertEquals("v", song.videoId)
        assertEquals("T", song.title)
        assertNull(song.album)
        assertNull(song.year)
        assertNull(song.duration)
        assertNull(song.playCount)
        assertNull(song.artistId)
        assertNull(song.albumId)
        assertNull(song.thumbnail)
    }

    @Test
    fun emptyStrings_parseToNullOptionalFields() {
        val raw = """{"videoId":"v","title":"T","album":"","year":"","duration":"","playCount":"","artistId":"","albumId":"","thumbnail":""}"""

        val song = SongJson.fromJson(raw)
        assertNotNull(song)
        song!!
        assertNull(song.album)
        assertNull(song.year)
        assertNull(song.duration)
        assertNull(song.playCount)
        assertNull(song.artistId)
        assertNull(song.albumId)
        assertNull(song.thumbnail)
    }

    @Test
    fun missingOptionalKeys_parseToNullOptionalFields() {
        val song = SongJson.fromJson("""{"videoId":"v","title":"T"}""")
        assertNotNull(song)
        song!!
        assertNull(song.album)
        assertNull(song.year)
        assertNull(song.duration)
        assertNull(song.playCount)
        assertNull(song.artistId)
        assertNull(song.albumId)
        assertNull(song.thumbnail)
        assertEquals("", song.artists)
        assertEquals(0L, song.durationMs)
        assertFalse(song.isVideo)
        assertFalse(song.isUpload)
        assertFalse(song.isEpisode)
        assertFalse(song.explicit)
    }

    @Test
    fun unknownFields_areIgnored() {
        val raw = """{"videoId":"v","title":"T","bogus":123,"extra":{"a":1}}"""

        val song = SongJson.fromJson(raw)
        assertNotNull(song)
        song!!
        assertEquals("v", song.videoId)
        assertEquals("T", song.title)
    }

    @Test
    fun missingOrEmptyVideoId_returnsNull() {
        assertNull(SongJson.fromJson("{}"))
        assertNull(SongJson.fromJson("""{"title":"T"}"""))
        assertNull(SongJson.fromJson("""{"videoId":""}"""))
    }

    @Test
    fun nullBlankInvalidOrNonObjectRaw_returnsNull() {
        val inputs = listOf<String?>(
            null,
            "",
            "   ",
            "not json",
            "[ ]",
            "[]",
            "{}",
            "\"str\"",
            "null",
        )
        for (raw in inputs) {
            assertNull("expected null for: $raw", SongJson.fromJson(raw))
        }
    }

    @Test
    fun numericDurationMsString_isCoercedToLong() {
        // org.json:json 20261213 optLong parses numeric strings.
        val song = SongJson.fromJson("""{"videoId":"v","durationMs":"1500"}""")
        assertNotNull(song)
        assertEquals(1500L, song!!.durationMs)

        val defaulted = SongJson.fromJson("""{"videoId":"v"}""")
        assertNotNull(defaulted)
        assertEquals(0L, defaulted!!.durationMs)
    }

    // --- 2. Song.parseDuration / durationSeconds / durationTextToMs ---

    @Test
    fun parseDuration_validValues() {
        assertEquals(182, Song.parseDuration("3:02"))
        assertEquals(3851, Song.parseDuration("1:04:11"))
        assertEquals(59, Song.parseDuration("0:59"))
        assertEquals(45, Song.parseDuration("45"))
        assertEquals(182, Song.parseDuration("03:02"))
        assertEquals(182, Song.parseDuration(" 3:02 "))
        assertEquals(62, Song.parseDuration("1:2"))
        assertEquals(0, Song.parseDuration("00:00"))
        assertEquals(7199, Song.parseDuration("1:59:59"))
    }

    @Test
    fun parseDuration_zeroForMissingBlankAndMalformedValues() {
        val inputs = listOf<String?>(
            null,
            "",
            "   ",
            "abc",
            "1:2:3:4",
            "1::2",
            "3:xx",
            "1:x:30",
        )
        for (text in inputs) {
            assertEquals("expected 0 for: $text", 0, Song.parseDuration(text))
        }
    }

    @Test
    fun durationSeconds_parsesDisplayDurationOrReturnsZero() {
        assertEquals(182, Song(videoId = "v", title = "t", duration = "3:02").durationSeconds)
        assertEquals(0, Song(videoId = "v", title = "t", duration = null).durationSeconds)
        assertEquals(0, Song(videoId = "v", title = "t", duration = "bad").durationSeconds)
    }

    @Test
    fun durationTextToMs_convertsValidValuesAndDefaultsToZero() {
        assertEquals(182_000L, durationTextToMs("3:02"))
        assertEquals(3_851_000L, durationTextToMs("1:04:11"))
        assertEquals(0L, durationTextToMs(null))
        assertEquals(0L, durationTextToMs(""))
        assertEquals(0L, durationTextToMs("   "))
        assertEquals(0L, durationTextToMs("abc"))
    }

    // --- 3. BrowseItem.toSong() ---

    @Test
    fun browseItemSong_mapsAllFields() {
        val item = BrowseItem(
            kind = BrowseKind.SONG,
            id = "vid",
            title = "Title",
            subtitle = "Artist X",
            thumbnail = "thumb",
            duration = "2:05",
            isVideo = true,
            explicit = true,
        )

        assertEquals(
            Song(
                videoId = "vid",
                title = "Title",
                artists = "Artist X",
                album = null,
                albumId = null,
                duration = "2:05",
                durationMs = 125_000L,
                thumbnail = "thumb",
                isVideo = true,
                isUpload = false,
                isEpisode = false,
                explicit = true,
                artistId = null,
                year = null,
                playCount = null,
            ),
            item.toSong(),
        )
    }

    @Test
    fun browseItemSong_nullSubtitleAndDuration_mapToEmptyAndZero() {
        val item = BrowseItem(
            kind = BrowseKind.SONG,
            id = "vid",
            title = "Title",
            subtitle = null,
            thumbnail = null,
            duration = null,
        )

        val song = item.toSong()
        assertEquals("", song.artists)
        assertNull(song.duration)
        assertEquals(0L, song.durationMs)
        assertNull(song.thumbnail)
        assertFalse(song.isVideo)
        assertFalse(song.explicit)
    }

    @Test
    fun browseItemNonSongKinds_mapTheSameWay() {
        for (kind in listOf(BrowseKind.ALBUM, BrowseKind.ARTIST, BrowseKind.PLAYLIST)) {
            val item = BrowseItem(
                kind = kind,
                id = "id-$kind",
                title = "Title $kind",
                subtitle = "Artist $kind",
                thumbnail = "thumb-$kind",
                duration = "1:30",
                isVideo = false,
                explicit = true,
            )

            assertEquals(
                Song(
                    videoId = "id-$kind",
                    title = "Title $kind",
                    artists = "Artist $kind",
                    duration = "1:30",
                    durationMs = 90_000L,
                    thumbnail = "thumb-$kind",
                    explicit = true,
                ),
                item.toSong(),
            )
        }
    }

    // --- 4. LocalTrack + DownloadEntry + HistoryEntry toSong ---

    @Test
    fun localTrackIdHelpers() {
        assertEquals("local:", LocalTrack.LOCAL_PREFIX)
        assertTrue(LocalTrack.isLocalId("local:abc"))
        assertFalse(LocalTrack.isLocalId("vid"))
        assertFalse(LocalTrack.isLocalId(""))
        assertEquals("abc", LocalTrack.localId("local:abc"))
        assertEquals("vid", LocalTrack.localId("vid"))
        assertEquals("", LocalTrack.localId("local:"))
        assertTrue(LocalTrack.isLocalId("local:"))
    }

    @Test
    fun localTrack_toSong_mapsAllFields() {
        val track = LocalTrack(
            id = "file1",
            uri = "content://x",
            title = "Local Song",
            artists = "Local Artist",
            album = "Local Album",
            albumId = "local-album",
            durationMs = 90000L,
            trackNo = 3,
            fileName = "song.mp3",
            folder = "/music",
            addedAt = 123L,
        )

        assertEquals(
            Song(
                videoId = "local:file1",
                title = "Local Song",
                artists = "Local Artist",
                artistId = null,
                album = "Local Album",
                albumId = "local-album",
                duration = null,
                durationMs = 90000L,
                thumbnail = null,
                isVideo = false,
                isUpload = false,
                isEpisode = false,
                explicit = false,
                year = null,
                playCount = null,
            ),
            track.toSong(),
        )
    }

    @Test
    fun downloadEntry_toSong_mapsAvailableFieldsAndDefaultsRest() {
        val entry = DownloadEntry(
            videoId = "d1",
            title = "D Title",
            artists = "D Artist",
            album = "D Album",
            albumId = "MPRE1",
            durationMs = 111L,
            thumbnail = "dthumb",
            filePath = "/f",
            fileSize = 10L,
            mime = "audio/mp4",
            bitrate = 128,
            downloadedAt = 999L,
        )

        assertEquals(
            Song(
                videoId = "d1",
                title = "D Title",
                artists = "D Artist",
                album = "D Album",
                albumId = "MPRE1",
                durationMs = 111L,
                thumbnail = "dthumb",
            ),
            entry.toSong(),
        )
    }

    @Test
    fun downloadEntry_withNullOptionalFields_mapsToNulls() {
        val entry = DownloadEntry(
            videoId = "d1",
            title = "D Title",
            artists = "D Artist",
            album = null,
            albumId = null,
            durationMs = 111L,
            thumbnail = null,
            filePath = "/f",
            fileSize = 10L,
            mime = "audio/mp4",
            bitrate = 128,
            downloadedAt = 999L,
        )

        val song = entry.toSong()
        assertNull(song.album)
        assertNull(song.albumId)
        assertNull(song.thumbnail)
        assertEquals(111L, song.durationMs)
    }

    @Test
    fun historyEntry_toSong_mapsAvailableFieldsAndDefaultsRest() {
        val entry = HistoryEntry(
            id = 7L,
            videoId = "h1",
            title = "H Title",
            artists = "H Artist",
            album = "H Album",
            albumId = null,
            durationMs = 222L,
            thumbnail = null,
            playedAt = 1000L,
            msPlayed = 500L,
            completed = true,
            source = "search",
        )

        assertEquals(
            Song(
                videoId = "h1",
                title = "H Title",
                artists = "H Artist",
                album = "H Album",
                albumId = null,
                durationMs = 222L,
                thumbnail = null,
            ),
            entry.toSong(),
        )
    }

    @Test
    fun historyEntry_withNullOptionalFields_mapsToNulls() {
        val entry = HistoryEntry(
            id = 8L,
            videoId = "h2",
            title = "H Title 2",
            artists = "H Artist 2",
            album = null,
            albumId = null,
            durationMs = 333L,
            thumbnail = null,
            playedAt = 2000L,
            msPlayed = 700L,
            completed = false,
            source = null,
        )

        val song = entry.toSong()
        assertNull(song.album)
        assertNull(song.albumId)
        assertNull(song.thumbnail)
        assertEquals(333L, song.durationMs)
    }
}
