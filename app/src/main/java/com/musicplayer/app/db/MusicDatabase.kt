package com.musicplayer.app.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.musicplayer.app.model.Song

class MusicDatabase(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        const val DATABASE_NAME = "music_player.db"
        const val DATABASE_VERSION = 3
        const val TABLE_SONGS = "songs"
        const val TABLE_LYRICS = "lyrics"
        const val TABLE_COVERS = "covers"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE $TABLE_SONGS (id INTEGER PRIMARY KEY AUTOINCREMENT, file_path TEXT UNIQUE NOT NULL, title TEXT NOT NULL, artist TEXT DEFAULT '', album TEXT DEFAULT '', duration INTEGER DEFAULT 0, added_time INTEGER NOT NULL, file_size INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE $TABLE_LYRICS (song_path TEXT PRIMARY KEY, content TEXT NOT NULL)")
        db.execSQL("CREATE TABLE $TABLE_COVERS (song_path TEXT PRIMARY KEY, cover_path TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) {
            db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_COVERS (song_path TEXT PRIMARY KEY, cover_path TEXT NOT NULL)")
        }
    }

    fun insertSong(song: Song): Long {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("file_path", song.filePath); put("title", song.title)
            put("artist", song.artist); put("album", song.album)
            put("duration", song.duration); put("added_time", song.addedTime)
            put("file_size", song.fileSize)
        }
        return db.insertWithOnConflict(TABLE_SONGS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    enum class SortBy { ARTIST, TIME }

    fun getAllSongs(sortBy: SortBy = SortBy.ARTIST): List<Song> {
        val db = readableDatabase
        val orderBy = when (sortBy) {
            SortBy.ARTIST -> "artist COLLATE NOCASE ASC, title COLLATE NOCASE ASC"
            SortBy.TIME -> "added_time DESC"
        }
        val cursor = db.query(TABLE_SONGS, null, null, null, null, null, orderBy)
        val songs = mutableListOf<Song>()
        while (cursor.moveToNext()) {
            songs.add(Song(
                id = cursor.getLong(0), filePath = cursor.getString(1),
                title = cursor.getString(2), artist = cursor.getString(3),
                album = cursor.getString(4), duration = cursor.getLong(5),
                addedTime = cursor.getLong(6), fileSize = cursor.getLong(7)
            ))
        }
        cursor.close()
        return songs
    }

    fun deleteSong(filePath: String) {
        writableDatabase.delete(TABLE_SONGS, "file_path = ?", arrayOf(filePath))
    }

    fun saveLyrics(songPath: String, content: String) {
        val db = writableDatabase
        val values = ContentValues().apply { put("song_path", songPath); put("content", content) }
        db.insertWithOnConflict(TABLE_LYRICS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getLyrics(songPath: String): String? {
        val db = readableDatabase
        val cursor = db.query(TABLE_LYRICS, arrayOf("content"), "song_path = ?", arrayOf(songPath), null, null, null)
        val content = if (cursor.moveToFirst()) cursor.getString(0) else null
        cursor.close()
        return content
    }

    fun saveCover(songPath: String, coverPath: String) {
        val db = writableDatabase
        val values = ContentValues().apply { put("song_path", songPath); put("cover_path", coverPath) }
        db.insertWithOnConflict(TABLE_COVERS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getCover(songPath: String): String? {
        val db = readableDatabase
        val cursor = db.query(TABLE_COVERS, arrayOf("cover_path"), "song_path = ?", arrayOf(songPath), null, null, null)
        val path = if (cursor.moveToFirst()) cursor.getString(0) else null
        cursor.close()
        return path
    }
}
