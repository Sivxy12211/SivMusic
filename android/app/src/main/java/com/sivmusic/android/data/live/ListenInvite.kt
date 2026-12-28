package com.sivmusic.android.data.live

import java.net.URLDecoder
import java.net.URLEncoder

/** A parsed Listen Together invite. [server] is null when the invite targets the built-in server. */
data class ParsedInvite(val server: String?, val code: String)

/**
 * Invite strings shared with the desktop app: a bare `CODE` on the default server, `CODE@host` on
 * any other, and room links that carry either form. `wss://` and `/ws` are implied.
 */
object ListenInvite {
    const val DEFAULT_SERVER = "wss://sync.sivmusic.app/ws"

    private val LINK = Regex(
        """^(?:sivmusic://listen/([^/?#\s]+)/?|https://sivmusic\.app/listen/?#(\S+))$""",
        RegexOption.IGNORE_CASE,
    )
    private val SCHEME = Regex("""^[a-z][a-z0-9+.-]*://""", RegexOption.IGNORE_CASE)

    fun isDefaultServer(serverUrl: String): Boolean {
        val trimmed = serverUrl.trim()
        if (trimmed.isEmpty()) return true
        return ListenTogetherClient.normalizeUrl(trimmed)?.equals(DEFAULT_SERVER, ignoreCase = true) == true
    }

    fun makeInvite(serverUrl: String, code: String): String {
        val roomCode = code.trim().uppercase()
        if (roomCode.isEmpty()) return ""
        if (isDefaultServer(serverUrl)) return roomCode
        val normalized = ListenTogetherClient.normalizeUrl(serverUrl) ?: return roomCode
        val host = normalized.substringAfter("://").removeSuffix("/ws")
        return "$roomCode@$host"
    }

    fun makeLink(serverUrl: String, code: String): String {
        val invite = makeInvite(serverUrl, code)
        if (invite.isEmpty()) return ""
        val encoded = URLEncoder.encode(invite, "UTF-8")
            .replace("%40", "@")
            .replace("%3A", ":")
        return "https://sivmusic.app/listen/#$encoded"
    }

    fun parse(raw: String): ParsedInvite? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (SCHEME.containsMatchIn(s)) return parseLink(s)
        val at = s.lastIndexOf('@')
        if (at < 0) return ParsedInvite(null, s.uppercase())
        val code = s.substring(0, at).trim().uppercase()
        val hostRaw = s.substring(at + 1).trim()
        if (code.isEmpty() || hostRaw.isEmpty()) return null
        var server = if (SCHEME.containsMatchIn(hostRaw)) hostRaw else "wss://$hostRaw"
        if (!server.substringAfter("://").contains('/')) server = "$server/ws"
        val normalized = ListenTogetherClient.normalizeUrl(server) ?: return null
        return ParsedInvite(normalized, code)
    }

    private fun parseLink(raw: String): ParsedInvite? {
        val match = LINK.matchEntire(raw) ?: return null
        val payload = match.groupValues[1].ifEmpty { match.groupValues[2] }
        val decoded = try {
            URLDecoder.decode(payload, "UTF-8")
        } catch (_: Throwable) {
            return null
        }
        if (SCHEME.containsMatchIn(decoded)) return null
        return parse(decoded)
    }
}
