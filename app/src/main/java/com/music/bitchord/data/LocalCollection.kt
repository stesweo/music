package com.music.bitchord.data

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What is in the device's own music collection, by title and artist, so an
 * online song can be recognised as one the user already has.
 */
object LocalCollection {
    private val _titles = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val titles: StateFlow<Map<String, List<String>>> = _titles.asStateFlow()

    private fun norm(v: String) = java.text.Normalizer.normalize(v, java.text.Normalizer.Form.NFD)
        .filter { it.isLetterOrDigit() }.lowercase()

    fun update(songs: List<Song>) {
        _titles.value = songs.filter { it.localUri != null }
            .groupBy({ norm(it.title) }, { norm(it.artist) })
    }

    /** Whether [song] (usually an online one) matches a file on the device by title and artist. */
    fun has(song: Song, map: Map<String, List<String>> = _titles.value): Boolean {
        if (song.localUri != null) return false
        val artists = map[norm(song.title)] ?: return false
        val a = norm(song.artist)
        return a.isEmpty() || artists.any { it.isEmpty() || it.contains(a) || a.contains(it) }
    }
}
