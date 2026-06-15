package com.musicplayer.app.model

data class Lyrics(
    val songPath: String,
    val lines: List<LyricLine> = emptyList()
) {
    data class LyricLine(val timeMs: Long, val text: String)

    fun getLineIndex(currentMs: Long): Int {
        var idx = -1
        for ((i, line) in lines.withIndex()) {
            if (line.timeMs <= currentMs) idx = i else break
        }
        return idx
    }

    fun getNextLineIndex(currentMs: Long): Int {
        for ((i, line) in lines.withIndex()) {
            if (line.timeMs > currentMs) return i
        }
        return -1
    }

    companion object {
        fun parse(songPath: String, content: String): Lyrics {
            val lines = mutableListOf<LyricLine>()
            val regex = Regex("""\[(\d{2}):(\d{2})[\.:](\d{2,3})](.*)""")
            for (rawLine in content.lines()) {
                val match = regex.find(rawLine.trim()) ?: continue
                val min = match.groupValues[1].toLongOrNull() ?: continue
                val sec = match.groupValues[2].toLongOrNull() ?: continue
                var msStr = match.groupValues[3]
                var ms = msStr.toLongOrNull() ?: continue
                if (msStr.length == 2) ms *= 10
                val timeMs = min * 60000 + sec * 1000 + ms
                val text = match.groupValues[4].trim()
                lines.add(LyricLine(timeMs, text))
            }
            lines.sortBy { it.timeMs }
            return Lyrics(songPath, lines)
        }
    }
}
