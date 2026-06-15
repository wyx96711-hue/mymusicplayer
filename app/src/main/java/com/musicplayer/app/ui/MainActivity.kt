package com.musicplayer.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.PopupMenu
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.musicplayer.app.adapter.SongAdapter
import com.musicplayer.app.databinding.ActivityMainBinding
import com.musicplayer.app.db.MusicDatabase
import com.musicplayer.app.model.Lyrics
import com.musicplayer.app.model.Song
import com.musicplayer.app.service.MusicService
import com.musicplayer.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    companion object {
        var instance: MainActivity? = null
            private set
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: MusicDatabase
    private lateinit var adapter: SongAdapter
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var currentSort = MusicDatabase.SortBy.ARTIST
    private var songs = listOf<Song>()
    private var selectedSongForLyric: String? = null
    private var selectedSongForCover: String? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { importSongsFromFolder(it) }
    }
    private val multiFilePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importSongsFromUris(uris)
    }
    private val lrcPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importLyricsFromUri(it) }
    }
    private val coverImagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { importCoverFromUri(it) }
    }

    fun createStateCallback(): ((Boolean, Song?, Int, Int) -> Unit)? {
        return { isPlaying, song, _, _ ->
            runOnUiThread { updateMiniPlayer(isPlaying, song) }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MusicService.MusicBinder
            musicService = binder.getService(); serviceBound = true
            musicService?.onStateChange = createStateCallback()
            updateMiniPlayer(musicService?.isPlaying() ?: false, musicService?.getCurrentSong())
        }
        override fun onServiceDisconnected(name: ComponentName?) { musicService = null; serviceBound = false }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        binding = ActivityMainBinding.inflate(layoutInflater); setContentView(binding.root)
        db = MusicDatabase(this)
        setupRecyclerView(); setupClickListeners()
        requestNotificationsPermission(); bindMusicService(); loadSongs()
    }

    override fun onResume() {
        super.onResume()
        // 从播放页返回时恢复回调并更新迷你播放器
        musicService?.onStateChange = createStateCallback()
        updateMiniPlayer(musicService?.isPlaying() ?: false, musicService?.getCurrentSong())
    }

    private fun setupRecyclerView() {
        adapter = SongAdapter(
            songs = songs,
            onItemClick = { song ->
                val allSongs = db.getAllSongs(currentSort)
                val idx = allSongs.indexOfFirst { it.filePath == song.filePath }
                if (idx >= 0) { musicService?.setPlaylist(allSongs); musicService?.play(idx) }
                startActivity(Intent(this, PlayerActivity::class.java))
            },
            onMoreClick = { song, anchor -> showPopupMenu(song, anchor) }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
    }

    private fun setupClickListeners() {
        binding.btnImport.setOnClickListener {
            // 弹出选择：导入文件夹 还是 多选文件
            val options = arrayOf("选择文件夹（含子文件夹）", "多选文件")
            AlertDialog.Builder(this).setTitle("导入方式")
                .setItems(options) { _, which ->
                    if (which == 0) {
                        folderPicker.launch(null)
                    } else {
                        val mimeTypes = Song.SUPPORTED_FORMATS.map { "audio/$it" }.toTypedArray()
                        multiFilePicker.launch(arrayOf("audio/*", "*/*"))
                    }
                }.show()
        }
        binding.btnImportLrc.setOnClickListener {
            if (songs.isEmpty()) { Snackbar.make(binding.root, "请先导入歌曲", Snackbar.LENGTH_SHORT).show(); return@setOnClickListener }
            val songNames = songs.map { it.displayName }.toTypedArray()
            AlertDialog.Builder(this).setTitle("选择要导入歌词的歌曲")
                .setItems(songNames) { _, which ->
                    selectedSongForLyric = songs[which].filePath
                    lrcPicker.launch(arrayOf("text/plain", "*/*"))
                }.show()
        }
        binding.btnImportCover.setOnClickListener {
            if (songs.isEmpty()) { Snackbar.make(binding.root, "请先导入歌曲", Snackbar.LENGTH_SHORT).show(); return@setOnClickListener }
            val songNames = songs.map { it.displayName }.toTypedArray()
            AlertDialog.Builder(this).setTitle("选择要关联封面的歌曲")
                .setItems(songNames) { _, which ->
                    selectedSongForCover = songs[which].filePath
                    coverImagePicker.launch("image/*")
                }.show()
        }
        binding.btnSortArtist.setOnClickListener { currentSort = MusicDatabase.SortBy.ARTIST; loadSongs() }
        binding.btnSortTime.setOnClickListener { currentSort = MusicDatabase.SortBy.TIME; loadSongs() }
        binding.miniPlayer.setOnClickListener { startActivity(Intent(this, PlayerActivity::class.java)) }
        binding.miniPlayPause.setOnClickListener { musicService?.togglePlayPause() }
        binding.miniNext.setOnClickListener { musicService?.playNext() }
    }

    private fun showPopupMenu(song: Song, anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 0, 0, "播放")
            menu.add(0, 1, 0, "删除")
            menu.add(0, 2, 0, "查看信息")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    0 -> playSong(song)
                    1 -> confirmDeleteSong(song)
                    2 -> showSongInfo(song)
                }; true
            }; show()
        }
    }

    private fun playSong(song: Song) {
        val allSongs = db.getAllSongs(currentSort)
        val idx = allSongs.indexOfFirst { it.filePath == song.filePath }
        if (idx >= 0) { musicService?.setPlaylist(allSongs); musicService?.play(idx) }
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun confirmDeleteSong(song: Song) {
        AlertDialog.Builder(this).setTitle("删除歌曲")
            .setMessage("确定要删除「${song.displayName}」吗？（仅从列表移除，不删除文件）")
            .setPositiveButton("删除") { _, _ -> db.deleteSong(song.filePath); loadSongs() }
            .setNegativeButton("取消", null).show()
    }

    private var lastDialogClickTime = 0L

    private fun showSongInfo(song: Song) {
        val coverPath = db.getCover(song.filePath)
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 32, 48, 16)
        }
        val infoText = android.widget.TextView(this).apply {
            text = "歌曲: ${song.title}\n歌手: ${song.artist.ifEmpty { "未知" }}\n大小: ${formatSize(song.fileSize)}\n封面: ${if (coverPath != null) "已设置" else "未设置"}"
            textSize = 14f; setTextColor(getColor(R.color.sakura_text_primary))
            setPadding(0, 0, 0, 20)
        }
        layout.addView(infoText)

        val btnRow = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER
        }
        val btnPrev = createSmallBtn(R.drawable.ic_prev) {
            val now = System.currentTimeMillis()
            if (now - lastDialogClickTime > 800) {
                lastDialogClickTime = now
                musicService?.playPrevious()
            }
        }
        val btnPause = createSmallBtn(if (musicService?.isPlaying() == true) R.drawable.ic_pause else R.drawable.ic_play) {
            musicService?.togglePlayPause()
        }
        val btnNext = createSmallBtn(R.drawable.ic_next) {
            val now = System.currentTimeMillis()
            if (now - lastDialogClickTime > 800) {
                lastDialogClickTime = now
                musicService?.playNext()
            }
        }
        btnRow.addView(btnPrev); btnRow.addView(btnPause); btnRow.addView(btnNext)
        layout.addView(btnRow)

        AlertDialog.Builder(this).setTitle("歌曲详情").setView(layout)
            .setPositiveButton("确定", null).show()
    }

    private fun createSmallBtn(iconRes: Int, onClick: () -> Unit): android.widget.ImageButton {
        return android.widget.ImageButton(this).apply {
            setImageResource(iconRes)
            setColorFilter(getColor(R.color.sakura_primary_dark))
            setBackgroundResource(android.R.color.transparent)
            val size = (48 * resources.displayMetrics.density).toInt()
            layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply {
                setMargins(8, 0, 8, 0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun importSongsFromFolder(uri: Uri) {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val docFile = DocumentFile.fromTreeUri(this, uri) ?: return
        val supportedExt = Song.SUPPORTED_FORMATS
        lifecycleScope.launch(Dispatchers.IO) {
            var imported = 0
            fun scan(folder: DocumentFile) {
                for (f in folder.listFiles()) {
                    if (f.isDirectory) scan(f)
                    else if (f.isFile && f.name != null) {
                        imported += importSingleFile(f.uri, f.name!!)
                    }
                }
            }
            scan(docFile)
            withContext(Dispatchers.Main) {
                loadSongs()
                Snackbar.make(binding.root, "导入了 $imported 首歌曲", Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    /** 多文件选择导入 */
    private fun importSongsFromUris(uris: List<Uri>) {
        lifecycleScope.launch(Dispatchers.IO) {
            var imported = 0
            for (uri in uris) {
                val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: continue
                imported += importSingleFile(uri, fileName)
            }
            withContext(Dispatchers.Main) {
                loadSongs()
                Snackbar.make(binding.root, "导入了 $imported 首歌曲", Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    /** 导入单个文件，返回 1 成功 / 0 失败 */
    private fun importSingleFile(uri: Uri, fileName: String): Int {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in Song.SUPPORTED_FORMATS) return 0
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                val tmpDir = cacheDir.resolve("music_imports"); tmpDir.mkdirs()
                val tmpFile = java.io.File(tmpDir, fileName)
                tmpFile.outputStream().use { input.copyTo(it) }
                val song = Song.fromFile(tmpFile)
                if (song != null) { db.insertSong(song); 1 } else 0
            } ?: 0
        } catch (_: Exception) { 0 }
    }

    private fun importLyricsFromUri(uri: Uri) {
        val songPath = selectedSongForLyric ?: return
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val content = stream.bufferedReader().readText()
                db.saveLyrics(songPath, content)
                val lyrics = Lyrics.parse(songPath, content)
                Snackbar.make(binding.root, "歌词导入成功 (${lyrics.lines.size} 行)", Snackbar.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Snackbar.make(binding.root, "歌词导入失败: ${e.message}", Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun importCoverFromUri(uri: Uri) {
        val songPath = selectedSongForCover ?: return
        try {
            val inputStream = contentResolver.openInputStream(uri) ?: return
            val coverDir = cacheDir.resolve("covers"); coverDir.mkdirs()
            val fileName = songPath.hashCode().toString() + ".png"
            val coverFile = File(coverDir, fileName)
            inputStream.use { input -> coverFile.outputStream().use { input.copyTo(it) } }
            db.saveCover(songPath, coverFile.absolutePath)
            Snackbar.make(binding.root, "封面关联成功", Snackbar.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Snackbar.make(binding.root, "封面设置失败: ${e.message}", Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun loadSongs() {
        lifecycleScope.launch {
            songs = withContext(Dispatchers.IO) { db.getAllSongs(currentSort) }
            adapter.updateSongs(songs); updateEmptyView()
        }
    }

    private fun updateEmptyView() {
        binding.tvEmpty.visibility = if (songs.isEmpty()) View.VISIBLE else View.GONE
        binding.recyclerView.visibility = if (songs.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun updateMiniPlayer(isPlaying: Boolean, song: Song?) {
        if (song != null) {
            binding.miniPlayer.visibility = View.VISIBLE; binding.miniTitle.text = song.displayName
            binding.miniPlayPause.setImageResource(if (musicService?.isPlaying() == true) R.drawable.ic_pause else R.drawable.ic_play)
        } else { binding.miniPlayer.visibility = View.GONE }
    }

    private fun bindMusicService() {
        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun requestNotificationsPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
        if (serviceBound) unbindService(serviceConnection)
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> "${"%.1f".format(bytes.toDouble() / (1024 * 1024))} MB"
    }
}
