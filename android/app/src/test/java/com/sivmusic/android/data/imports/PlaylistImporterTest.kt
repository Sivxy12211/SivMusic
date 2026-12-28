package com.sivmusic.android.data.imports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistImporterTest {

    @Test
    fun extinfParsesArtistTitleAndSkipsMalformedEntries() {
        val plan = PlaylistImporter.parse(
            """
            #EXTINF:182,Artist - Title
            #EXTINF:200,No Artist Song
            #extinf:100,Lower - Case
            #EXTINF:abc,Bad Duration
            #EXTINF:10,
            #EXTINF:-1,Artist - Title - Remix
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                ImportRow("Title", "Artist"),
                ImportRow("No Artist Song", null),
                ImportRow("Case", "Lower"),
                ImportRow("Title - Remix", "Artist"),
            ),
            plan.textRows,
        )
        assertTrue(plan.videoIds.isEmpty())
        assertTrue(plan.playlistIds.isEmpty())
    }

    @Test
    fun urlsYieldVideoAndPlaylistIds() {
        val plan = PlaylistImporter.parse(
            listOf(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                "https://youtu.be/aaaaaaaaaaa",
                "https://www.youtube.com/shorts/bbbbbbbbbbb",
                "https://www.youtube.com/embed/ccccccccccc",
                "https://www.youtube.com/playlist?list=PL1234567890abcdef",
                "https://music.youtube.com/watch?v=ddddddddddd&list=OLAK5uy_abcdefghij",
                "https://www.youtube.com/watch?v=eeeeeeeeeee",
            ).joinToString("\n"),
        )
        assertEquals(
            listOf("dQw4w9WgXcQ", "aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "ddddddddddd", "eeeeeeeeeee"),
            plan.videoIds,
        )
        assertEquals(listOf("PL1234567890abcdef", "OLAK5uy_abcdefghij"), plan.playlistIds)
        assertTrue(plan.textRows.isEmpty())
    }

    @Test
    fun bareIdsAndPlaylistPrefixesAreClassified() {
        val plan = PlaylistImporter.parse(
            listOf(
                "dQw4w9WgXcQ",
                "\"9bZkp7q19f0\"",
                "PL12345678",
                "VL12345678",
                "MPLA12345678",
                "RD12345678",
                "OLAK5uy_abcdef",
                "abcdefghijk",
                "short",
            ).joinToString("\n"),
        )
        assertEquals(listOf("dQw4w9WgXcQ", "9bZkp7q19f0"), plan.videoIds)
        assertEquals(
            listOf("PL12345678", "VL12345678", "MPLA12345678", "RD12345678", "OLAK5uy_abcdef"),
            plan.playlistIds,
        )
        assertEquals(listOf(ImportRow("abcdefghijk", null), ImportRow("short", null)), plan.textRows)
    }

    @Test
    fun csvHeadersAreSkipped() {
        val plan = PlaylistImporter.parse(
            listOf(
                "Title,Artist",
                "name,name",
                "SONG,SONG",
                "track,track",
                "id,id",
                "video,video",
                "video_id,video_id",
                "url,url",
                "Real Song,Real Artist",
            ).joinToString("\n"),
        )
        assertEquals(listOf(ImportRow("Real Song", "Real Artist")), plan.textRows)
    }

    @Test
    fun csvQuotedFieldsWithCommasAndEscapedQuotes() {
        val second = "\"Artist \"\"X\"\"\""
        val line = listOf("\"Hello, World\"", second).joinToString(",")
        val plan = PlaylistImporter.parse(line)
        assertEquals(listOf(ImportRow("Hello, World", "Artist \"X\"")), plan.textRows)
    }

    @Test
    fun csvSecondColumnVideoIdBecomesVideo() {
        val plan = PlaylistImporter.parse(
            listOf(
                "My Song,dQw4w9WgXcQ",
                "Other,dQw4w9WgXcQ",
                "Plain,dQw4w9WgXcQ,extra",
                "Linked,https://youtu.be/aaaaaaaaaaa",
            ).joinToString("\n"),
        )
        assertEquals(listOf("dQw4w9WgXcQ", "aaaaaaaaaaa"), plan.videoIds)
        assertTrue(plan.playlistIds.isEmpty())
        assertTrue(plan.textRows.isEmpty())
    }

    @Test
    fun bomCrlfCommentsAndBlankLinesAreHandled() {
        val input = "\uFEFF#EXTINF:120,Artist A - Song A\r\n\r\n# a comment\r\nhttps://youtu.be/aaaaaaaaaaa\r\n"
        val plan = PlaylistImporter.parse(input)
        assertEquals(listOf(ImportRow("Song A", "Artist A")), plan.textRows)
        assertEquals(listOf("aaaaaaaaaaa"), plan.videoIds)
    }

    @Test
    fun duplicatesCollapsePreservingFirstSeenOrder() {
        val plan = PlaylistImporter.parse(
            listOf(
                "https://youtu.be/dQw4w9WgXcQ",
                "https://www.youtube.com/watch?v=bbbbbbbbbbb",
                "dQw4w9WgXcQ",
                "PL1234567890",
                "https://www.youtube.com/playlist?list=OLAK5uy_abcdefghij",
                "MPLA12345678",
            ).joinToString("\n"),
        )
        assertEquals(listOf("dQw4w9WgXcQ", "bbbbbbbbbbb"), plan.videoIds)
        assertEquals(listOf("PL1234567890", "OLAK5uy_abcdefghij", "MPLA12345678"), plan.playlistIds)
        assertEquals(5, plan.totalHint)
        assertFalse(plan.isEmpty)
    }

    @Test
    fun emptyInputProducesEmptyPlan() {
        val plan = PlaylistImporter.parse("")
        assertTrue(plan.isEmpty)
        assertEquals(0, plan.totalHint)
        assertTrue(ImportPlan().isEmpty)
        assertFalse(ImportPlan(textRows = listOf(ImportRow("A", "B"))).isEmpty)
        assertEquals(1, ImportPlan(textRows = listOf(ImportRow("A", "B"))).totalHint)
        val full = ImportPlan(
            playlistIds = listOf("p"),
            videoIds = listOf("v"),
            textRows = listOf(ImportRow("t")),
        )
        assertFalse(full.isEmpty)
        assertEquals(3, full.totalHint)
    }
}
