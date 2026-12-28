package com.sivmusic.android.data.imports

/** Parsed import input, kept as plain data so it runs identically in JVM tests. */
data class ImportPlan(
    val playlistIds: List<String> = emptyList(),
    val videoIds: List<String> = emptyList(),
    /** Lines from an M3U or CSV that carry `Title - Artist` text but no YouTube id. */
    val textRows: List<ImportRow> = emptyList(),
) {
    val isEmpty: Boolean get() = playlistIds.isEmpty() && videoIds.isEmpty() && textRows.isEmpty()
    val totalHint: Int get() = playlistIds.size + videoIds.size + textRows.size
}

data class ImportRow(val title: String, val artist: String? = null)

/**
 * Understands YouTube / YouTube Music playlist links, bare video ids, M3U files and CSV exports.
 * No network here; `MusicRepository.importPlan` resolves text rows through search.
 */
object PlaylistImporter {
    private val PLAYLIST_PARAM = Regex("""[?&]list=([A-Za-z0-9_-]{10,})""")
    private val VIDEO_URL = Regex("""(?:[?&]v=|youtu\.be/|/shorts/|/watch/|/embed/)([A-Za-z0-9_-]{11})""")
    private val BARE_VIDEO = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val BARE_PLAYLIST = Regex("""^(?:VL|MPLA|PL|RD|OLAK5uy_)[A-Za-z0-9_-]{6,}$""")
    private val EXTINF = Regex("""^#EXTINF:\s*(-?\d+(?:\.\d+)?)\s*,\s*(.+)$""", RegexOption.IGNORE_CASE)

    fun parse(input: String): ImportPlan {
        val playlists = LinkedHashSet<String>()
        val videos = LinkedHashSet<String>()
        val rows = ArrayList<ImportRow>()
        val lines = input.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for (rawLine in lines) {
            val line = rawLine.trim().trim('\uFEFF')
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                EXTINF.find(line)?.let { m -> splitTitleArtist(m.groupValues[2].trim())?.let(rows::add) }
                continue
            }
            if (line.startsWith("#")) continue

            val before = playlists.size + videos.size
            PLAYLIST_PARAM.findAll(line).forEach { playlists += it.groupValues[1] }
            VIDEO_URL.findAll(line).forEach { videos += it.groupValues[1] }
            if (playlists.size + videos.size > before) continue

            val bare = line.trim('"', '\'', ' ', ',')
            if (BARE_PLAYLIST.matches(bare)) {
                playlists += bare
                continue
            }
            if (isVideoId(bare)) {
                videos += bare
                continue
            }
            val fields = splitCsv(line).map(::cleanField)
            if (fields.isEmpty() || fields.all { it.isEmpty() }) continue
            val first = fields[0]
            val lowerFirst = first.lowercase()
            if (lowerFirst in HEADER_WORDS) continue
            val id = when {
                VIDEO_URL.find(first) != null -> VIDEO_URL.find(first)!!.groupValues[1]
                isVideoId(first) -> first
                fields.size > 1 && (VIDEO_URL.find(fields[1]) != null || isVideoId(fields[1])) -> fields[1]
                else -> null
            }
            if (id != null) {
                if (id.length == 11) videos += id else playlists += id
                continue
            }
            val cleaned = fields.filter { it.isNotEmpty() }
            val row = when {
                cleaned.isEmpty() -> null
                cleaned.size >= 2 -> ImportRow(cleaned[0], cleaned[1])
                else -> splitTitleArtist(cleaned[0])
            }
            if (row != null) rows += row
        }
        return ImportPlan(playlists.toList(), videos.toList(), rows)
    }

    private fun isVideoId(text: String): Boolean {
        if (!BARE_VIDEO.matches(text)) return false
        return text.any { it.isDigit() } && text.any { it.isUpperCase() || it == '-' || it == '_' }
    }

    private fun splitTitleArtist(display: String): ImportRow? {
        if (display.isBlank()) return null
        val parts = display.split(" - ", limit = 2)
        return if (parts.size == 2) ImportRow(parts[1].trim(), parts[0].trim()) else ImportRow(display.trim())
    }

    private fun cleanField(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length >= 2 && trimmed.first() == '\'' && trimmed.last() == '\'') {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
    }

    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        var atFieldStart = true
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                quoted && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"')
                    i++
                }
                ch == '"' && quoted -> quoted = false
                ch == '"' && atFieldStart -> {
                    quoted = true
                    atFieldStart = false
                }
                ch == ',' && !quoted -> {
                    out += sb.toString()
                    sb.setLength(0)
                    atFieldStart = true
                }
                else -> {
                    sb.append(ch)
                    atFieldStart = false
                }
            }
            i++
        }
        out += sb.toString()
        return out
    }

    private val HEADER_WORDS = setOf("title", "name", "song", "track", "id", "video", "video_id", "url")
}
