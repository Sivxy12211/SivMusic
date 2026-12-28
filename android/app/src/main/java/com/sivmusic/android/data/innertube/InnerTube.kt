package com.sivmusic.android.data.innertube

import com.sivmusic.android.data.model.AlbumPage
import com.sivmusic.android.data.model.ArtistPage
import com.sivmusic.android.data.model.BrowseItem
import com.sivmusic.android.data.model.HistoryGroup
import com.sivmusic.android.data.model.HomePage
import com.sivmusic.android.data.model.LyricsResult
import com.sivmusic.android.data.model.MoodSection
import com.sivmusic.android.data.model.NextResult
import com.sivmusic.android.data.model.PlaylistContinuation
import com.sivmusic.android.data.model.PlaylistPage
import com.sivmusic.android.data.model.ResolvedStream
import com.sivmusic.android.data.model.SearchResults
import com.sivmusic.android.data.model.SearchSuggestions
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

class InnerTubeException(
    message: String,
    val code: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Anonymous InnerTube transport + endpoint facade (port of `crates/innertube`). Signed-out
 * only: metadata goes through WEB_REMIX, streams fall back across direct-URL clients.
 */
class InnerTube(
    private val http: OkHttpClient,
    private val clients: Map<String, YouTubeClient>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = BASE_URL,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val visitorData = AtomicReference<String?>(null)
    private val visitorMutex = Mutex()
    private val sts = AtomicReference<Int?>(null)
    private val stsFetchedAt = AtomicLong(0L)
    private val stsMutex = Mutex()

    fun client(key: String): YouTubeClient =
        clients[key] ?: throw InnerTubeException("Unknown client identity: $key")

    // ---- transport ---------------------------------------------------------------------------

    private suspend fun contextFor(client: YouTubeClient): JSONObject =
        client.toContext(ensureVisitorData())

    /** Bootstrap `visitorData` from `sw.js_data`. Returns null on any failure; callers proceed anonymous. */
    suspend fun ensureVisitorData(): String? {
        visitorData.get()?.let { return it }
        return visitorMutex.withLock {
            visitorData.get() ?: fetchVisitorData()?.also { visitorData.set(it) }
        }
    }

    private suspend fun fetchVisitorData(): String? = withContext(io) {
        try {
            val ua = clients[ClientRegistry.METADATA_CLIENT]?.userAgent
            val req = Request.Builder().url(SW_JS_DATA_URL).apply {
                if (!ua.isNullOrEmpty()) header("User-Agent", ua)
            }.get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val text = readBoundedBody(resp) ?: return@withContext null
                parseVisitorData(text)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /** Cache signature timestamp for 6 hours; null when YouTube's player hash/JS can't be read. */
    suspend fun ensureSts(): Int? {
        val cached = sts.get()
        if (cached != null && nowMs() - stsFetchedAt.get() < STS_TTL_MS) return cached
        return stsMutex.withLock {
            val again = sts.get()
            if (again != null && nowMs() - stsFetchedAt.get() < STS_TTL_MS) return@withLock again
            fetchSts()?.also {
                sts.set(it)
                stsFetchedAt.set(nowMs())
            }
        }
    }

    private suspend fun fetchSts(): Int? = withContext(io) {
        try {
            val ua = clients[ClientRegistry.METADATA_CLIENT]?.userAgent
            val iframe = getText(IFRAME_API_URL, ua) ?: return@withContext null
            val hash = PLAYER_HASH_RE.find(iframe)?.groupValues?.getOrNull(1)
                ?: return@withContext null
            val js = getText(
                "https://www.youtube.com/s/player/$hash/player_ias.vflset/en_GB/base.js",
                ua,
            ) ?: return@withContext null
            STS_RE.find(js)?.groupValues?.getOrNull(1)?.toIntOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun getText(url: String, userAgent: String?): String? {
        val req = Request.Builder().url(url).apply {
            if (!userAgent.isNullOrEmpty()) header("User-Agent", userAgent)
        }.get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return readBoundedBody(resp) ?: return null
        }
    }

    /**
     * Reads at most [MAX_RESPONSE_BYTES] without buffering more: checks the declared length, then
     * pulls at most one byte past the cap from the source. Returns null when the body is larger.
     */
    private fun readBoundedBody(resp: Response): String? {
        val body = resp.body
        if (body.contentLength() > MAX_RESPONSE_BYTES) return null
        val source = body.source()
        if (source.request(MAX_RESPONSE_BYTES.toLong() + 1L)) return null
        return source.buffer.readString(Charsets.UTF_8)
    }

    private suspend fun post(path: String, client: YouTubeClient, body: JSONObject): JSONObject {
        if (!body.has("context")) body.put("context", contextFor(client))
        return withContext(io) { retrying { execute(path, client, body) } }
    }

    private suspend fun retrying(block: suspend () -> JSONObject): JSONObject {
        var last: Throwable? = null
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            attempt++
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: InnerTubeException) {
                if (e.code == null || e.code in 500..599) last = e else throw e
            } catch (e: IOException) {
                last = e
            }
            if (attempt < MAX_ATTEMPTS) delay(RETRY_BASE_MS shl (attempt - 1))
        }
        throw last ?: InnerTubeException("Request failed after $MAX_ATTEMPTS attempts")
    }

    private fun execute(path: String, client: YouTubeClient, body: JSONObject): JSONObject {
        val url = "${baseUrl.trimEnd('/')}/$path?prettyPrint=false".toHttpUrl()
        val vd = visitorData.get()
        val builder = Request.Builder()
            .url(url)
            .header("content-type", "application/json")
            .header("accept", "application/json")
            .header("x-goog-api-format-version", "1")
            .header("x-youtube-client-name", client.clientId)
            .header("x-youtube-client-version", client.clientVersion)
            .header("x-origin", ORIGIN)
            .header("referer", REFERER)
            .header("user-agent", client.userAgent)
            .header("accept-language", "en-US,en;q=0.9")
        if (!vd.isNullOrEmpty()) builder.header("x-goog-visitor-id", vd)
        val request = builder.post(body.toString().toRequestBody(JSON_MEDIA)).build()
        http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw InnerTubeException("HTTP ${resp.code} on $path", resp.code)
            }
            val raw = readBoundedBody(resp)
                ?: throw InnerTubeException("Response too large on $path", resp.code)
            return Json.parse(raw) ?: throw InnerTubeException("Malformed JSON from $path", resp.code)
        }
    }

    // ---- browse ------------------------------------------------------------------------------

    suspend fun browse(
        browseId: String? = null,
        params: String? = null,
        continuation: String? = null,
        clientKey: String = ClientRegistry.METADATA_CLIENT,
    ): JSONObject {
        val client = client(clientKey)
        val body = JSONObject()
        if (browseId != null) body.put("browseId", browseId)
        if (params != null) body.put("params", params)
        if (continuation != null) body.put("continuation", continuation)
        return post("browse", client, body)
    }

    suspend fun home(params: String? = null): HomePage =
        Parsers.parseHome(browse(browseId = "FEmusic_home", params = params))

    suspend fun moods(): List<MoodSection> =
        Parsers.parseMoods(browse(browseId = "FEmusic_moods_and_genres"))

    /** Mood/genre grid: several shelves flattened, de-duplicated by id (desktop issue #355). */
    suspend fun moodCategory(params: String): List<BrowseItem> {
        val items = Parsers.parseLibrary(
            browse(browseId = "FEmusic_moods_and_genres_category", params = params),
        )
        val seen = HashSet<String>()
        return items.filter { seen.add(it.id) }
    }

    suspend fun history(): List<HistoryGroup> =
        Parsers.parseHistory(browse(browseId = "FEmusic_history"))

    suspend fun album(browseId: String): AlbumPage =
        Parsers.parseAlbum(browse(browseId = browseId))

    suspend fun artist(browseId: String): ArtistPage =
        Parsers.parseArtist(browse(browseId = browseId), browseId)

    suspend fun playlist(browseId: String): PlaylistPage =
        Parsers.parsePlaylist(browse(browseId = playlistBrowseId(browseId)))

    suspend fun playlistContinuation(token: String): PlaylistContinuation =
        Parsers.parsePlaylistContinuation(browse(continuation = token))

    suspend fun browseGrid(browseId: String, params: String? = null): List<BrowseItem> {
        val items = Parsers.parseLibrary(browse(browseId = browseId, params = params))
        val seen = HashSet<String>()
        return items.filter { seen.add(it.id) }
    }

    // ---- search ------------------------------------------------------------------------------

    suspend fun searchAll(query: String): SearchResults {
        val client = client(ClientRegistry.METADATA_CLIENT)
        val body = JSONObject().put("query", query)
        return Parsers.parseSearchAll(post("search", client, body))
    }

    /** [filter] null = mixed; otherwise one of the `FILTER_*` constants. */
    suspend fun searchFiltered(query: String, filter: String?): List<BrowseItem> {
        val client = client(ClientRegistry.METADATA_CLIENT)
        val body = JSONObject().put("query", query)
        if (filter != null) body.put("params", filter)
        return Parsers.parseSearchCards(post("search", client, body))
    }

    suspend fun searchSuggestions(input: String): SearchSuggestions {
        val client = client(ClientRegistry.METADATA_CLIENT)
        val body = JSONObject().put("input", input)
        return Parsers.parseSearchSuggestions(post("music/get_search_suggestions", client, body))
    }

    // ---- next --------------------------------------------------------------------------------

    suspend fun next(videoId: String? = null, playlistId: String? = null): NextResult {
        val client = client(ClientRegistry.METADATA_CLIENT)
        val body = JSONObject().put("isAudioOnly", true)
        if (videoId != null) body.put("videoId", videoId)
        if (playlistId != null) body.put("playlistId", playlistId)
        return Parsers.parseNext(post("next", client, body))
    }

    // ---- lyrics ------------------------------------------------------------------------------

    /** Timed lyrics via IOS_MUSIC; plain text via WEB_REMIX fallback. */
    suspend fun lyrics(browseId: String): LyricsResult {
        val timed = try {
            Parsers.parseLyrics(browse(browseId = browseId, clientKey = ClientRegistry.LYRICS_TIMED_CLIENT), "youtube")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            LyricsResult()
        }
        if (timed.lines.isNotEmpty() || !timed.plain.isNullOrBlank()) return timed
        return Parsers.parseLyrics(browse(browseId = browseId), "youtube")
    }

    // ---- player ------------------------------------------------------------------------------

    suspend fun playerFor(
        clientKey: String,
        videoId: String,
        playlistId: String? = null,
        lowQuality: Boolean = false,
    ): Parsers.PlayerOutcome {
        val client = client(clientKey)
        val body = JSONObject()
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        if (playlistId != null) body.put("playlistId", playlistId)
        if (client.useSignatureTimestamp) {
            ensureSts()?.let { ts ->
                body.put(
                    "playbackContext",
                    JSONObject().put(
                        "contentPlaybackContext",
                        JSONObject().put("signatureTimestamp", ts),
                    ),
                )
            }
        }
        return Parsers.parsePlayer(post("player", client, body), lowQuality)
    }

    /**
     * Resolve a playable audio stream. Tries the direct-URL chain
     * `VISIONOS` (0.1) -> `VISIONOS_1_02` -> `TVHTML5_SIMPLY`; 1.02 only fills 0.1's slot.
     */
    suspend fun resolveStream(
        videoId: String,
        playlistId: String? = null,
        lowQuality: Boolean = false,
    ): Result<ResolvedStream> {
        var reason: String? = null
        for (key in ClientRegistry.STREAM_FALLBACK_ORDER) {
            val outcome = try {
                playerFor(key, videoId, playlistId, lowQuality)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                reason = "$key: ${e.message}"
                continue
            }
            val stream = outcome.stream
            if (stream != null) return Result.success(stream)
            reason = "$key: ${outcome.status}${outcome.reason?.let { " - $it" }.orEmpty()}"
        }
        return Result.failure(InnerTubeException("No playable stream (${reason ?: "unknown"})"))
    }

    companion object {
        const val BASE_URL = "https://music.youtube.com/youtubei/v1/"
        const val SW_JS_DATA_URL = "https://music.youtube.com/sw.js_data"
        const val IFRAME_API_URL = "https://www.youtube.com/iframe_api"
        const val ORIGIN = "https://music.youtube.com"
        const val REFERER = "https://music.youtube.com/"
        const val FILTER_SONG = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
        const val FILTER_VIDEO = "EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D"
        const val FILTER_ALBUM = "EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D"
        const val FILTER_ARTIST = "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D"
        const val FILTER_COMMUNITY_PLAYLIST = "EgeKAQQoAEABagoQAxAEEAoQCRAF"

        private const val MAX_ATTEMPTS = 3
        private const val RETRY_BASE_MS = 500L
        private const val STS_TTL_MS = 6 * 60 * 60 * 1000L
        private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val PLAYER_HASH_RE = Regex("""player\\?/([0-9A-Za-z_-]+)\\?/""")
        private val STS_RE = Regex("""(?:signatureTimestamp|sts)"?\s*[:=]\s*(\d{4,})""")

        fun playlistBrowseId(id: String): String = when {
            id.startsWith("VL") -> id
            id.startsWith("MPLA") -> "VL$id"
            else -> "VL$id"
        }

        /** `sw.js_data` starts with a `)]}'` guard; visitorData sits in `[0][2]` starting `Cgt`/`Cgs`. */
        fun parseVisitorData(body: String): String? {
            val jsonStart = body.indexOf('[')
            if (jsonStart < 0) return null
            return try {
                val arr = JSONArray(body.substring(jsonStart))
                val inner = arr.optJSONArray(0)?.optJSONArray(2) ?: return null
                for (i in 0 until inner.length()) {
                    val s = inner.optString(i)
                    if (s.startsWith("Cgt") || s.startsWith("Cgs")) return s
                }
                null
            } catch (_: Throwable) {
                null
            }
        }
    }
}
