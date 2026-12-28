package com.sivmusic.android.data.stats

import com.sivmusic.android.data.model.ListenEvent
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsEngineTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val tokyo: TimeZone = TimeZone.getTimeZone("Asia/Tokyo")

    private fun ts(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun ev(
        videoId: String,
        title: String = videoId,
        artists: String = "",
        album: String? = null,
        albumId: String? = null,
        durationMs: Long = 0L,
        thumbnail: String? = null,
        playedAt: Long = 0L,
        msPlayed: Long = 0L,
        completed: Boolean = true,
        source: String? = null,
    ) = ListenEvent(
        videoId = videoId,
        title = title,
        artists = artists,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        thumbnail = thumbnail,
        playedAt = playedAt,
        msPlayed = msPlayed,
        completed = completed,
        source = source,
    )

    @Test
    fun formatDurationRoundsSecondsAndClampsNegatives() {
        assertEquals("0m", StatsEngine.formatDuration(0L))
        assertEquals("0m", StatsEngine.formatDuration(30_000L))
        assertEquals("1m", StatsEngine.formatDuration(59_999L))
        assertEquals("1m", StatsEngine.formatDuration(60_000L))
        assertEquals("1m", StatsEngine.formatDuration(90_000L))
        assertEquals("59m", StatsEngine.formatDuration(3_599_000L))
        assertEquals("1h 0m", StatsEngine.formatDuration(3_599_500L))
        assertEquals("1h 0m", StatsEngine.formatDuration(3_600_000L))
        assertEquals("1h 1m", StatsEngine.formatDuration(3_660_000L))
        assertEquals("2h 5m", StatsEngine.formatDuration(7_530_000L))
        assertEquals("0m", StatsEngine.formatDuration(-1L))
        assertEquals("0m", StatsEngine.formatDuration(-60_000L))
    }

    @Test
    fun streaksHandleEmptyCurrentAndLongestRuns() {
        assertEquals(0 to 0, StatsEngine.streaks(emptySet(), 100L))
        assertEquals(3 to 3, StatsEngine.streaks(setOf(10L, 11L, 12L), 12L))
        assertEquals(2 to 2, StatsEngine.streaks(setOf(10L, 11L), 12L))
        assertEquals(0 to 2, StatsEngine.streaks(setOf(10L, 11L), 13L))
        assertEquals(1 to 1, StatsEngine.streaks(setOf(5L), 5L))
        assertEquals(1 to 1, StatsEngine.streaks(setOf(5L), 6L))
        assertEquals(0 to 1, StatsEngine.streaks(setOf(5L), 7L))
        assertEquals(3 to 4, StatsEngine.streaks(setOf(1L, 2L, 3L, 4L, 10L, 11L, 20L, 21L, 22L), 22L))
        assertEquals(0 to 4, StatsEngine.streaks(setOf(1L, 2L, 3L, 4L, 10L, 11L, 20L, 21L, 22L), 30L))
    }

    @Test
    fun overviewOfEmptyListReturnsDefaults() {
        val o = StatsEngine.overview(emptyList(), utc, ts("2026-03-11T12:00:00Z"))
        assertEquals(StatsOverview(), o)
        assertEquals(0L, o.totalMs)
        assertEquals(0, o.totalPlays)
        assertEquals(List(24) { 0 }, o.byHour)
        assertEquals(List(7) { 0 }, o.byWeekday)
        assertTrue(o.last30Days.isEmpty())
        assertTrue(o.topSongs.isEmpty())
        assertTrue(o.topArtists.isEmpty())
        assertTrue(o.topAlbums.isEmpty())
        assertTrue(o.topDecades.isEmpty())
        assertTrue(o.bySource.isEmpty())
    }

    private fun overviewEvents() = listOf(
        ev(
            videoId = "a",
            title = "Song A",
            artists = "Artist A, Artist B",
            album = "Album X",
            albumId = "MPRE1",
            durationMs = 200_000L,
            thumbnail = "thumbA",
            playedAt = ts("2026-03-10T09:30:00Z"),
            msPlayed = 200_000L,
            completed = true,
            source = null,
        ),
        ev(
            videoId = "a",
            title = "Song A",
            artists = "Artist A, Artist B",
            album = "Album X",
            albumId = "MPRE1",
            durationMs = 200_000L,
            thumbnail = "thumbA",
            playedAt = ts("2026-03-10T10:00:00Z"),
            msPlayed = 100_000L,
            completed = false,
            source = "search",
        ),
        ev(
            videoId = "b",
            title = "Song B",
            artists = "Artist A & Artist C",
            album = "Album Y",
            albumId = null,
            durationMs = 180_000L,
            thumbnail = "thumbB",
            playedAt = ts("2026-03-09T23:30:00Z"),
            msPlayed = 180_000L,
            completed = true,
            source = "",
        ),
        ev(
            videoId = "c",
            title = "Song C (2001)",
            artists = "Artist D",
            album = null,
            albumId = null,
            durationMs = 0L,
            thumbnail = null,
            playedAt = ts("2026-03-08T15:00:00Z"),
            msPlayed = 0L,
            completed = false,
            source = "playlist",
        ),
    )

    @Test
    fun overviewAggregatesTotalsUniqueCountsStreaksAndCharts() {
        val o = StatsEngine.overview(overviewEvents(), utc, ts("2026-03-11T12:00:00Z"))

        assertEquals(480_000L, o.totalMs)
        assertEquals(4, o.totalPlays)
        assertEquals(3, o.uniqueSongs)
        assertEquals(4, o.uniqueArtists)
        assertEquals(2, o.uniqueAlbums)
        assertEquals(3, o.currentStreakDays)
        assertEquals(3, o.longestStreakDays)

        assertEquals(
            listOf(
                TopEntry("a", "Song A", "Artist A, Artist B", "thumbA", 2, 300_000L),
                TopEntry("b", "Song B", "Artist A & Artist C", "thumbB", 1, 180_000L),
                TopEntry("c", "Song C (2001)", "Artist D", null, 1, 0L),
            ),
            o.topSongs,
        )
        assertEquals(
            listOf(
                TopEntry("artist a", "Artist A", "", "thumbA", 3, 480_000L),
                TopEntry("artist b", "Artist B", "", "thumbA", 2, 300_000L),
                TopEntry("artist c", "Artist C", "", "thumbB", 1, 180_000L),
                TopEntry("artist d", "Artist D", "", null, 1, 0L),
            ),
            o.topArtists,
        )
        assertEquals(
            listOf(
                TopEntry("MPRE1", "Album X", "Artist A, Artist B", "thumbA", 2, 300_000L),
                TopEntry("album y", "Album Y", "Artist A & Artist C", "thumbB", 1, 180_000L),
            ),
            o.topAlbums,
        )
        assertEquals(
            listOf(TopEntry("decade:2000", "2000s", "", null, 1, 0L)),
            o.topDecades,
        )

        assertEquals(24, o.byHour.size)
        assertEquals(listOf(9, 10, 15, 23), o.byHour.indices.filter { o.byHour[it] > 0 })
        assertEquals(1, o.byHour[9])
        assertEquals(1, o.byHour[10])
        assertEquals(1, o.byHour[15])
        assertEquals(1, o.byHour[23])
        assertEquals(4, o.byHour.sum())

        assertEquals(listOf(1, 2, 0, 0, 0, 0, 1), o.byWeekday)

        assertEquals(
            setOf(
                TopEntry("src:library", "library", "", null, 2, 0L),
                TopEntry("src:search", "search", "", null, 1, 0L),
                TopEntry("src:playlist", "playlist", "", null, 1, 0L),
            ),
            o.bySource.toSet(),
        )
        assertEquals(4, o.bySource.sumOf { it.plays })
        assertEquals(o.bySource.size, o.bySource.map { it.id }.toSet().size)

        assertEquals(
            listOf(
                DayCount(LocalDate.of(2026, 3, 9).toEpochDay(), 1, 180_000L),
                DayCount(LocalDate.of(2026, 3, 10).toEpochDay(), 2, 300_000L),
            ),
            o.last30Days,
        )
    }

    @Test
    fun overviewBySourceIsDeterministicAndTreatsBlankAsLibrary() {
        val now = ts("2026-03-11T12:00:00Z")
        val events = listOf(
            ev("s1", playedAt = now, msPlayed = 10L, source = null),
            ev("s2", playedAt = now, msPlayed = 10L, source = ""),
            ev("s3", playedAt = now, msPlayed = 10L, source = "   "),
            ev("s4", playedAt = now, msPlayed = 10L, source = "library"),
            ev("s5", playedAt = now, msPlayed = 10L, source = "search"),
            ev("s6", playedAt = now, msPlayed = 10L, source = "search"),
        )
        assertEquals(
            listOf(
                TopEntry("src:library", "library", "", null, 4, 0L),
                TopEntry("src:search", "search", "", null, 2, 0L),
            ),
            StatsEngine.overview(events, utc, now).bySource,
        )
    }

    @Test
    fun topSongsHandlesLimitsTiesFirstSeenAndNegativeDurations() {
        assertTrue(StatsEngine.topSongs(emptyList(), 10).isEmpty())
        val events = overviewEvents()
        assertTrue(StatsEngine.topSongs(events, 0).isEmpty())
        assertTrue(StatsEngine.topSongs(events, -1).isEmpty())
        assertEquals(listOf("a", "b"), StatsEngine.topSongs(events, 2).map { it.id })

        val tied = listOf(
            ev("x", playedAt = 0L, msPlayed = 100L),
            ev("y", playedAt = 0L, msPlayed = 200L),
            ev("z", playedAt = 0L, msPlayed = 0L),
            ev("z", playedAt = 0L, msPlayed = 0L),
            ev("w", playedAt = 0L, msPlayed = 100L),
        )
        assertEquals(listOf("z", "y", "x", "w"), StatsEngine.topSongs(tied, 10).map { it.id })

        val renamed = listOf(
            ev("q", title = "First", artists = "Art1", thumbnail = null, playedAt = 0L, msPlayed = 50L),
            ev("q", title = "Second", artists = "Art2", thumbnail = "t2", playedAt = 0L, msPlayed = 70L),
        )
        assertEquals(
            listOf(TopEntry("q", "First", "Art1", null, 2, 120L)),
            StatsEngine.topSongs(renamed, 10),
        )

        val negative = listOf(ev("n", title = "Neg", artists = "A", playedAt = 0L, msPlayed = -5_000L))
        assertEquals(
            listOf(TopEntry("n", "Neg", "A", null, 1, 0L)),
            StatsEngine.topSongs(negative, 10),
        )
    }

    @Test
    fun topArtistsSplitsMergesFillsThumbnailsAndDropsGenericNames() {
        assertTrue(StatsEngine.topArtists(emptyList(), 10).isEmpty())
        val events = overviewEvents()
        assertTrue(StatsEngine.topArtists(events, 0).isEmpty())
        assertTrue(StatsEngine.topArtists(events, -2).isEmpty())
        assertEquals(
            listOf("artist a", "artist b"),
            StatsEngine.topArtists(events, 2).map { it.id },
        )

        val merged = listOf(
            ev("s1", title = "One", artists = "Artist A", thumbnail = null, playedAt = 0L, msPlayed = 100L),
            ev("s2", title = "Two", artists = "artist a", thumbnail = "t2", playedAt = 0L, msPlayed = 50L),
            ev("s3", title = "Three", artists = "ARTIST A", thumbnail = "t3", playedAt = 0L, msPlayed = 25L),
        )
        assertEquals(
            listOf(TopEntry("artist a", "Artist A", "", "t2", 3, 175L)),
            StatsEngine.topArtists(merged, 10),
        )

        val split = listOf(
            ev("s", artists = "A, B & C ; D · E", thumbnail = "t", playedAt = 0L, msPlayed = 10L),
        )
        assertEquals(
            listOf(
                TopEntry("a", "A", "", "t", 1, 10L),
                TopEntry("b", "B", "", "t", 1, 10L),
                TopEntry("c", "C", "", "t", 1, 10L),
                TopEntry("d", "D", "", "t", 1, 10L),
                TopEntry("e", "E", "", "t", 1, 10L),
            ),
            StatsEngine.topArtists(split, 10),
        )

        val generic = listOf(
            ev("g", artists = "Topic, VEVO & Official ; Official Artist Channel · Unknown Artist", playedAt = 0L, msPlayed = 999L),
        )
        assertTrue(StatsEngine.topArtists(generic, 10).isEmpty())
        val mixed = listOf(
            ev("m", artists = "topic, Real Artist, vevo", playedAt = 0L, msPlayed = 10L),
        )
        assertEquals(
            listOf(TopEntry("real artist", "Real Artist", "", null, 1, 10L)),
            StatsEngine.topArtists(mixed, 10),
        )
    }

    @Test
    fun topAlbumsSkipsBlankKeepsFirstSeenAndMergesByAlbumId() {
        assertTrue(StatsEngine.topAlbums(emptyList(), 10).isEmpty())
        val events = overviewEvents()
        assertTrue(StatsEngine.topAlbums(events, 0).isEmpty())
        assertEquals(
            listOf("MPRE1", "album y"),
            StatsEngine.topAlbums(events, 10).map { it.id },
        )
        assertEquals(listOf("MPRE1"), StatsEngine.topAlbums(events, 1).map { it.id })

        val blank = listOf(
            ev("b1", album = null, playedAt = 0L, msPlayed = 10L),
            ev("b2", album = "", playedAt = 0L, msPlayed = 10L),
            ev("b3", album = "   ", playedAt = 0L, msPlayed = 10L),
        )
        assertTrue(StatsEngine.topAlbums(blank, 10).isEmpty())

        val byTitle = listOf(
            ev("t1", artists = "Art One", album = "My Album", albumId = null, thumbnail = "tA", playedAt = 0L, msPlayed = 100L),
            ev("t2", artists = "Other", album = "my album", albumId = null, thumbnail = "tB", playedAt = 0L, msPlayed = 50L),
        )
        assertEquals(
            listOf(TopEntry("my album", "My Album", "Art One", "tA", 2, 150L)),
            StatsEngine.topAlbums(byTitle, 10),
        )

        val byId = listOf(
            ev("i1", artists = "Art One", album = "Title One", albumId = "MPRE9", thumbnail = "tA", playedAt = 0L, msPlayed = 100L),
            ev("i2", artists = "Art Two", album = "Title Two", albumId = "MPRE9", thumbnail = "tB", playedAt = 0L, msPlayed = 50L),
        )
        assertEquals(
            listOf(TopEntry("MPRE9", "Title One", "Art One", "tA", 2, 150L)),
            StatsEngine.topAlbums(byId, 10),
        )
    }

    @Test
    fun topDecadesParsesParenthesisedYearsOnly() {
        val noYears = listOf(
            ev("n1", title = "No Parenthesis", playedAt = 0L, msPlayed = 100L),
            ev("n2", title = "Live (Live)", playedAt = 0L, msPlayed = 100L),
        )
        assertTrue(StatsEngine.topDecades(noYears, 10).isEmpty())

        val events = listOf(
            ev("d1", title = "Song (1994)", playedAt = 0L, msPlayed = 100L),
            ev("d2", title = "A (Live) (1999)", playedAt = 0L, msPlayed = 100L),
            ev("d3", title = "Before (1985)", playedAt = 0L, msPlayed = 100L),
            ev("d4", title = "Song (2001) [Remaster]", playedAt = 0L, msPlayed = 100L),
            ev("d5", title = "Weird (20000)", playedAt = 0L, msPlayed = 100L),
            ev("d6", title = "Sun (1990)", playedAt = 0L, msPlayed = 100L),
            ev("d7", title = "More (2005)", playedAt = 0L, msPlayed = 100L),
        )
        val expected = listOf(
            TopEntry("decade:1990", "1990s", "", null, 3, 0L),
            TopEntry("decade:2000", "2000s", "", null, 2, 0L),
            TopEntry("decade:1980", "1980s", "", null, 1, 0L),
        )
        assertEquals(expected, StatsEngine.topDecades(events, 10))
        assertEquals(expected.take(1), StatsEngine.topDecades(events, 1))
        assertTrue(StatsEngine.topDecades(events, 0).isEmpty())
    }

    @Test
    fun overviewLast30DaysHonoursBoundaryAndPositivePlaytime() {
        val now = ts("2026-03-31T00:00:00Z")
        val windowStart = now - 30L * 86_400_000L
        val events = listOf(
            ev("boundary", playedAt = windowStart, msPlayed = 1_000L),
            ev("justOutside", playedAt = windowStart - 1L, msPlayed = 9_999L),
            ev("zero", playedAt = now - 86_400_000L, msPlayed = 0L),
            ev("negative", playedAt = now - 86_400_000L, msPlayed = -100L),
            ev("today", playedAt = now, msPlayed = 500L),
        )
        val o = StatsEngine.overview(events, utc, now)
        assertEquals(
            listOf(
                DayCount(LocalDate.of(2026, 3, 1).toEpochDay(), 1, 1_000L),
                DayCount(LocalDate.of(2026, 3, 31).toEpochDay(), 1, 500L),
            ),
            o.last30Days,
        )
        assertEquals(2, o.last30Days.sumOf { it.plays })
        assertEquals(1_500L, o.last30Days.sumOf { it.msPlayed })
    }

    @Test
    fun overviewCountsNegativePlaytimeAsZeroEverywhere() {
        val now = ts("2026-03-11T12:00:00Z")
        val events = listOf(
            ev("n", title = "Negative", artists = "Artist", playedAt = now, msPlayed = -5_000L),
            ev("p", title = "Positive", artists = "Artist", album = "Alb", playedAt = now, msPlayed = 2_000L),
        )
        val o = StatsEngine.overview(events, utc, now)
        assertEquals(2_000L, o.totalMs)
        assertEquals(2, o.totalPlays)
        assertEquals(2, o.uniqueSongs)
        assertEquals(1, o.uniqueArtists)
        assertEquals(2, o.byHour[12])
        assertTrue(o.last30Days.none { it.msPlayed < 0 })
        assertEquals(1, o.last30Days.size)
        assertEquals(1, o.last30Days[0].plays)
        assertEquals(2_000L, o.last30Days[0].msPlayed)
        assertEquals(0L, o.topSongs.first { it.id == "n" }.msPlayed)
        assertEquals(1, o.topSongs.first { it.id == "n" }.plays)
    }

    private fun wrappedEvents2025() = listOf(
        ev(
            videoId = "s1",
            title = "Song (1994)",
            artists = "A1, A2, A3, A4, A5, A6",
            album = "Alb1",
            albumId = "MPRE1",
            thumbnail = "t1",
            playedAt = ts("2025-01-15T08:00:00Z"),
            msPlayed = 60_000L,
        ),
        ev(
            videoId = "s2",
            title = "Two",
            artists = "B1",
            album = "Alb2",
            albumId = "MPRE2",
            playedAt = ts("2025-03-03T21:00:00Z"),
            msPlayed = 120_000L,
        ),
        ev(
            videoId = "s2",
            title = "Two",
            artists = "B1",
            album = "Alb2",
            albumId = "MPRE2",
            playedAt = ts("2025-03-03T22:00:00Z"),
            msPlayed = 30_000L,
        ),
        ev(
            videoId = "s3",
            title = "Three",
            artists = "C1",
            album = "Alb3",
            albumId = "MPRE3",
            playedAt = ts("2025-12-31T23:00:00Z"),
            msPlayed = 0L,
        ),
        ev(
            videoId = "s4",
            title = "Old (1980)",
            artists = "D1",
            album = "Alb4",
            albumId = "MPRE4",
            playedAt = ts("2024-06-01T00:00:00Z"),
            msPlayed = 999_999L,
        ),
    )

    @Test
    fun wrappedSummarisesOnlyRequestedYear() {
        val w = StatsEngine.wrapped(wrappedEvents2025(), 2025, utc)
        assertNotNull(w)
        w!!

        assertEquals(2025, w.year)
        assertEquals(210_000L, w.totalMs)
        assertEquals(4, w.totalPlays)
        assertEquals(3, w.uniqueSongs)
        assertEquals(8, w.uniqueArtists)

        assertEquals(listOf("s2", "s1", "s3"), w.topSongs.map { it.id })
        assertEquals(
            listOf(
                TopEntry("s2", "Two", "B1", null, 2, 150_000L),
                TopEntry("s1", "Song (1994)", "A1, A2, A3, A4, A5, A6", "t1", 1, 60_000L),
                TopEntry("s3", "Three", "C1", null, 1, 0L),
            ),
            w.topSongs,
        )
        assertEquals(listOf("B1", "A1", "A2", "A3", "A4"), w.topArtists.map { it.title })
        assertEquals(5, w.topArtists.size)
        assertEquals(listOf("Alb2", "Alb1", "Alb3"), w.topAlbums.map { it.title })
        assertEquals(listOf("MPRE2", "MPRE1", "MPRE3"), w.topAlbums.map { it.id })
        assertEquals(TopEntry("decade:1990", "1990s", "", null, 1, 0L), w.topDecade)
        assertEquals(DayCount(LocalDate.of(2025, 3, 3).toEpochDay(), 2, 0L), w.busiestDay)

        assertEquals(12, w.byMonth.size)
        assertEquals(60_000L, w.byMonth[0])
        assertEquals(150_000L, w.byMonth[2])
        assertEquals(0L, w.byMonth[11])
        assertEquals(210_000L, w.byMonth.sum())
        assertEquals(
            listOf(60_000L, 0L, 150_000L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L),
            w.byMonth,
        )

        assertEquals(24, w.byHour.size)
        assertEquals(1, w.byHour[8])
        assertEquals(1, w.byHour[21])
        assertEquals(1, w.byHour[22])
        assertEquals(1, w.byHour[23])
        assertEquals(4, w.byHour.sum())
    }

    @Test
    fun wrappedCapsArtistsAndAlbumsAtFive() {
        val events = (1..6).map { i ->
            ev(
                videoId = "v$i",
                title = "Track $i",
                artists = "Artist $i",
                album = "Album $i",
                albumId = "MPRE$i",
                playedAt = ts("2023-05-0${i}T12:00:00Z"),
                msPlayed = 1_000L,
            )
        }
        val w = StatsEngine.wrapped(events, 2023, utc)
        assertNotNull(w)
        w!!
        assertEquals(6, w.totalPlays)
        assertEquals(6, w.uniqueSongs)
        assertEquals(6, w.uniqueArtists)
        assertEquals(5, w.topArtists.size)
        assertEquals(5, w.topAlbums.size)
        assertEquals(listOf("Album 1", "Album 2", "Album 3", "Album 4", "Album 5"), w.topAlbums.map { it.title })
        assertEquals(listOf("Artist 1", "Artist 2", "Artist 3", "Artist 4", "Artist 5"), w.topArtists.map { it.title })
        assertNull(w.topDecade)
    }

    @Test
    fun wrappedReturnsNullForEmptyYearOrEmptyHistory() {
        assertNull(StatsEngine.wrapped(emptyList(), 2025, utc))
        assertNull(StatsEngine.wrapped(wrappedEvents2025(), 2020, utc))
        val w = StatsEngine.wrapped(wrappedEvents2025(), 2024, utc)
        assertNotNull(w)
        w!!
        assertEquals(1, w.totalPlays)
        assertEquals(999_999L, w.totalMs)

        val noYearTitles = listOf(
            ev("a", title = "Plain Title", artists = "X", playedAt = ts("2025-02-02T02:00:00Z"), msPlayed = 10L),
        )
        val plain = StatsEngine.wrapped(noYearTitles, 2025, utc)
        assertNotNull(plain)
        assertNull(plain!!.topDecade)
    }

    @Test
    fun availableYearsDeduplicatesAndSortsDescending() {
        assertTrue(StatsEngine.availableYears(emptyList(), utc).isEmpty())
        val events = listOf(
            ev("a", playedAt = ts("2023-06-01T00:00:00Z"), msPlayed = 1L),
            ev("b", playedAt = ts("2025-01-01T00:00:00Z"), msPlayed = 1L),
            ev("c", playedAt = ts("2025-07-07T00:00:00Z"), msPlayed = 1L),
            ev("d", playedAt = ts("2024-03-03T00:00:00Z"), msPlayed = 1L),
        )
        assertEquals(listOf(2025, 2024, 2023), StatsEngine.availableYears(events, utc))
    }

    @Test
    fun timeZoneBoundariesShiftYearMonthDayAndHourBuckets() {
        val boundary = ts("2025-12-31T23:30:00Z")
        val events = listOf(
            ev("a", title = "New Year", artists = "X", playedAt = boundary, msPlayed = 5_000L),
        )

        assertEquals(listOf(2025), StatsEngine.availableYears(events, utc))
        assertEquals(listOf(2026), StatsEngine.availableYears(events, tokyo))

        val utcWrap = StatsEngine.wrapped(events, 2025, utc)
        assertNotNull(utcWrap)
        utcWrap!!
        assertEquals(5_000L, utcWrap.byMonth[11])
        assertEquals(1, utcWrap.byHour[23])
        assertEquals(1, utcWrap.byHour.sum())
        assertNull(StatsEngine.wrapped(events, 2025, tokyo))
        assertNull(StatsEngine.wrapped(events, 2026, utc))

        val tokyoWrap = StatsEngine.wrapped(events, 2026, tokyo)
        assertNotNull(tokyoWrap)
        tokyoWrap!!
        assertEquals(5_000L, tokyoWrap.byMonth[0])
        assertEquals(1, tokyoWrap.byHour[8])
        assertEquals(1, tokyoWrap.byHour.sum())
        assertEquals(DayCount(LocalDate.of(2026, 1, 1).toEpochDay(), 1, 0L), tokyoWrap.busiestDay)

        val now = ts("2026-01-01T12:00:00Z")
        val utcOverview = StatsEngine.overview(events, utc, now)
        assertEquals(1, utcOverview.byHour[23])
        assertEquals(1, utcOverview.byHour.sum())
        assertEquals(1, utcOverview.byWeekday[2])

        val tokyoOverview = StatsEngine.overview(events, tokyo, now)
        assertEquals(1, tokyoOverview.byHour[8])
        assertEquals(1, tokyoOverview.byHour.sum())
        assertEquals(1, tokyoOverview.byWeekday[3])
    }

    @Test
    fun splitArtistsSeparatesTrimsAndFiltersGenericWords() {
        assertEquals(
            listOf("Artist A", "Artist B", "Artist C", "Artist D", "Artist E"),
            StatsEngine.splitArtists("Artist A, Artist B & Artist C ; Artist D · Artist E"),
        )
        assertEquals(listOf("A", "B", "C"), StatsEngine.splitArtists("  A  ,, B && C "))
        assertEquals(
            listOf("Real Artist"),
            StatsEngine.splitArtists("Topic, VEVO, Official, Official Artist Channel, Unknown Artist, Real Artist"),
        )
        assertEquals(listOf("Kept"), StatsEngine.splitArtists("  topic , Kept , UNKNOWN ARTIST "))
        assertTrue(StatsEngine.splitArtists("").isEmpty())
        assertTrue(StatsEngine.splitArtists("   ").isEmpty())
        assertTrue(StatsEngine.splitArtists(", & ; ·").isEmpty())
        assertTrue(StatsEngine.splitArtists("Official Artist Channel").isEmpty())
    }
}
