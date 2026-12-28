package com.sivmusic.android.data.smart

import com.sivmusic.android.data.model.Song
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

/** A saved song plus the usage numbers smart mixes filter and sort on. */
data class PoolSong(
    val song: Song,
    val addedAtMs: Long = 0L,
    val plays: Int = 0,
    val lastPlayedAtMs: Long = 0L,
    val downloaded: Boolean = false,
) {
    val durationSec: Int get() = if (song.durationMs > 0L) (song.durationMs / 1000L).toInt() else song.durationSeconds
    val year: Int? get() = song.year?.toIntOrNull()
}

data class SmartCondition(val field: String, val op: String, val value: String)

data class SmartRules(
    val matchAll: Boolean = true,
    val conditions: List<SmartCondition> = emptyList(),
    val sort: String = "added",
    val descending: Boolean = true,
    val limit: Int = 100,
) {
    fun toJson(): String = JSONObject().apply {
        put("match_all", matchAll)
        put("conditions", JSONArray().apply {
            conditions.forEach { c ->
                put(JSONObject().put("field", c.field).put("op", c.op).put("value", c.value))
            }
        })
        put("sort", sort)
        put("descending", descending)
        put("limit", limit)
    }.toString()

    companion object {
        val EMPTY = SmartRules()
        val FIELDS = listOf("title", "artist", "album", "year", "duration", "plays", "last_played", "explicit", "downloaded")
        val OPS = listOf("contains", "not_contains", "eq", "not_eq", "gt", "gte", "lt", "lte", "is_true", "is_false", "between")
        val SORTS = listOf("added", "title", "artist", "album", "year", "duration", "plays", "last_played", "shuffle")

        fun fromJson(raw: String?): SmartRules {
            if (raw.isNullOrBlank()) return EMPTY
            return try {
                val o = JSONObject(raw)
                val conds = ArrayList<SmartCondition>()
                o.optJSONArray("conditions")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val c = arr.optJSONObject(i) ?: continue
                        val field = c.optString("field").lowercase()
                        val op = c.optString("op").lowercase()
                        val value = c.opt("value")?.toString().orEmpty().trim()
                        if (field in FIELDS && op in OPS) conds += SmartCondition(field, op, value)
                    }
                }
                SmartRules(
                    matchAll = o.optBoolean("match_all", true),
                    conditions = conds,
                    sort = o.optString("sort", "added").takeIf { it in SORTS } ?: "added",
                    descending = o.optBoolean("descending", true),
                    limit = o.optInt("limit", 100).coerceIn(1, 1000),
                )
            } catch (_: Throwable) {
                EMPTY
            }
        }
    }
}

data class SmartPreset(
    val key: String,
    val name: String,
    val icon: String,
    val description: String,
    val rules: SmartRules,
)

object SmartMixes {
    val PRESETS: List<SmartPreset> = listOf(
        SmartPreset("recent", "Recently added", "clock", "Fresh in your library", SmartRules(sort = "added", descending = true, limit = 50)),
        SmartPreset("most_played", "Most played", "fire", "Your heavy rotation", SmartRules(conditions = listOf(SmartCondition("plays", "gte", "1")), sort = "plays", descending = true, limit = 50)),
        SmartPreset("forgotten", "Forgotten favorites", "sparkles", "Played before, quiet for 30 days", SmartRules(conditions = listOf(SmartCondition("plays", "gte", "2"), SmartCondition("last_played", "gt", "30")), sort = "plays", descending = true, limit = 50)),
        SmartPreset("quick", "Quick picks", "bolt", "Under three minutes", SmartRules(conditions = listOf(SmartCondition("duration", "lte", "180")), sort = "plays", descending = true, limit = 50)),
        SmartPreset("long", "Long players", "wave", "Six minutes and up", SmartRules(conditions = listOf(SmartCondition("duration", "gte", "360")), sort = "added", descending = true, limit = 50)),
        SmartPreset("clean", "Clean versions", "check", "No explicit tracks", SmartRules(conditions = listOf(SmartCondition("explicit", "is_false", "")), sort = "added", descending = true, limit = 100)),
        SmartPreset("offline", "Offline shelf", "download", "Downloaded for offline listening", SmartRules(conditions = listOf(SmartCondition("downloaded", "is_true", "")), sort = "added", descending = true, limit = 200)),
        SmartPreset("shuffle_all", "Deep shuffle", "shuffle", "Random 100 from everything saved", SmartRules(sort = "shuffle", limit = 100)),
    )

    fun preset(key: String): SmartPreset? = PRESETS.firstOrNull { it.key == key }

    fun select(pool: List<PoolSong>, rules: SmartRules, nowMs: Long = System.currentTimeMillis(), seed: Long = 0x51F5EEDL): List<Song> {
        val filtered = pool.filter { p -> matches(p, rules, nowMs) }
        val sorted: List<PoolSong> = when (rules.sort) {
            "shuffle" -> {
                val copy = filtered.toMutableList()
                val rng = Random(seed)
                for (i in copy.lastIndex downTo 1) {
                    val j = rng.nextInt(i + 1)
                    val tmp = copy[i]; copy[i] = copy[j]; copy[j] = tmp
                }
                copy
            }
            "title" -> filtered.sortedBy { it.song.title.lowercase() }
            "artist" -> filtered.sortedBy { it.song.artists.lowercase() }
            "album" -> filtered.sortedBy { (it.song.album ?: "\uFFFF").lowercase() }
            "year" -> filtered.sortedBy { it.year ?: Int.MIN_VALUE }
            "duration" -> filtered.sortedBy { it.durationSec }
            "plays" -> filtered.sortedBy { it.plays }
            "last_played" -> filtered.sortedBy { it.lastPlayedAtMs }
            else -> filtered.sortedBy { it.addedAtMs }
        }
        val ordered = if (rules.descending && rules.sort != "shuffle") sorted.reversed() else sorted
        return ordered.take(rules.limit.coerceIn(1, 1000)).map { it.song }
    }

    fun matches(p: PoolSong, rules: SmartRules, nowMs: Long): Boolean {
        if (rules.conditions.isEmpty()) return true
        return if (rules.matchAll) rules.conditions.all { eval(it, p, nowMs) } else rules.conditions.any { eval(it, p, nowMs) }
    }

    fun eval(c: SmartCondition, p: PoolSong, nowMs: Long): Boolean {
        val v = c.value
        return when (c.field) {
            "title" -> textMatch(p.song.title, c.op, v)
            "artist" -> textMatch(p.song.artists, c.op, v)
            "album" -> textMatch(p.song.album.orEmpty(), c.op, v)
            "year" -> numericMatch(p.year?.toDouble(), c.op, v)
            "duration" -> numericMatch(p.durationSec.toDouble(), c.op, v)
            "plays" -> numericMatch(p.plays.toDouble(), c.op, v)
            "last_played" -> {
                if (p.lastPlayedAtMs <= 0L) {
                    c.op == "gt" || c.op == "gte"
                } else {
                    val days = (nowMs - p.lastPlayedAtMs).coerceAtLeast(0L) / 86_400_000.0
                    numericMatch(days, c.op, v)
                }
            }
            "explicit" -> when (c.op) { "is_true" -> p.song.explicit; "is_false" -> !p.song.explicit; else -> textMatch(p.song.explicit.toString(), c.op, v) }
            "downloaded" -> when (c.op) { "is_true" -> p.downloaded; "is_false" -> !p.downloaded; else -> textMatch(p.downloaded.toString(), c.op, v) }
            else -> true
        }
    }

    private fun textMatch(hay: String, op: String, needle: String): Boolean {
        val a = hay.lowercase()
        val b = needle.lowercase()
        return when (op) {
            "contains" -> a.contains(b)
            "not_contains" -> !a.contains(b)
            "eq" -> a == b
            "not_eq" -> a != b
            else -> false
        }
    }

    private fun numericMatch(x: Double?, op: String, raw: String): Boolean {
        if (x == null) return false
        if (op == "between") {
            val parts = raw.split(',', '-').mapNotNull { it.trim().toDoubleOrNull() }
            if (parts.size != 2) return false
            val lo = minOf(parts[0], parts[1]); val hi = maxOf(parts[0], parts[1])
            return x in lo..hi
        }
        val n = raw.toDoubleOrNull() ?: return false
        return when (op) {
            "eq" -> x == n
            "not_eq" -> x != n
            "gt" -> x > n
            "gte" -> x >= n
            "lt" -> x < n
            "lte" -> x <= n
            else -> false
        }
    }
}
