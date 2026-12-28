package com.sivmusic.android.data.db

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction

/**
 * Single SQLite database for all user-owned Android data: saved library, playlists, downloads,
 * play history, search history, local audio files, smart playlists and key/value metadata.
 * Schema changes are additive and versioned; migrations never drop user rows.
 */
class SivDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    NAME,
    null,
    VERSION,
) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        SCHEMA.forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the initial schema. Future versions append additive migrations here.
        if (oldVersion < 1) onCreate(db)
    }

    // The helper owns one shared SQLiteDatabase; closing it after a read races with writers and
    // forces a reopen on the next call.
    fun <T> read(block: (SQLiteDatabase) -> T): T = block(readableDatabase)

    inline fun <T> write(block: (SQLiteDatabase) -> T): T =
        writableDatabase.transaction { block(this) }

    companion object {
        const val NAME = "sivmusic.db"
        const val VERSION = 1

        private val SCHEMA = listOf(
            """
            CREATE TABLE IF NOT EXISTS library_songs (
                video_id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                artists TEXT NOT NULL DEFAULT '',
                artist_id TEXT,
                album TEXT,
                album_id TEXT,
                duration TEXT,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                thumbnail TEXT,
                is_video INTEGER NOT NULL DEFAULT 0,
                is_upload INTEGER NOT NULL DEFAULT 0,
                is_episode INTEGER NOT NULL DEFAULT 0,
                explicit INTEGER NOT NULL DEFAULT 0,
                year TEXT,
                play_count TEXT,
                added_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_library_songs_added ON library_songs(added_at DESC)",
            """
            CREATE TABLE IF NOT EXISTS library_albums (
                browse_id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                artist TEXT,
                artist_id TEXT,
                thumbnail TEXT,
                year TEXT,
                explicit INTEGER NOT NULL DEFAULT 0,
                added_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS library_artists (
                browse_id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                thumbnail TEXT,
                subscribers TEXT,
                added_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS playlists (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                description TEXT,
                thumbnail TEXT,
                owned INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS playlist_songs (
                playlist_id TEXT NOT NULL,
                video_id TEXT NOT NULL,
                position INTEGER NOT NULL,
                added_at INTEGER NOT NULL,
                song_json TEXT NOT NULL,
                PRIMARY KEY (playlist_id, video_id),
                FOREIGN KEY (playlist_id) REFERENCES playlists(id) ON DELETE CASCADE
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_playlist_songs_order ON playlist_songs(playlist_id, position)",
            """
            CREATE TABLE IF NOT EXISTS downloads (
                video_id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                artists TEXT NOT NULL DEFAULT '',
                album TEXT,
                album_id TEXT,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                thumbnail TEXT,
                file_path TEXT NOT NULL,
                file_size INTEGER NOT NULL DEFAULT 0,
                mime TEXT NOT NULL DEFAULT 'audio/mp4',
                bitrate INTEGER NOT NULL DEFAULT 0,
                downloaded_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                video_id TEXT NOT NULL,
                title TEXT NOT NULL,
                artists TEXT NOT NULL DEFAULT '',
                album TEXT,
                album_id TEXT,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                thumbnail TEXT,
                played_at INTEGER NOT NULL,
                ms_played INTEGER NOT NULL DEFAULT 0,
                completed INTEGER NOT NULL DEFAULT 0,
                source TEXT
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_history_played ON history(played_at DESC)",
            "CREATE INDEX IF NOT EXISTS idx_history_video ON history(video_id)",
            """
            CREATE TABLE IF NOT EXISTS search_history (
                query TEXT PRIMARY KEY NOT NULL,
                searched_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS local_tracks (
                id TEXT PRIMARY KEY NOT NULL,
                uri TEXT NOT NULL,
                title TEXT NOT NULL,
                artists TEXT NOT NULL DEFAULT '',
                album TEXT,
                album_id TEXT,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                track_no INTEGER NOT NULL DEFAULT 0,
                file_name TEXT NOT NULL DEFAULT '',
                folder TEXT,
                added_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS smart_playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                icon TEXT NOT NULL DEFAULT 'sparkles',
                rules_json TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS kv (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            )
            """.trimIndent(),
        )
    }
}

/** Small cursor helpers shared by the DAO layer. */
internal inline fun <T> Cursor.useRows(block: (Cursor) -> T): T = use(block)

internal fun Cursor.str(col: String): String? = getColumnIndex(col).let { if (it < 0 || isNull(it)) null else getString(it) }
internal fun Cursor.strOr(col: String, fallback: String = ""): String = str(col) ?: fallback
internal fun Cursor.longOr(col: String, fallback: Long = 0L): Long = getColumnIndex(col).let { if (it < 0 || isNull(it)) fallback else getLong(it) }
internal fun Cursor.intOr(col: String, fallback: Int = 0): Int = getColumnIndex(col).let { if (it < 0 || isNull(it)) fallback else getInt(it) }
internal fun Cursor.bool(col: String): Boolean = intOr(col, 0) != 0

internal fun ContentValues.putBool(key: String, value: Boolean) {
    put(key, if (value) 1 else 0)
}
