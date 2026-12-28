package com.sivmusic.android.data.stats

import com.sivmusic.android.data.model.ListenEvent
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToLong

data class TopEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnail: String?,
    val plays: Int,
    val msPlayed: Long,
)

data class DayCount(val epochDay: Long, val plays: Int, val msPlayed: Long)

data class StatsOverview(
    val totalMs: Long = 0L,
    val totalPlays: Int = 0,
    val uniqueSongs: Int = 0,
    val uniqueArtists: Int = 0,
    val uniqueAlbums: Int = 0,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val topSongs: List<TopEntry> = emptyList(),
    val topArtists: List<TopEntry> = emptyList(),
    val topAlbums: List<TopEntry> = emptyList(),
    val topDecades: List<TopEntry> = emptyList(),
    val byHour: List<Int> = List(24) { 0 },
    val byWeekday: List<Int> = List(7) { 0 },
    val bySource: List<TopEntry> = emptyList(),
    val last30Days: List<DayCount> = emptyList(),
)

data class WrappedSummary(
    val year: Int,
    val totalMs: Long,
    val totalPlays: Int,
    val uniqueSongs: Int,
    val uniqueArtists: Int,
    val topSongs: List<TopEntry>,
    val topArtists: List<TopEntry>,
    val topAlbums: List<TopEntry>,
    val topDecade: TopEntry?,
    val busiestDay: DayCount?,
    val byMonth: List<Long>,
    val byHour: List<Int>,
)

/** Pure aggregation over the listen history. Deterministic given the input list and time zone. */
object StatsEngine {

    fun overview(listens: List<ListenEvent>, tz: TimeZone = TimeZone.getDefault(), nowMs: Long = System.currentTimeMillis()): StatsOverview {
        if (listens.isEmpty()) return StatsOverview()
        val totalMs = listens.sumOf { it.msPlayed.coerceAtLeast(0L) }
        val days = HashMap<Long, Long>() // epochDay -> ms
        val hours = IntArray(24)
        val weekdays = IntArray(7)
        val cal = Calendar.getInstance(tz)
        for (e in listens) {
            cal.timeInMillis = e.playedAt
            val day = cal.epochDay()
            days[day] = (days[day] ?: 0L) + e.msPlayed.coerceAtLeast(0L)
            hours[cal.get(Calendar.HOUR_OF_DAY)]++
            weekdays[(cal.get(Calendar.DAY_OF_WEEK) + 5) % 7]++ // Monday = 0
        }
        val (current, longest) = streaks(days.keys, cal.today(nowMs))

        val recent = listens.filter { it.playedAt >= nowMs - 30L * 86_400_000L }
            .filter { it.msPlayed > 0 }
            .groupBy { e ->
                cal.timeInMillis = e.playedAt
                cal.epochDay()
            }
            .toSortedMap()
        val last30 = recent.map { (d, list) -> DayCount(d, list.size, list.sumOf { it.msPlayed }) }

        return StatsOverview(
            totalMs = totalMs,
            totalPlays = listens.size,
            uniqueSongs = listens.map { it.videoId }.toSet().size,
            uniqueArtists = listens.flatMap { splitArtists(it.artists) }.map { it.lowercase() }.toSet().size,
            uniqueAlbums = listens.mapNotNull { it.album?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }.toSet().size,
            currentStreakDays = current,
            longestStreakDays = longest,
            topSongs = topSongs(listens, 10),
            topArtists = topArtists(listens, 10),
            topAlbums = topAlbums(listens, 10),
            topDecades = topDecades(listens, 6),
            byHour = hours.toList(),
            byWeekday = weekdays.toList(),
            bySource = bySource(listens),
            last30Days = last30,
        )
    }

    fun topSongs(listens: List<ListenEvent>, limit: Int): List<TopEntry> {
        if (listens.isEmpty() || limit <= 0) return emptyList()
        val agg = LinkedHashMap<String, Agg>()
        for (e in listens) {
            val a = agg.getOrPut(e.videoId) { Agg(e.videoId, e.title, e.artists, e.thumbnail) }
            a.plays++
            a.ms += e.msPlayed.coerceAtLeast(0L)
        }
        return agg.values.sortedWith(compareByDescending<Agg> { it.plays }.thenByDescending { it.ms }).take(limit).map { it.toEntry() }
    }

    fun topArtists(listens: List<ListenEvent>, limit: Int): List<TopEntry> {
        if (listens.isEmpty() || limit <= 0) return emptyList()
        val agg = LinkedHashMap<String, Agg>()
        for (e in listens) {
            for (artist in splitArtists(e.artists)) {
                val key = artist.lowercase()
                val a = agg.getOrPut(key) { Agg(key, artist, "", e.thumbnail) }
                a.plays++
                a.ms += e.msPlayed.coerceAtLeast(0L)
                if (a.thumbnail == null) a.thumbnail = e.thumbnail
            }
        }
        return agg.values.sortedWith(compareByDescending<Agg> { it.plays }.thenByDescending { it.ms }).take(limit).map { it.toEntry() }
    }

    fun topAlbums(listens: List<ListenEvent>, limit: Int): List<TopEntry> {
        if (listens.isEmpty() || limit <= 0) return emptyList()
        val agg = LinkedHashMap<String, Agg>()
        for (e in listens) {
            val album = e.album?.trim().orEmpty()
            if (album.isEmpty()) continue
            val key = (e.albumId ?: album).lowercase()
            val a = agg.getOrPut(key) { Agg(e.albumId ?: key, album, e.artists, e.thumbnail) }
            a.plays++
            a.ms += e.msPlayed.coerceAtLeast(0L)
        }
        return agg.values.sortedWith(compareByDescending<Agg> { it.plays }.thenByDescending { it.ms }).take(limit).map { it.toEntry() }
    }

    fun topDecades(listens: List<ListenEvent>, limit: Int): List<TopEntry> {
        val buckets = HashMap<Int, Int>()
        val titles = HashMap<Int, String>()
        // No release year on listens; decade buckets derive from play counts only when year was captured.
        for (e in listens) {
            val year = e.title.substringAfterLast("(", "").substringBefore(")", "").toIntOrNull()?.takeIf { it in 1000..2999 } ?: continue
            val decade = (year / 10) * 10
            buckets[decade] = (buckets[decade] ?: 0) + 1
            titles[decade] = "${decade}s"
        }
        return buckets.entries.sortedByDescending { it.value }.take(limit).map { (decade, plays) ->
            TopEntry("decade:$decade", "${decade}s", "", null, plays, 0L)
        }
    }

    private fun bySource(listens: List<ListenEvent>): List<TopEntry> {
        val agg = HashMap<String, Int>()
        for (e in listens) {
            val s = e.source?.takeIf { it.isNotBlank() } ?: "library"
            agg[s] = (agg[s] ?: 0) + 1
        }
        return agg.entries.sortedByDescending { it.value }.map { (source, count) -> TopEntry("src:$source", source, "", null, count, 0L) }
    }

    /** Split a byline like `Artist A, Artist B` or `Artist A & Artist B` into individual names. */
    fun splitArtists(artists: String): List<String> =
        artists.split(',', '&', ';', '·')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.lowercase() !in GENERIC_ARTIST_WORDS }

    fun streaks(days: Set<Long>, todayEpochDay: Long): Pair<Int, Int> {
        if (days.isEmpty()) return 0 to 0
        val sorted = days.toSortedSet()
        var longest = 0
        var run = 0
        var prev: Long? = null
        for (d in sorted) {
            run = if (prev != null && d == prev + 1L) run + 1 else 1
            if (run > longest) longest = run
            prev = d
        }
        val start = if (todayEpochDay in sorted) todayEpochDay else todayEpochDay - 1L
        var current = 0
        var cursor = start
        while (cursor in sorted) {
            current++
            cursor--
        }
        return current to longest
    }

    fun wrapped(listens: List<ListenEvent>, year: Int, tz: TimeZone = TimeZone.getDefault()): WrappedSummary? {
        val cal = Calendar.getInstance(tz)
        val yearListens = listens.filter { e ->
            cal.timeInMillis = e.playedAt
            cal.get(Calendar.YEAR) == year
        }
        if (yearListens.isEmpty()) return null
        val months = LongArray(12)
        val hours = IntArray(24)
        val days = HashMap<Long, Long>()
        for (e in yearListens) {
            cal.timeInMillis = e.playedAt
            months[cal.get(Calendar.MONTH)] += e.msPlayed.coerceAtLeast(0L)
            hours[cal.get(Calendar.HOUR_OF_DAY)]++
            val day = cal.epochDay()
            days[day] = (days[day] ?: 0L) + 1
        }
        val busiest = days.maxByOrNull { it.value }?.let { (day, plays) -> DayCount(day, plays.toInt(), 0L) }
        return WrappedSummary(
            year = year,
            totalMs = yearListens.sumOf { it.msPlayed.coerceAtLeast(0L) },
            totalPlays = yearListens.size,
            uniqueSongs = yearListens.map { it.videoId }.toSet().size,
            uniqueArtists = yearListens.flatMap { splitArtists(it.artists) }.map { it.lowercase() }.toSet().size,
            topSongs = topSongs(yearListens, 10),
            topArtists = topArtists(yearListens, 5),
            topAlbums = topAlbums(yearListens, 5),
            topDecade = topDecades(yearListens, 1).firstOrNull(),
            busiestDay = busiest,
            byMonth = months.toList(),
            byHour = hours.toList(),
        )
    }

    fun availableYears(listens: List<ListenEvent>, tz: TimeZone = TimeZone.getDefault()): List<Int> {
        val cal = Calendar.getInstance(tz)
        val years = HashSet<Int>()
        for (e in listens) {
            cal.timeInMillis = e.playedAt
            years += cal.get(Calendar.YEAR)
        }
        return years.sortedDescending()
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000.0).roundToLong()
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        return when {
            h > 0 -> "${h}h ${m}m"
            else -> "${m}m"
        }
    }

    private class Agg(val id: String, var title: String, var subtitle: String, var thumbnail: String?) {
        var plays = 0
        var ms = 0L
        fun toEntry() = TopEntry(id, title, subtitle, thumbnail, plays, ms)
    }

    private fun Calendar.epochDay(): Long {
        @Suppress("DEPRECATION")
        return (timeInMillis + timeZone.getOffset(timeInMillis)) / 86_400_000L
    }

    private fun Calendar.today(nowMs: Long): Long {
        timeInMillis = nowMs
        return epochDay()
    }

    private val GENERIC_ARTIST_WORDS = setOf(
        "topic", "vevo", "official", "official artist channel", "unknown artist",
    )
}
