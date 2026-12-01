package com.music.bitchord.data

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * A station of the files on this device that sit close to one song: nothing is
 * asked of the network, and nothing off the device can come up.
 *
 * "Close" is what the tags can say — shared genres weigh most, then the same
 * artist, the same album, and a similar length — with some chance mixed in so
 * starting a radio from one song twice does not play the same queue twice.
 */
object LocalRadio {

    private const val GENRE_WEIGHT = 4.0
    private const val ARTIST_WEIGHT = 3.0
    private const val ALBUM_WEIGHT = 2.0
    private const val LENGTH_WEIGHT = 0.75
    private const val LENGTH_WINDOW_MS = 60_000L
    private const val JITTER = 1.5

    /** Up to [limit] songs of [library] like [seed], most alike first; [seed] itself is never in them. */
    fun similarTo(seed: Song, library: List<Song>, limit: Int, random: Random = Random.Default): List<Song> {
        val seedGenres = LocalGenres.genresOf(seed)
        val seedArtists = LocalGroups.artistNames(seed).mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        val seedAlbum = seed.albumName?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val seedLength = seed.durationMillis()
        return library.asSequence()
            .filter { it.localUri != null && it.videoId != seed.videoId }
            .distinctBy { it.videoId }
            .map { candidate ->
                var score = random.nextDouble() * JITTER
                score += GENRE_WEIGHT * LocalGenres.genresOf(candidate).count { it in seedGenres }
                if (LocalGroups.artistNames(candidate).any { it.lowercase(Locale.ROOT) in seedArtists }) {
                    score += ARTIST_WEIGHT
                }
                val album = candidate.albumName?.trim()?.lowercase(Locale.ROOT)
                if (seedAlbum != null && album == seedAlbum) score += ALBUM_WEIGHT
                val length = candidate.durationMillis()
                if (seedLength > 0 && length > 0 && abs(length - seedLength) <= LENGTH_WINDOW_MS) {
                    score += LENGTH_WEIGHT
                }
                candidate to score
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
            .toList()
    }
}
