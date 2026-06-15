package com.musicplayer.app.service

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.musicplayer.app.model.Song
import com.musicplayer.app.ui.MainActivity
import kotlinx.coroutines.*

enum class PlayMode { NORMAL, SHUFFLE, REPEAT_ONE }

class MusicService : Service() {

    companion object {
        const val CHANNEL_ID = "music_playback"
        const val NOTIFICATION_ID = 1
        const val ACTION_PLAY_PAUSE = "com.musicplayer.app.PLAY_PAUSE"
        const val ACTION_NEXT = "com.musicplayer.app.NEXT"
        const val ACTION_PREV = "com.musicplayer.app.PREV"
        const val ACTION_CLOSE = "com.musicplayer.app.CLOSE"
        var instance: MusicService? = null
            private set
    }

    inner class MusicBinder : Binder() { fun getService(): MusicService = this@MusicService }

    private val binder = MusicBinder()
    private var mediaPlayer: MediaPlayer? = null
    private var playlist: List<Song> = emptyList()
    private var currentIndex: Int = -1
    private var playMode = PlayMode.NORMAL
    private var shuffledIndices: List<Int> = emptyList()
    private var playing = false
    private var isSwitchingTrack = false  // 防止快速切歌导致崩溃
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    var onStateChange: ((playing: Boolean, song: Song?, position: Int, duration: Int) -> Unit)? = null
    var onProgressUpdate: ((position: Int, duration: Int) -> Unit)? = null

    override fun onCreate() {
        super.onCreate(); instance = this
        createNotificationChannel(); registerBecomingNoisyReceiver()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_NEXT -> playNext()
            ACTION_PREV -> playPrevious()
            ACTION_CLOSE -> stopForegroundService()
        }
        return START_STICKY
    }

    fun setPlaylist(songs: List<Song>) { playlist = songs; buildShuffledIndices() }
    fun getCurrentSong(): Song? = if (currentIndex in playlist.indices) playlist[currentIndex] else null
    fun getPlaylist(): List<Song> = playlist
    fun getCurrentIndex(): Int = currentIndex
    fun isPlaying(): Boolean = playing
    fun getPlayMode(): PlayMode = playMode

    fun play(index: Int) {
        if (index !in playlist.indices) return
        currentIndex = index; startPlayback()
    }

    fun togglePlayPause() { if (playing) pause() else resume() }

    fun resume() {
        if (playlist.isNotEmpty() && currentIndex == -1) play(0)
        else { mediaPlayer?.start(); playing = true; updateNotification(); notifyStateChange() }
    }

    fun pause() { mediaPlayer?.pause(); playing = false; updateNotification(); notifyStateChange() }

    fun playNext() {
        if (playlist.isEmpty() || isSwitchingTrack) return
        isSwitchingTrack = true
        try {
            currentIndex = when (playMode) {
                PlayMode.REPEAT_ONE -> currentIndex
                PlayMode.SHUFFLE -> {
                    val s = shuffledIndices.ifEmpty { buildShuffledIndices(); shuffledIndices }
                    val pos = s.indexOf(currentIndex).coerceAtLeast(0)
                    if (pos + 1 < s.size) s[pos + 1] else s.first()
                }
                PlayMode.NORMAL -> if (currentIndex + 1 < playlist.size) currentIndex + 1 else 0
            }
        } catch (_: Exception) { isSwitchingTrack = false }
        startPlayback()
    }

    fun playPrevious() {
        if (playlist.isEmpty() || isSwitchingTrack) return
        isSwitchingTrack = true
        try {
            currentIndex = when (playMode) {
                PlayMode.REPEAT_ONE -> currentIndex
                PlayMode.SHUFFLE -> {
                    val s = shuffledIndices.ifEmpty { buildShuffledIndices(); shuffledIndices }
                    val pos = s.indexOf(currentIndex).coerceAtLeast(0)
                    if (pos - 1 >= 0) s[pos - 1] else s.last()
                }
                PlayMode.NORMAL -> if (currentIndex - 1 >= 0) currentIndex - 1 else playlist.lastIndex
            }
        } catch (_: Exception) { isSwitchingTrack = false }
        startPlayback()
    }

    fun toggleShuffle(): PlayMode {
        playMode = if (playMode == PlayMode.SHUFFLE) PlayMode.NORMAL else PlayMode.SHUFFLE
        if (playMode == PlayMode.SHUFFLE) buildShuffledIndices()
        return playMode
    }

    fun toggleRepeat(): PlayMode {
        playMode = when (playMode) {
            PlayMode.NORMAL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.NORMAL
            PlayMode.SHUFFLE -> PlayMode.NORMAL
        }
        return playMode
    }

    fun seekTo(positionMs: Int) { mediaPlayer?.seekTo(positionMs) }
    fun getCurrentPosition(): Int = mediaPlayer?.currentPosition ?: 0
    fun getDuration(): Int = mediaPlayer?.duration ?: 0

    private fun startPlayback() {
        val song = getCurrentSong()
        if (song == null) { isSwitchingTrack = false; return }
        try {
            if (mediaPlayer == null) {
                startPlaybackNew(song)
            } else {
                mediaPlayer!!.reset()
                mediaPlayer!!.setDataSource(song.filePath)
                mediaPlayer!!.prepareAsync()
            }
        } catch (e: Exception) {
            try { startPlaybackNew(song) } catch (_: Exception) { isSwitchingTrack = false }
        }
    }

    private fun startPlaybackNew(song: Song) {
        try {
            mediaPlayer?.release(); mediaPlayer = null
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA).build())
                setDataSource(song.filePath)
                setOnPreparedListener { mp ->
                    mp.start(); playing = true; isSwitchingTrack = false
                    startForeground(NOTIFICATION_ID, buildNotification())
                    notifyStateChange(); startProgressUpdater()
                }
                setOnCompletionListener { playNext() }
                setOnErrorListener { _, _, _ -> playing = false; isSwitchingTrack = false; notifyStateChange(); true }
                prepareAsync()
                setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            }
        } catch (e: Exception) { playing = false; isSwitchingTrack = false }
    }

    private fun startProgressUpdater() {
        serviceScope.launch {
            while (isActive) {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        withContext(Dispatchers.Main) {
                            onProgressUpdate?.invoke(mp.currentPosition, mp.duration)
                        }
                    }
                }
                delay(250)
            }
        }
    }

    private fun notifyStateChange() {
        val song = getCurrentSong()
        onStateChange?.invoke(playing, song, getCurrentPosition(), getDuration())
    }

    private fun buildNotification(): Notification {
        val song = getCurrentSong()
        val intent = Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP }
        val flag = PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getActivity(this, 0, intent, flag)
        val pp = PendingIntent.getService(this, 0, Intent(this, MusicService::class.java).setAction(ACTION_PLAY_PAUSE), flag)
        val nxt = PendingIntent.getService(this, 1, Intent(this, MusicService::class.java).setAction(ACTION_NEXT), flag)
        val prv = PendingIntent.getService(this, 2, Intent(this, MusicService::class.java).setAction(ACTION_PREV), flag)
        val cls = PendingIntent.getService(this, 3, Intent(this, MusicService::class.java).setAction(ACTION_CLOSE), flag)
        val playIcon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(song?.title ?: getString(android.R.string.unknownName))
            .setContentText(song?.artist ?: "")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pi).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "上一首", prv)
            .addAction(playIcon, "播放/暂停", pp)
            .addAction(android.R.drawable.ic_media_next, "下一首", nxt)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭", cls)
            .setStyle(androidx.media.app.NotificationCompat.MediaStyle().setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "音乐播放", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "音乐播放控制"; setShowBadge(false) }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun stopForegroundService() {
        mediaPlayer?.release(); mediaPlayer = null; playing = false; instance = null
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    private fun buildShuffledIndices() { shuffledIndices = playlist.indices.toList().shuffled() }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause()
        }
    }

    private fun registerBecomingNoisyReceiver() {
        registerReceiver(becomingNoisyReceiver, IntentFilter(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    override fun onDestroy() {
        serviceScope.cancel()
        try { unregisterReceiver(becomingNoisyReceiver) } catch (_: Exception) {}
        mediaPlayer?.release(); mediaPlayer = null; instance = null
        super.onDestroy()
    }
}
