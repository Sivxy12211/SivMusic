package com.sivmusic.android.data.smart

import com.sivmusic.android.data.model.Song
import kotlin.random.Random
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMixesTest {

    private fun song(
        id: String,
        title: String = id,
        artists: String = "",
        album: String? = null,
        year: String? = null,
        duration: String? = null,
        durationMs: Long = 0L,
        explicit: Boolean = false,
    ) = Song(
        videoId = id,
        title = title,
        artists = artists,
        album = album,
        year = year,
        duration = duration,
        durationMs = durationMs,
        explicit = explicit,
    )

    private fun pool(
        id: String,
        title: String = id,
        artists: String = "",
        album: String? = null,
        year: String? = null,
        duration: String? = null,
        durationMs: Long = 0L,
        explicit: Boolean = false,
        addedAtMs: Long = 0L,
        plays: Int = 0,
        lastPlayedAtMs: Long = 0L,
        downloaded: Boolean = false,
    ) = PoolSong(
        song = song(id, title, artists, album, year, duration, durationMs, explicit),
        addedAtMs = addedAtMs,
        plays = plays,
        lastPlayedAtMs = lastPlayedAtMs,
        downloaded = downloaded,
    )

    private fun eval(
        field: String,
        op: String,
        value: String,
        p: PoolSong = pool("x", title = "Hello World", artists = "The Band", year = "2001"),
        nowMs: Long = 0L,
    ): Boolean = SmartMixes.eval(SmartCondition(field, op, value), p, nowMs)

    @Test
    fun rulesRoundTripThroughJson() {
        val rules = SmartRules(
            matchAll = false,
            conditions = listOf(
                SmartCondition("title", "contains", "love"),
                SmartCondition("duration", "lte", "180"),
                SmartCondition("year", "between", "1990-1999"),
            ),
            sort = "plays",
            descending = false,
            limit = 25,
        )
        val json = rules.toJson()
        val parsed = JSONObject(json)
        assertFalse(parsed.getBoolean("match_all"))
        assertEquals("plays", parsed.getString("sort"))
        assertFalse(parsed.getBoolean("descending"))
        assertEquals(25, parsed.getInt("limit"))
        assertEquals(3, parsed.getJSONArray("conditions").length())
        assertEquals(rules, SmartRules.fromJson(json))
        assertEquals(SmartRules.EMPTY, SmartRules.fromJson(SmartRules.EMPTY.toJson()))
    }

    @Test
    fun fromJsonFallsBackToEmpty() {
        for (raw in listOf(null, "", "   ", "not json", "{", "[]", "{}", """{"conditions":[]}""")) {
            assertEquals("raw=$raw", SmartRules.EMPTY, SmartRules.fromJson(raw))
        }
        assertEquals(SmartRules(), SmartRules.fromJson("""{"conditions":"nope"}"""))
    }

    @Test
    fun fromJsonNormalizesFiltersAndSort() {
        val raw = """
            {
              "match_all": false,
              "conditions": [
                {"field": "TITLE", "op": "CONTAINS", "value": "  love  "},
                "junk",
                42,
                {"field": "bogus", "op": "eq", "value": "1"},
                {"field": "title", "op": "BOGUS", "value": "1"},
                {"field": "YEAR", "op": "GTE", "value": "2000"},
                {"field": "artist", "op": "eq"}
              ],
              "sort": "bogus",
              "descending": false,
              "limit": 10
            }
        """.trimIndent()
        val rules = SmartRules.fromJson(raw)
        assertFalse(rules.matchAll)
        assertEquals(
            listOf(
                SmartCondition("title", "contains", "love"),
                SmartCondition("year", "gte", "2000"),
                SmartCondition("artist", "eq", ""),
            ),
            rules.conditions,
        )
        assertEquals("added", rules.sort)
        assertFalse(rules.descending)
        assertEquals(10, rules.limit)
        assertEquals(
            SmartCondition("title", "contains", "love"),
            SmartRules.fromJson(raw).conditions[0],
        )
    }

    @Test
    fun fromJsonClampsLimit() {
        assertEquals(1, SmartRules.fromJson("""{"limit":0}""").limit)
        assertEquals(1, SmartRules.fromJson("""{"limit":-5}""").limit)
        assertEquals(1000, SmartRules.fromJson("""{"limit":5000}""").limit)
        assertEquals(1000, SmartRules.fromJson("""{"limit":1000}""").limit)
        assertEquals(100, SmartRules.fromJson("""{"limit":"abc"}""").limit)
        assertEquals(100, SmartRules.fromJson("{}").limit)
    }

    @Test
    fun matchAllVersusAny() {
        val p = pool("s", title = "Love Story", plays = 5, durationMs = 200_000)
        val conditions = listOf(
            SmartCondition("title", "contains", "love"),
            SmartCondition("plays", "gte", "10"),
        )
        assertFalse(SmartMixes.matches(p, SmartRules(matchAll = true, conditions = conditions), 0L))
        assertTrue(SmartMixes.matches(p, SmartRules(matchAll = false, conditions = conditions), 0L))
        assertTrue(SmartMixes.matches(p, SmartRules(matchAll = true), 0L))
        assertTrue(SmartMixes.matches(p, SmartRules(matchAll = false), 0L))
    }

    @Test
    fun textOperatorsAreCaseInsensitive() {
        val p = pool("s", title = "Hello World", artists = "The Band", album = null)
        assertTrue(eval("title", "contains", "hello", p))
        assertTrue(eval("title", "contains", "HELLO WORLD", p))
        assertTrue(eval("title", "contains", "", p))
        assertFalse(eval("title", "contains", "goodbye", p))
        assertTrue(eval("title", "not_contains", "goodbye", p))
        assertFalse(eval("title", "not_contains", "HELLO", p))
        assertTrue(eval("title", "eq", "hello world", p))
        assertFalse(eval("title", "eq", "hello", p))
        assertTrue(eval("title", "not_eq", "hello", p))
        assertFalse(eval("title", "not_eq", "HELLO WORLD", p))
        assertTrue(eval("artist", "eq", "the band", p))
        assertTrue(eval("artist", "contains", "band", p))
        assertTrue(eval("album", "eq", "", p))
        assertTrue(eval("album", "not_contains", "x", p))
        assertFalse(eval("album", "contains", "x", p))
        assertFalse(eval("title", "gt", "a", p))
    }

    @Test
    fun numericOperators() {
        val p = pool("s", year = "2001", plays = 5, durationMs = 250_000, duration = "1:00")
        assertTrue(eval("year", "eq", "2001", p))
        assertTrue(eval("year", "gte", "2001", p))
        assertFalse(eval("year", "gt", "2001", p))
        assertTrue(eval("year", "lte", "2001", p))
        assertTrue(eval("year", "lt", "2002", p))
        assertTrue(eval("year", "not_eq", "2000", p))
        assertFalse(eval("year", "lte", "garbage", p))
        val noYear = pool("no-year")
        assertFalse(eval("year", "eq", "2001", noYear))
        assertFalse(eval("year", "not_eq", "2001", noYear))
        assertFalse(eval("year", "between", "1990-2010", noYear))
        assertFalse(eval("year", "eq", "0", pool("bad-year", year = "abcd")))

        assertTrue(eval("plays", "eq", "5", p))
        assertTrue(eval("plays", "gt", "4", p))
        assertFalse(eval("plays", "gt", "5", p))
        assertTrue(eval("plays", "gte", "5", p))
        assertTrue(eval("plays", "lt", "6", p))
        assertTrue(eval("plays", "lte", "5", p))
        assertTrue(eval("plays", "not_eq", "6", p))
        assertTrue(eval("plays", "between", "1-10", p))
        assertTrue(eval("plays", "between", "10,1", p))
        assertTrue(eval("plays", "between", "1, 5", p))
        assertFalse(eval("plays", "between", "6-10", p))
        assertFalse(eval("plays", "between", "abc", p))
        assertFalse(eval("plays", "between", "1,2,3", p))
        assertFalse(eval("plays", "between", "1", p))
        assertFalse(eval("plays", "between", "1,x", p))
        assertFalse(eval("plays", "bogus", "5", p))

        assertTrue(eval("duration", "gte", "250", p))
        assertFalse(eval("duration", "gte", "251", p))
        assertTrue(eval("duration", "eq", "182", pool("d1", duration = "3:02")))
        assertTrue(eval("duration", "eq", "0", pool("d2")))
    }

    @Test
    fun lastPlayedHandlesNeverPlayed() {
        val never = pool("n", lastPlayedAtMs = 0L)
        assertTrue(eval("last_played", "gt", "30", never))
        assertTrue(eval("last_played", "gt", "999999", never))
        assertTrue(eval("last_played", "gte", "30", never))
        assertFalse(eval("last_played", "lt", "30", never))
        assertFalse(eval("last_played", "lte", "30", never))
        assertFalse(eval("last_played", "eq", "30", never))
        assertFalse(eval("last_played", "not_eq", "30", never))
        assertFalse(eval("last_played", "between", "1-10", never))
        val negative = pool("neg", lastPlayedAtMs = -10L)
        assertTrue(eval("last_played", "gte", "500", negative))
        assertFalse(eval("last_played", "lt", "500", negative))
    }

    @Test
    fun lastPlayedUsesDaysSincePlay() {
        val day = 86_400_000L
        val now = 1_000_000_000_000L
        val tenDaysAgo = pool("p", lastPlayedAtMs = now - 10 * day)
        assertTrue(eval("last_played", "eq", "10", tenDaysAgo, now))
        assertTrue(eval("last_played", "gt", "9.5", tenDaysAgo, now))
        assertFalse(eval("last_played", "gt", "10", tenDaysAgo, now))
        assertTrue(eval("last_played", "gte", "10", tenDaysAgo, now))
        assertTrue(eval("last_played", "lt", "10.5", tenDaysAgo, now))
        assertTrue(eval("last_played", "between", "5-15", tenDaysAgo, now))
        assertFalse(eval("last_played", "between", "11-20", tenDaysAgo, now))

        val future = pool("f", lastPlayedAtMs = now + 5 * day)
        assertTrue(eval("last_played", "eq", "0", future, now))
        assertTrue(eval("last_played", "lt", "1", future, now))

        val halfWeek = pool("h", lastPlayedAtMs = now - 5 * day - 12 * 3_600_000L)
        assertTrue(eval("last_played", "eq", "5.5", halfWeek, now))
        assertTrue(eval("last_played", "gt", "5", halfWeek, now))
        assertTrue(eval("last_played", "lt", "6", halfWeek, now))
    }

    @Test
    fun explicitAndDownloadedBooleanOperators() {
        val explicitSong = pool("e", explicit = true)
        val cleanSong = pool("c", explicit = false)
        assertTrue(eval("explicit", "is_true", "", explicitSong))
        assertFalse(eval("explicit", "is_false", "", explicitSong))
        assertTrue(eval("explicit", "is_false", "", cleanSong))
        assertFalse(eval("explicit", "is_true", "", cleanSong))
        assertTrue(eval("explicit", "eq", "true", explicitSong))
        assertTrue(eval("explicit", "eq", "FALSE", cleanSong))
        assertTrue(eval("explicit", "contains", "tru", explicitSong))

        val downloaded = pool("d", downloaded = true)
        val notDownloaded = pool("nd", downloaded = false)
        assertTrue(eval("downloaded", "is_true", "", downloaded))
        assertFalse(eval("downloaded", "is_false", "", downloaded))
        assertTrue(eval("downloaded", "is_false", "", notDownloaded))
        assertFalse(eval("downloaded", "is_true", "", notDownloaded))
        assertTrue(eval("downloaded", "eq", "true", downloaded))
        assertTrue(eval("downloaded", "eq", "false", notDownloaded))
    }

    @Test
    fun selectSortsByEveryKey() {
        val s1 = pool(
            "s1", title = "beta", artists = "Zed", album = null, year = null,
            duration = "0:30", addedAtMs = 300, plays = 3, lastPlayedAtMs = 100,
        )
        val s2 = pool(
            "s2", title = "Alpha", artists = "amy", album = "M2", year = "1999",
            durationMs = 240_000, addedAtMs = 100, plays = 1, lastPlayedAtMs = 300,
        )
        val s3 = pool(
            "s3", title = "gamma", artists = "Bob", album = "M1", year = "2005",
            duration = "3:02", addedAtMs = 200, plays = 2, lastPlayedAtMs = 200,
        )
        val pool = listOf(s1, s2, s3)

        fun ids(sort: String, desc: Boolean) =
            SmartMixes.select(pool, SmartRules(sort = sort, descending = desc, limit = 100), 0L).map { it.videoId }

        assertEquals(listOf("s2", "s3", "s1"), ids("added", false))
        assertEquals(listOf("s1", "s3", "s2"), ids("added", true))
        assertEquals(listOf("s2", "s1", "s3"), ids("title", false))
        assertEquals(listOf("s3", "s1", "s2"), ids("title", true))
        assertEquals(listOf("s2", "s3", "s1"), ids("artist", false))
        assertEquals(listOf("s1", "s3", "s2"), ids("artist", true))
        assertEquals(listOf("s3", "s2", "s1"), ids("album", false))
        assertEquals(listOf("s1", "s2", "s3"), ids("album", true))
        assertEquals(listOf("s1", "s2", "s3"), ids("year", false))
        assertEquals(listOf("s3", "s2", "s1"), ids("year", true))
        assertEquals(listOf("s1", "s3", "s2"), ids("duration", false))
        assertEquals(listOf("s2", "s3", "s1"), ids("duration", true))
        assertEquals(listOf("s2", "s3", "s1"), ids("plays", false))
        assertEquals(listOf("s1", "s3", "s2"), ids("plays", true))
        assertEquals(listOf("s1", "s3", "s2"), ids("last_played", false))
        assertEquals(listOf("s2", "s3", "s1"), ids("last_played", true))
        assertEquals(listOf("s2", "s3", "s1"), ids("unknown", false))
        assertEquals(listOf("s1", "s3", "s2"), ids("unknown", true))
    }

    @Test
    fun selectAppliesLimitAfterSorting() {
        val pool = (1..5).map { n -> pool("s$n", addedAtMs = n.toLong()) }
        fun ids(limit: Int, sort: String = "added") =
            SmartMixes.select(pool, SmartRules(sort = sort, descending = true, limit = limit), 0L).map { it.videoId }

        assertEquals(listOf("s5", "s4"), ids(2))
        assertEquals(listOf("s5", "s4", "s3", "s2", "s1"), ids(1000))
        assertEquals(listOf("s5"), ids(0))
        assertEquals(listOf("s5"), ids(-10))
        assertEquals(3, ids(3, sort = "shuffle").size)
    }

    @Test
    fun selectFiltersBeforeSorting() {
        val pool = listOf(
            pool("low", plays = 0, addedAtMs = 3),
            pool("high", plays = 5, addedAtMs = 1),
            pool("mid", plays = 2, addedAtMs = 2),
        )
        val rules = SmartRules(
            conditions = listOf(SmartCondition("plays", "gte", "2")),
            sort = "plays",
            descending = true,
            limit = 10,
        )
        assertEquals(listOf("high", "mid"), SmartMixes.select(pool, rules, 0L).map { it.videoId })
        assertEquals(
            listOf("low", "mid", "high"),
            SmartMixes.select(pool, SmartRules(sort = "added", descending = true, limit = 10), 0L).map { it.videoId },
        )
    }

    @Test
    fun shuffleIsSeededDeterministicAndIgnoresDescending() {
        val pool = (1..12).map { n -> pool("s$n", addedAtMs = n.toLong()) }

        fun expectedShuffle(seed: Long, list: List<PoolSong>): List<String> {
            val copy = list.toMutableList()
            val rng = Random(seed)
            for (i in copy.lastIndex downTo 1) {
                val j = rng.nextInt(i + 1)
                val tmp = copy[i]
                copy[i] = copy[j]
                copy[j] = tmp
            }
            return copy.map { it.song.videoId }
        }

        val defaultExpected = expectedShuffle(0x51F5EEDL, pool)
        val asc = SmartRules(sort = "shuffle", descending = false, limit = 100)
        val desc = SmartRules(sort = "shuffle", descending = true, limit = 100)
        assertEquals(defaultExpected, SmartMixes.select(pool, asc, 0L).map { it.videoId })
        assertEquals(defaultExpected, SmartMixes.select(pool, desc, 0L).map { it.videoId })
        assertEquals(defaultExpected, SmartMixes.select(pool, asc, 0L).map { it.videoId })
        assertEquals(pool.map { it.song.videoId }.toSet(), defaultExpected.toSet())
        assertEquals(defaultExpected.size, defaultExpected.toSet().size)

        val custom = SmartMixes.select(pool, asc.copy(limit = 100), 0L, seed = 12345L).map { it.videoId }
        assertEquals(expectedShuffle(12345L, pool), custom)
        assertEquals(expectedShuffle(12345L, pool).take(4), SmartMixes.select(pool, asc.copy(limit = 4), 0L, seed = 12345L).map { it.videoId })
    }

    @Test
    fun presetsCoverExpectedKeysAndRules() {
        assertEquals(
            listOf("recent", "most_played", "forgotten", "quick", "long", "clean", "offline", "shuffle_all"),
            SmartMixes.PRESETS.map { it.key },
        )
        assertEquals(SmartMixes.PRESETS.size, SmartMixes.PRESETS.map { it.key }.toSet().size)
        for (preset in SmartMixes.PRESETS) {
            assertEquals(preset, SmartMixes.preset(preset.key))
            assertEquals("preset ${preset.key}", preset.rules, SmartRules.fromJson(preset.rules.toJson()))
            assertTrue("preset ${preset.key} name", preset.name.isNotBlank())
            assertTrue("preset ${preset.key} icon", preset.icon.isNotBlank())
            assertTrue("preset ${preset.key} description", preset.description.isNotBlank())
        }
        assertNull(SmartMixes.preset("missing"))
        assertNull(SmartMixes.preset(""))
        assertEquals(
            SmartRules(
                conditions = listOf(
                    SmartCondition("plays", "gte", "2"),
                    SmartCondition("last_played", "gt", "30"),
                ),
                sort = "plays",
                descending = true,
                limit = 50,
            ),
            SmartMixes.preset("forgotten")!!.rules,
        )
        assertEquals("added", SmartMixes.preset("recent")!!.rules.sort)
        assertEquals("shuffle", SmartMixes.preset("shuffle_all")!!.rules.sort)
    }

    @Test
    fun poolSongDurationAndYear() {
        assertEquals(123, PoolSong(song("x", durationMs = 123_456L, duration = "9:59")).durationSec)
        assertEquals(62, PoolSong(song("x", duration = "1:02")).durationSec)
        assertEquals(0, PoolSong(song("x")).durationSec)
        assertEquals(1999, PoolSong(song("x", year = "1999")).year)
        assertNull(PoolSong(song("x")).year)
        assertNull(PoolSong(song("x", year = "not-a-year")).year)
    }
}
