package com.musicplayer.app.model

import java.io.File

data class Song(
    val id: Long = 0,
    val filePath: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val duration: Long = 0,
    val addedTime: Long = System.currentTimeMillis(),
    val fileSize: Long = 0
) {
    val displayName: String
        get() = if (artist.isNotEmpty()) "$artist - $title" else title

    val file: File get() = File(filePath)

    companion object {
        val SUPPORTED_FORMATS = setOf(
            "mp3", "mp4", "wma", "wav", "ape", "flac", "ogg", "aac", "m4a", "aiff"
        )

        fun fromFile(file: File): Song? {
            val name = file.nameWithoutExtension
            val separators = listOf(" - ", " -", "- ", "-")
            var artist = ""
            var title = name.trim()
            for (sep in separators) {
                val idx = name.indexOf(sep)
                if (idx > 0) {
                    artist = name.substring(0, idx).trim()
                    title = name.substring(idx + sep.length).trim()
                    break
                }
            }
            val ext = file.extension.lowercase()
            if (ext !in SUPPORTED_FORMATS) return null
            return Song(
                filePath = file.absolutePath,
                title = title,
                artist = artist,
                fileSize = file.length(),
                addedTime = file.lastModified()
            )
        }
    }
}
