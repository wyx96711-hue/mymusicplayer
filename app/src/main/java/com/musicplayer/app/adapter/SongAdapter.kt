package com.musicplayer.app.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.musicplayer.app.databinding.ItemSongBinding
import com.musicplayer.app.model.Song

class SongAdapter(
    private var songs: List<Song>,
    private val onItemClick: (Song) -> Unit,
    private val onMoreClick: (Song, android.view.View) -> Unit
) : RecyclerView.Adapter<SongAdapter.ViewHolder>() {

    fun updateSongs(newSongs: List<Song>) { songs = newSongs; notifyDataSetChanged() }
    fun getSongs(): List<Song> = songs

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSongBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) { holder.bind(songs[position]) }
    override fun getItemCount(): Int = songs.size

    inner class ViewHolder(private val binding: ItemSongBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(song: Song) {
            binding.tvSongInfo.text = song.displayName
            binding.root.setOnClickListener { onItemClick(song) }
            binding.btnMore.setOnClickListener { onMoreClick(song, binding.btnMore) }
        }
    }
}
