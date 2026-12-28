package com.sivmusic.android.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.sivmusic.android.data.db.LibraryStore
import com.sivmusic.android.data.download.DownloadManager
import com.sivmusic.android.data.innertube.InnerTube
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Call

/**
 * Turns the stable `sivmusic://` media item URIs into playable URLs on the loader thread:
 * - `sivmusic://track/<videoId>`: downloaded file when present, else a resolved googlevideo URL.
 * - `sivmusic://local/<localId>`: the local track's stored `file://` / `content://` URI.
 *
 * Resolved stream URLs are cached briefly because ExoPlayer re-opens the data source on seeks and
 * on retries; every resolution reports the track's loudness so the controller can normalize gain.
 */
@OptIn(UnstableApi::class)
class TrackResolver(
    private val store: LibraryStore,
    private val downloads: DownloadManager,
    private val innerTube: InnerTube,
    private val lowQuality: () -> Boolean,
    private val onLoudness: (String, Double?) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ResolvingDataSource.Resolver {

    private data class CachedStream(val url: String, val loudnessDb: Double?, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, CachedStream>()

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != SCHEME) return dataSpec
        val id = uri.lastPathSegment?.takeIf { it.isNotBlank() }
            ?: throw IOException("Missing track id in $uri")
        return when (uri.host) {
            HOST_LOCAL -> resolveLocal(id, dataSpec)
            HOST_TRACK -> resolveTrack(id, dataSpec)
            else -> throw IOException("Unknown track uri: $uri")
        }
    }

    private fun resolveLocal(localId: String, dataSpec: DataSpec): DataSpec {
        val track = store.localTrack(localId) ?: throw IOException("Local track is no longer in the library")
        return dataSpec.withUri(track.uri.toUri())
    }

    private fun resolveTrack(videoId: String, dataSpec: DataSpec): DataSpec {
        val now = nowMs()
        cache[videoId]?.let { hit ->
            if (hit.expiresAt > now) {
                onLoudness(videoId, hit.loudnessDb)
                return dataSpec.withUri(hit.url.toUri())
            }
            cache.remove(videoId, hit)
        }
        downloads.localFile(videoId)?.let { file ->
            onLoudness(videoId, null)
            return dataSpec.withUri(Uri.fromFile(file))
        }
        val resolved = try {
            runBlocking { innerTube.resolveStream(videoId, lowQuality = lowQuality()) }
        } catch (e: CancellationException) {
            throw IOException("Stream resolve cancelled", e)
        } catch (e: Throwable) {
            throw IOException(e.message ?: "Stream resolve failed", e)
        }.getOrElse { error ->
            throw IOException(error.message ?: "No playable stream", error)
        }
        // InnerTube JSON is untrusted: only http(s) may reach the data source, never file:// or
        // content:// from a crafted player response.
        val streamUrl = resolved.url.takeIf(::isHttpUrl)
            ?: throw IOException("Unsupported stream URL")
        if (cache.size >= MAX_CACHE) cache.clear()
        cache[videoId] = CachedStream(streamUrl, resolved.loudnessDb, nowMs() + CACHE_TTL_MS)
        onLoudness(videoId, resolved.loudnessDb)
        return dataSpec.withUri(streamUrl.toUri())
    }

    companion object {
        const val SCHEME = "sivmusic"
        const val HOST_TRACK = "track"
        const val HOST_LOCAL = "local"
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
        private const val MAX_CACHE = 16
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/140.0.0.0 Mobile Safari/537.36"

        /** InnerTube JSON is untrusted: resolved streams must be http(s), never file/content. */
        internal fun isHttpUrl(url: String): Boolean =
            url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

        fun trackUri(videoId: String): Uri = Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST_TRACK)
            .appendPath(videoId)
            .build()

        fun localUri(localId: String): Uri = Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST_LOCAL)
            .appendPath(localId)
            .build()

        /** Media data source: resolves `sivmusic://` URIs, then serves files/content and HTTP(S). */
        fun dataSourceFactory(
            context: Context,
            mediaHttp: Call.Factory,
            resolver: TrackResolver,
        ): DataSource.Factory {
            val httpFactory = OkHttpDataSource.Factory(mediaHttp).setUserAgent(USER_AGENT)
            return ResolvingDataSource.Factory(
                DefaultDataSource.Factory(context.applicationContext, httpFactory),
                resolver,
            )
        }
    }
}
