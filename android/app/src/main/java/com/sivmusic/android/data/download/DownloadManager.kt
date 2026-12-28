package com.sivmusic.android.data.download

import android.content.Context
import com.sivmusic.android.data.db.LibraryStore
import com.sivmusic.android.data.innertube.InnerTube
import com.sivmusic.android.data.model.DownloadEntry
import com.sivmusic.android.data.model.Song
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request

enum class DownloadState { QUEUED, DOWNLOADING, DONE, FAILED }

data class DownloadProgress(
    val videoId: String,
    val state: DownloadState,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Offline audio downloader. Resolves the best direct audio stream with the same fallback chain the
 * player uses, streams it to `filesDir/downloads/<videoId>.<ext>` and records a `downloads` row.
 * Two downloads run at once; every transfer is capped at [MAX_BYTES].
 */
class DownloadManager(
    private val context: Context,
    private val http: OkHttpClient,
    private val innerTube: InnerTube,
    private val store: LibraryStore,
    private val highQuality: () -> Boolean,
    private val isWifiConnected: () -> Boolean = { true },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_CONCURRENT)
    private val jobs = ConcurrentHashMap<String, Job>()
    /** Job registration, commit, cancel and delete transitions; guards [jobs] and [pendingDeletes]. */
    private val commitLock = Any()
    /** Cleanup jobs whose row/file deletion is in flight; enqueue waits for these to finish. */
    private val pendingDeletes = HashMap<String, Job>()
    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress.asStateFlow()

    private val dir: File
        get() = File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    fun enqueue(song: Song) {
        val videoId = song.videoId
        if (!isSafeVideoId(videoId)) return
        if (LocalTrackIds.isLocal(videoId)) return
        val job: Job? = synchronized(commitLock) {
            if (videoId in pendingDeletes) return
            if (jobs[videoId]?.isActive == true) return
            if (jobs.size >= MAX_QUEUE) {
                update(videoId) { DownloadProgress(videoId, DownloadState.FAILED, error = "Queue is full") }
                return
            }
            update(videoId) { DownloadProgress(videoId, DownloadState.QUEUED) }
            scope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                try {
                    semaphore.withPermit { runDownload(song, self) }
                } catch (e: CancellationException) {
                    // Only requeue when the job is still the registered one; cancel()/delete() remove
                    // it first so an explicit cancellation leaves the cleared entry alone.
                    synchronized(commitLock) {
                        if (self != null && jobs[videoId] === self) {
                            jobs.remove(videoId, self)
                            update(videoId) { DownloadProgress(videoId, DownloadState.QUEUED) }
                        }
                    }
                    throw e
                } finally {
                    if (self != null) synchronized(commitLock) { jobs.remove(videoId, self) }
                }
            }.also { jobs[videoId] = it }
        }
        job?.start()
    }

    fun enqueueAll(songs: List<Song>) {
        songs.forEach(::enqueue)
    }

    fun cancel(videoId: String) {
        val job = synchronized(commitLock) {
            val removed = jobs.remove(videoId)
            update(videoId) { null }
            removed
        }
        job?.cancel()
    }

    /**
     * Deletes the download row and file. Returns the cleanup job so callers can await completion;
     * a repeated delete while cleanup is in flight returns the same job without touching new work.
     */
    fun delete(videoId: String): Job {
        val pair = synchronized(commitLock) {
            pendingDeletes[videoId]?.let { return it }
            val cancelJob = jobs.remove(videoId)
            val cleanup = scope.launch {
                val self = currentCoroutineContext()[Job]
                try {
                    store.download(videoId)?.let { entry -> runCatching { File(entry.filePath).delete() } }
                    store.deleteDownload(videoId)
                } finally {
                    synchronized(commitLock) {
                        val removed = if (self == null) {
                            pendingDeletes.remove(videoId) != null
                        } else {
                            pendingDeletes.remove(videoId, self)
                        }
                        if (removed) update(videoId) { null }
                    }
                }
            }
            pendingDeletes[videoId] = cleanup
            Pair(cancelJob, cleanup)
        }
        pair.second.invokeOnCompletion { cause ->
            if (cause != null) {
                synchronized(commitLock) {
                    if (pendingDeletes.remove(videoId, pair.second)) update(videoId) { null }
                }
            }
        }
        pair.first?.cancel()
        return pair.second
    }

    /** Path for a completed download, or null when there is no readable local file. */
    fun localFile(videoId: String): File? {
        val entry = store.download(videoId) ?: return null
        val file = File(entry.filePath)
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun entry(videoId: String): DownloadEntry? = store.download(videoId)

    private suspend fun runDownload(song: Song, self: Job?) {
        val videoId = song.videoId
        currentCoroutineContext().ensureActive()
        val existing = store.download(videoId)
        if (existing != null && File(existing.filePath).exists()) {
            updateFor(videoId, self) {
                DownloadProgress(videoId, DownloadState.DONE, existing.fileSize, existing.fileSize)
            }
            return
        }
        if (!isWifiConnected()) {
            fail(videoId, self, "Waiting for Wi-Fi")
            return
        }
        updateFor(videoId, self) { DownloadProgress(videoId, DownloadState.DOWNLOADING) }
        val stream = innerTube.resolveStream(videoId, lowQuality = !highQuality()).getOrElse { e ->
            fail(videoId, self, e.message ?: "Could not resolve stream")
            return
        }
        if (stream.isHls) {
            fail(videoId, self, "Live streams can't be saved")
            return
        }
        val ext = when {
            stream.mimeType.contains("webm") -> "webm"
            stream.mimeType.contains("mp4") || stream.mimeType.contains("m4a") -> "m4a"
            else -> "audio"
        }
        val target = File(dir, "$videoId.$ext")
        var tmp: File? = null
        try {
            if (!isSupportedStreamUrl(stream.url)) {
                fail(videoId, self, "Unsupported stream URL")
                return
            }
            val request = Request.Builder().url(stream.url).header("User-Agent", USER_AGENT).get().build()
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    fail(videoId, self, "HTTP ${resp.code}")
                    return
                }
                val body = resp.body
                val total = body.contentLength().takeIf { it > 0L } ?: 0L
                if (total > MAX_BYTES) {
                    fail(videoId, self, "File is larger than ${MAX_BYTES / (1024 * 1024)} MB")
                    return
                }
                // Unique temp per job: a cancelled job winding down must never touch a re-enqueued
                // job's temp file for the same videoId.
                val tempFile = File.createTempFile("dl_$videoId.", ".part", dir)
                tmp = tempFile
                var written = 0L
                var lastEmit = 0L
                body.byteStream().use { input ->
                    tempFile.outputStream().buffered(BUFFER_BYTES).use { output ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            written += read
                            if (written > MAX_BYTES) throw IOException("Download exceeded size cap")
                            output.write(buffer, 0, read)
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= PROGRESS_INTERVAL_MS) {
                                lastEmit = now
                                updateFor(videoId, self) { DownloadProgress(videoId, DownloadState.DOWNLOADING, written, total) }
                            }
                        }
                    }
                }
                if (written <= 0L) throw IOException("Empty response")
                val entry = DownloadEntry(
                    videoId = videoId,
                    title = song.title.ifBlank { stream.title.orEmpty() },
                    artists = song.artists,
                    album = song.album,
                    albumId = song.albumId,
                    durationMs = if (song.durationMs > 0L) song.durationMs else stream.durationMs,
                    thumbnail = song.thumbnail ?: stream.thumbnail,
                    filePath = target.absolutePath,
                    fileSize = written,
                    mime = stream.mimeType,
                    bitrate = stream.bitrate,
                    downloadedAt = System.currentTimeMillis(),
                )
                // Commit and terminal DONE update are atomic with cancel()/delete()'s job removal:
                // once the job is no longer registered, no DB row is written and no DONE is emitted.
                currentCoroutineContext().ensureActive()
                val committed = synchronized(commitLock) {
                    if (self == null || jobs[videoId] !== self || !self.isActive) {
                        false
                    } else {
                        if (target.exists()) target.delete()
                        if (!tempFile.renameTo(target)) {
                            tempFile.copyTo(target, overwrite = true)
                            tempFile.delete()
                        }
                        store.putDownload(entry)
                        update(videoId) { DownloadProgress(videoId, DownloadState.DONE, written, written) }
                        true
                    }
                }
                if (committed) {
                    tmp = null
                } else {
                    runCatching { tempFile.delete() }
                }
            }
        } catch (e: CancellationException) {
            tmp?.let { runCatching { it.delete() } }
            throw e
        } catch (e: Throwable) {
            tmp?.let { runCatching { it.delete() } }
            fail(videoId, self, e.message ?: "Transfer failed")
        }
    }

    private fun fail(videoId: String, self: Job?, message: String) {
        updateFor(videoId, self) { DownloadProgress(videoId, DownloadState.FAILED, error = message) }
    }

    /** Applies [build] only while [self] is still the registered job for [videoId]. */
    private fun updateFor(videoId: String, self: Job?, build: (DownloadProgress?) -> DownloadProgress?) {
        synchronized(commitLock) {
            if (self == null || jobs[videoId] !== self) return
            update(videoId, build)
        }
    }

    private fun update(videoId: String, build: (DownloadProgress?) -> DownloadProgress?) {
        _progress.update { current ->
            val map = LinkedHashMap(current)
            val next = build(map[videoId])
            if (next == null) map.remove(videoId) else map[videoId] = next
            if (map.size > MAX_PROGRESS_ENTRIES) {
                val iterator = map.entries.iterator()
                while (map.size > MAX_PROGRESS_ENTRIES && iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.value.state == DownloadState.DONE || entry.value.state == DownloadState.FAILED) {
                        iterator.remove()
                    }
                }
            }
            map
        }
    }

    fun clearFinished() {
        _progress.update { current ->
            current.filterValues { it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING }
        }
    }

    fun dispose() {
        synchronized(commitLock) {
            jobs.clear()
            pendingDeletes.clear()
            _progress.value = emptyMap()
        }
        scope.cancel()
    }

    private object LocalTrackIds {
        fun isLocal(videoId: String): Boolean = videoId.startsWith("local:")
    }

    companion object {
        const val DIR_NAME = "downloads"
        const val MAX_CONCURRENT = 2
        const val MAX_QUEUE = 64
        const val MAX_BYTES = 200L * 1024L * 1024L
        const val MAX_PROGRESS_ENTRIES = 256
        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 120L
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

        /** True when [id] is safe to use as a download file name (no path or extension tricks). */
        fun isSafeVideoId(id: String): Boolean = VIDEO_ID_REGEX.matches(id)

        private fun isSupportedStreamUrl(url: String): Boolean =
            url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
    }
}
