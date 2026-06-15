package com.musicplayer.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.os.IBinder
import android.view.MotionEvent
import android.view.View
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.musicplayer.app.databinding.ActivityPlayerBinding
import com.musicplayer.app.db.MusicDatabase
import com.musicplayer.app.model.Lyrics
import com.musicplayer.app.model.Song
import com.musicplayer.app.service.MusicService
import com.musicplayer.app.service.PlayMode
import com.musicplayer.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var isUserSeeking = false
    private lateinit var db: MusicDatabase
    private val lyricsVisibleLines = 7  // 一页最多显示7行

    private var currentLyrics: Lyrics? = null
    private var highlightedIdx = -1
    private var showingLyrics = false
    private var currentSong: Song? = null
    private var lastClickTime = 0L
    private var isAlive = false
    private var touchStartX = 0f
    private var touchStartY = 0f
    // 歌词行 TextView 缓存
    private val lyricTextViews = mutableListOf<android.widget.TextView>()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MusicService.MusicBinder
            musicService = binder.getService(); serviceBound = true
            musicService?.onStateChange = { _, song, position, duration ->
                runOnUiThread {
                    if (song != null && song.filePath != currentSong?.filePath) onSongChanged(song)
                    refreshUI(song, position, duration)
                }
            }
            musicService?.onProgressUpdate = { position, duration ->
                runOnUiThread { updateProgress(position, duration) }
            }
            val song = musicService?.getCurrentSong() ?: MusicService.instance?.getCurrentSong()
            currentSong = song
            refreshUI(song, musicService?.getCurrentPosition() ?: 0, musicService?.getDuration() ?: 0)
            if (song != null) { loadLyrics(song); loadCover(song) }
        }
        override fun onServiceDisconnected(name: ComponentName?) { musicService = null; serviceBound = false }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isAlive = true
        binding = ActivityPlayerBinding.inflate(layoutInflater); setContentView(binding.root)
        db = MusicDatabase(this)
        setupUI(); bindMusicService()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> { touchStartX = ev.x; touchStartY = ev.y }
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - touchStartX
                val dy = ev.y - touchStartY
                if (dx < -200 && Math.abs(dx) > Math.abs(dy) * 2) showLyrics()
                else if (dx > 200 && Math.abs(dx) > Math.abs(dy) * 2) hideLyrics()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        val s = musicService?.getCurrentSong() ?: MusicService.instance?.getCurrentSong()
        if (s != null && s.filePath != currentSong?.filePath) onSongChanged(s)
        refreshUI(s, musicService?.getCurrentPosition() ?: 0, musicService?.getDuration() ?: 0)
    }

    private fun setupUI() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnLyricsBack.setOnClickListener { hideLyrics() }

        binding.btnPlayPause.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastClickTime > 400) { lastClickTime = now; musicService?.togglePlayPause() }
        }
        binding.btnNext.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastClickTime > 800) {
                lastClickTime = now
                try { musicService?.playNext() } catch (_: Exception) {}
            }
        }
        binding.btnPrev.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastClickTime > 800) {
                lastClickTime = now
                try { musicService?.playPrevious() } catch (_: Exception) {}
            }
        }
        binding.btnShuffle.setOnClickListener { updateModeButtons(musicService?.toggleShuffle()) }
        binding.btnRepeat.setOnClickListener { updateModeButtons(musicService?.toggleRepeat()) }

        binding.coverContainer.setOnClickListener { showLyrics() }
        binding.ivCover.setOnClickListener { showLyrics() }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) binding.tvCurrentTime.text = formatTime(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { isUserSeeking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false; seekBar?.progress?.let { musicService?.seekTo(it) }
            }
        })
    }

    private fun onSongChanged(song: Song) {
        currentSong = song; highlightedIdx = -1; currentLyrics = null
        loadLyrics(song); loadCover(song)
    }

    private fun showLyrics() {
        showingLyrics = true
        binding.coverScrollView.visibility = View.GONE
        binding.lyricsScrollView.visibility = View.VISIBLE
        highlightedIdx = -1
        updateLyricsHighlight(musicService?.getCurrentPosition() ?: 0)
    }

    private fun hideLyrics() {
        showingLyrics = false
        binding.lyricsScrollView.visibility = View.GONE
        binding.coverScrollView.visibility = View.VISIBLE
    }

    private fun refreshUI(song: Song?, position: Int, duration: Int) {
        song?.let { binding.tvSongTitle.text = it.title; binding.tvSongArtist.text = it.artist.ifEmpty { "未知歌手" } }
        binding.btnPlayPause.setImageResource(if (musicService?.isPlaying() == true) R.drawable.ic_pause else R.drawable.ic_play)
        binding.tvDuration.text = formatTime(duration)
        if (!isUserSeeking && isAlive) {
            binding.seekBar.max = if (duration > 0) duration else 100
            binding.seekBar.progress = position; binding.tvCurrentTime.text = formatTime(position)
        }
        updateLyricsHighlight(position)
    }

    private fun updateProgress(position: Int, duration: Int) {
        if (!isUserSeeking) {
            binding.seekBar.max = if (duration > 0) duration else 100
            binding.seekBar.progress = position; binding.tvCurrentTime.text = formatTime(position)
            if (duration > 0) binding.tvDuration.text = formatTime(duration)
            updateLyricsHighlight(position)
        }
    }

    private fun loadCover(song: Song) {
        lifecycleScope.launch {
            val path = withContext(Dispatchers.IO) { db.getCover(song.filePath) }
            withContext(Dispatchers.Main) {
                if (path != null) try { binding.ivCover.setImageBitmap(BitmapFactory.decodeFile(path)) } catch (_: Exception) { binding.ivCover.setImageDrawable(null) }
                else binding.ivCover.setImageDrawable(null)
            }
        }
    }

    private fun initLyricViews() {
        lyricTextViews.clear()
        binding.lyricsLinesContainer.removeAllViews()
        for (i in 0 until lyricsVisibleLines) {
            val tv = android.widget.TextView(this).apply {
                textSize = 18f
                setTextColor(getColor(R.color.sakura_text_secondary))
                gravity = android.view.Gravity.CENTER
                setLineSpacing(6f, 1f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setSingleLine(true)
                val pad = (4 * resources.displayMetrics.density).toInt()
                setPadding(0, pad, 0, pad)
            }
            lyricTextViews.add(tv)
            binding.lyricsLinesContainer.addView(tv)
        }
    }

    private fun loadLyrics(song: Song) {
        lifecycleScope.launch {
            val raw = withContext(Dispatchers.IO) { db.getLyrics(song.filePath) }
            withContext(Dispatchers.Main) {
                currentLyrics = null
                if (!raw.isNullOrBlank()) {
                    val clean = raw.replace("﻿", "").replace("\r\n", "\n").replace("\r", "\n")
                    val parsed = Lyrics.parse(song.filePath, clean)
                    if (parsed.lines.isNotEmpty()) {
                        currentLyrics = parsed
                    }
                }
                // 初始化 7 行视图
                initLyricViews()
                if (currentLyrics == null) {
                    lyricTextViews[lyricsVisibleLines / 2].text = "暂无歌词"
                }
            }
        }
    }

    private fun updateLyricsHighlight(position: Int) {
        val lyrics = currentLyrics ?: return
        val totalLines = lyrics.lines.size
        if (totalLines == 0) return

        val currentIdx = lyrics.getLineIndex(position.toLong())
        if (currentIdx == highlightedIdx) return
        highlightedIdx = currentIdx

        if (!showingLyrics) return

        // 计算显示窗口：当前行尽量居中
        val half = lyricsVisibleLines / 2
        var startLine = currentIdx - half
        if (startLine < 0) startLine = 0
        if (startLine + lyricsVisibleLines > totalLines) {
            startLine = (totalLines - lyricsVisibleLines).coerceAtLeast(0)
        }

        for (i in 0 until lyricsVisibleLines) {
            val lineIdx = startLine + i
            val tv = lyricTextViews[i]
            if (lineIdx < totalLines) {
                tv.text = lyrics.lines[lineIdx].text
                if (lineIdx == currentIdx) {
                    // 当前播放行：粉色加粗
                    tv.setTextColor(getColor(R.color.sakura_primary_dark))
                    tv.setTypeface(null, Typeface.BOLD)
                    tv.textSize = 20f
                } else {
                    tv.setTextColor(getColor(R.color.sakura_text_secondary))
                    tv.setTypeface(null, Typeface.NORMAL)
                    tv.textSize = 18f
                }
            } else {
                tv.text = ""
            }
        }
    }

    private fun updateModeButtons(mode: PlayMode?) {
        val g = getColor(R.color.sakura_primary_dark); val gr = getColor(R.color.sakura_text_secondary)
        binding.btnShuffle.setColorFilter(if (mode == PlayMode.SHUFFLE) g else gr)
        binding.btnRepeat.setColorFilter(if (mode == PlayMode.REPEAT_ONE) g else gr)
    }

    private fun bindMusicService() {
        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onDestroy() {
        isAlive = false
        musicService?.onStateChange = MainActivity.instance?.createStateCallback()
        super.onDestroy(); if (serviceBound) unbindService(serviceConnection)
    }

    private fun formatTime(ms: Int): String {
        val t = ms / 1000; return "${t / 60}:${(t % 60).toString().padStart(2, '0')}"
    }
}
