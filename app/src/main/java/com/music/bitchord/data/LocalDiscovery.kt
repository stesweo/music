package com.music.bitchord.data

import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.TrackMatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale

/** Songs from outside this device that sit close to [seed], one of the songs on it. */
class DiscoveryShelf(val seed: Song, val songs: List<Song>) {
    val title: String get() = "Because you have ${seed.title}"
}

/**
 * Music discovery by song: a handful of the songs on this device are picked at
 * random, each is found on YouTube Music, and that song's own radio is what
 * comes back — songs like it, with the albums and videos left out. Anything
 * already on this device is dropped, and a song is only ever on one shelf.
 */
object LocalDiscovery {
    private const val SEEDS = 6
    private const val PER_SHELF = 12
    private const val PARALLEL = 3
    private const val MORE_LIKE_SEEDS = 5
    private const val MORE_LIKE_LIMIT = 50

    private fun key(song: Song) =
        (song.title + "|" + song.artist).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '|' }

    suspend fun load(device: List<Song>): List<DiscoveryShelf> = coroutineScope {
        val owned = device.mapTo(HashSet(), ::key)
        // One seed per artist, so the shelves are not all the same voice.
        val seeds = device.shuffled().distinctBy { it.artist.lowercase(Locale.ROOT) }.take(SEEDS)
        val limiter = Semaphore(PARALLEL)
        val found = seeds.map { seed ->
            async { limiter.withPermit { seed to radioOf(seed) } }
        }.awaitAll()
        val taken = HashSet<String>()
        found.mapNotNull { (seed, related) ->
            val songs = related
                .filter { !it.isVideo && key(it) !in owned && taken.add(it.videoId) }
                .take(PER_SHELF)
            if (songs.size >= 3) DiscoveryShelf(seed, songs) else null
        }
    }

    /**
     * Songs like [artist]'s: the radio of a few of their songs, taken in turn so no one
     * seed fills the page. Their own songs, albums and videos are left out, as is
     * anything already on [device]. For an artist with no songs in hand their top
     * search results stand in as the seeds.
     */
    suspend fun moreLike(artist: String, artistSongs: List<Song>, device: List<Song>): List<Song> = coroutineScope {
        val owned = device.mapTo(HashSet(), ::key)
        val seeds = artistSongs.ifEmpty { topSongsOf(artist) }.shuffled().take(MORE_LIKE_SEEDS)
        val limiter = Semaphore(PARALLEL)
        val lists = seeds.map { seed -> async { limiter.withPermit { radioOf(seed) } } }.awaitAll()
        val seen = HashSet<String>()
        buildList {
            for (round in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
                lists.forEach { list ->
                    val song = list.getOrNull(round) ?: return@forEach
                    if (!song.isVideo &&
                        !song.artist.contains(artist, ignoreCase = true) &&
                        key(song) !in owned &&
                        seen.add(song.videoId)
                    ) {
                        add(song)
                    }
                }
            }
        }.take(MORE_LIKE_LIMIT)
    }

    private suspend fun topSongsOf(artist: String): List<Song> =
        YtMusicRepository.search(artist, SearchFilter.SONGS).getOrNull()
            ?.filterIsInstance<SearchResult.Track>()
            ?.map { it.song }
            ?.filter { it.artist.contains(artist, ignoreCase = true) }
            .orEmpty()

    private suspend fun radioOf(seed: Song): List<Song> {
        val target = TrackMatcher.targetOf(seed)
        val query = TrackMatcher.queries(target).firstOrNull() ?: return emptyList()
        val match = YtMusicRepository.search(query, SearchFilter.SONGS).getOrNull()
            ?.filterIsInstance<SearchResult.Track>()
            ?.map { it.song }
            ?.let { TrackMatcher.best(it, target) }
            ?: return emptyList()
        return YtMusicRepository.radio(match.videoId).getOrNull().orEmpty()
    }
}
