package com.sivmusic.android.data.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.sivmusic.android.data.db.LibraryStore
import com.sivmusic.android.data.model.LocalTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Scans on-device audio through MediaStore and keeps readable rows in `local_tracks`. */
class LocalMediaStore(private val context: Context, private val store: LibraryStore) {

    fun hasPermission(): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
        else ->
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun scan(): Int = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext -1
        val found = ArrayList<LocalTrack>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.ALBUM_ID)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.TRACK)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.DATE_ADDED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.Audio.Media.RELATIVE_PATH)
            else add(MediaStore.Audio.Media.DATA)
        }.toTypedArray()
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 0"
        context.contentResolver.query(
            collection,
            projection,
            selection,
            null,
            "${MediaStore.Audio.Media.ARTIST} COLLATE NOCASE ASC, ${MediaStore.Audio.Media.ALBUM} COLLATE NOCASE ASC, ${MediaStore.Audio.Media.TRACK} ASC",
        )?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val trackIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val nameIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val addedIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val folderCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Audio.Media.RELATIVE_PATH else MediaStore.Audio.Media.DATA
            val folderIdx = c.getColumnIndex(folderCol)
            while (c.moveToNext() && found.size < MAX_TRACKS) {
                val id = c.getLong(idIdx)
                val title = c.getString(titleIdx)?.trim().orEmpty().ifEmpty { c.getString(nameIdx).orEmpty() }
                val rawArtist = c.getString(artistIdx)?.trim().orEmpty()
                val artist = if (rawArtist.isEmpty() || rawArtist == "<unknown>") "Unknown artist" else rawArtist
                val album = c.getString(albumIdx)?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" }
                val albumId = c.getLong(albumIdIdx)
                val track = c.getInt(trackIdx)
                val folder = if (folderIdx >= 0) c.getString(folderIdx) else null
                found += LocalTrack(
                    id = id.toString(),
                    uri = ContentUris.withAppendedId(collection, id).toString(),
                    title = title,
                    artists = artist,
                    album = album,
                    albumId = albumId.toString(),
                    durationMs = c.getLong(durIdx),
                    trackNo = if (track > 1000) track / 1000 else track,
                    fileName = c.getString(nameIdx).orEmpty(),
                    folder = folder,
                    addedAt = c.getLong(addedIdx) * 1000L,
                )
            }
        }
        store.upsertLocalTracks(found)
        found.size
    }

    fun tracks(): List<LocalTrack> = store.localTracks()

    fun coverUri(track: LocalTrack): Uri? {
        val albumId = track.albumId?.toLongOrNull() ?: return null
        return ContentUris.withAppendedId(ALBUM_ART_URI, albumId)
    }

    companion object {
        const val MAX_TRACKS = 5000
        private val ALBUM_ART_URI: Uri = "content://media/external/audio/albumart".toUri()
    }
}
