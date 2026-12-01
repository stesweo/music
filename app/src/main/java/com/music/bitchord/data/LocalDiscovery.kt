package com.music.bitchord.data

import com.music.bitchord.data.model.ArtistPage
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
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
 * Music discovery from what is on this device.
 *
 * YouTube Music's song radio is a loose mix: left alone it drifts into other
 * languages and other kinds of music. So what comes back from it is never taken
 * as it is. Each artist's *neighbourhood* is asked for first — the artists
 * YouTube Music itself lists as being like them, which are in their language and
 * their style — and a song is kept only if it is by someone in that
 * neighbourhood, or is among the radio's very first picks. Songs in a different
 * writing system from the seed are dropped, and so is anything already on the
 * device, a video, or by the artist themselves where the page is "more like"
 * them.
 */
object LocalDiscovery {
    private const val SEEDS = 6
    private const val PER_SHELF = 12
    private const val MIN_SHELF = 4
    private const val PARALLEL = 3
    private const val RELATED_ARTISTS = 8
    private const val SONGS_PER_RELATED = 5
    private const val MORE_LIKE_SEEDS = 4
    private const val MORE_LIKE_LIMIT = 50

    /** How many of a radio's first songs are trusted even from outside the neighbourhood. */
    private const val EARLY_WITH_HOOD = 5
    private const val EARLY_WITHOUT_HOOD = 10

    // ── Small helpers ───────────────────────────────────────────────────────

    private fun norm(text: String) = text.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun key(song: Song) =
        (song.title + "|" + song.artist).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '|' }

    private fun artistsOf(song: Song): List<String> =
        LocalGroups.artistNames(song).map(::norm).filter { it.isNotEmpty() }

    /**
     * The writing system most of [text]'s letters are in: Latin, Devanagari,
     * Gurmukhi, Arabic and so on. A Hindi title in Devanagari is not a match for
     * a Korean one, and a radio that mixes them is the usual way a shelf goes wrong.
     */
    private fun scriptOf(text: String): Character.UnicodeScript {
        val counts = HashMap<Character.UnicodeScript, Int>()
        text.codePoints().forEach { cp ->
            if (Character.isLetter(cp)) {
                val script = Character.UnicodeScript.of(cp)
                counts[script] = (counts[script] ?: 0) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.key ?: Character.UnicodeScript.LATIN
    }

    private fun scriptOf(song: Song) = scriptOf(song.title + " " + song.artist)

    /** Artists YouTube Music lists as being like this page's artist. */
    private fun relatedOf(page: ArtistPage): List<ShelfItem> =
        page.sections.flatMap { it.items }
            .filter { it.videoId == null && it.browseId?.startsWith("UC") == true }
            .distinctBy { it.browseId }
            .take(RELATED_ARTISTS)

    private class Hood(val page: ArtistPage?, val related: List<ShelfItem>) {
        val names: Set<String> = related.map { norm(it.title) }.toSet()
    }

    private suspend fun hoodOf(artist: String): Hood {
        val id = YtMusicRepository.findArtistPageId(artist).getOrNull() ?: return Hood(null, emptyList())
        val page = YtMusicRepository.artistLanding(id).getOrNull() ?: return Hood(null, emptyList())
        return Hood(page, relatedOf(page))
    }

    // ── Because you have … ─────────────────────────────────────────────────

    suspend fun load(device: List<Song>): List<DiscoveryShelf> = coroutineScope {
        val owned = device.mapTo(HashSet(), ::key)
        // One seed per artist, so the shelves are not all the same voice.
        val seeds = device.shuffled().distinctBy { it.artist.lowercase(Locale.ROOT) }.take(SEEDS)
        val limiter = Semaphore(PARALLEL)
        val found = seeds.map { seed ->
            async { limiter.withPermit { seed to closeTo(seed, owned) } }
        }.awaitAll()
        val taken = HashSet<String>()
        found.mapNotNull { (seed, songs) ->
            val fresh = songs.filter { taken.add(it.videoId) }.take(PER_SHELF)
            if (fresh.size >= MIN_SHELF) DiscoveryShelf(seed, fresh) else null
        }
    }

    /** Songs close to [seed]: its radio, kept to its artist's neighbourhood and its script. */
    private suspend fun closeTo(seed: Song, owned: Set<String>): List<Song> {
        val match = findOnYouTube(seed) ?: return emptyList()
        val radio = YtMusicRepository.radio(match.videoId).getOrNull().orEmpty()
        if (radio.isEmpty()) return emptyList()
        val primary = LocalGroups.artistNames(seed).firstOrNull() ?: return emptyList()
        val hood = hoodOf(primary)
        val script = scriptOf(seed)
        val seedArtists = artistsOf(seed).toSet()
        val early = if (hood.names.isEmpty()) EARLY_WITHOUT_HOOD else EARLY_WITH_HOOD
        return radio.withIndex().filter { (index, song) ->
            !song.isVideo &&
                key(song) !in owned &&
                song.videoId != match.videoId &&
                scriptOf(song) == script &&
                (artistsOf(song).any { it in hood.names || it in seedArtists } || index < early)
        }.map { it.value }
    }

    private suspend fun findOnYouTube(seed: Song): Song? {
        val target = TrackMatcher.targetOf(seed)
        val query = TrackMatcher.queries(target).firstOrNull() ?: return null
        return YtMusicRepository.search(query, SearchFilter.SONGS).getOrNull()
            ?.filterIsInstance<SearchResult.Track>()
            ?.map { it.song }
            ?.let { TrackMatcher.best(it, target) }
    }

    // ── More like <artist> ──────────────────────────────────────────────────

    /**
     * Songs like [artist]'s, by other artists: the top songs of the artists
     * YouTube Music lists as like them, and the artist's own Mix, taken in turn
     * so no one source fills the page; then, if that is thin, the radio of a few of
     * their songs kept to the same neighbourhood. Same script as the artist's own
     * songs, nothing already on [device], and none of the artist's own.
     */
    suspend fun moreLike(artist: String, artistSongs: List<Song>, device: List<Song>): List<Song> = coroutineScope {
        val owned = device.mapTo(HashSet(), ::key)
        val self = norm(artist)
        val script = scriptOf(artist + " " + artistSongs.take(8).joinToString(" ") { it.title })
        val limiter = Semaphore(PARALLEL)
        val hood = hoodOf(artist)

        fun usable(song: Song) =
            !song.isVideo && key(song) !in owned && self !in artistsOf(song) && scriptOf(song) == script

        // The artists around them, each by their own top songs.
        val relatedLists = hood.related.map { related ->
            async {
                limiter.withPermit {
                    related.browseId?.let { YtMusicRepository.artistLanding(it).getOrNull() }
                        ?.songs.orEmpty().filter(::usable).take(SONGS_PER_RELATED)
                }
            }
        }
        // The artist's Mix: them and the artists around them.
        val mix = async {
            hood.page?.radio?.let { YtMusicRepository.watchQueue(it).getOrNull() }.orEmpty()
                .filter(::usable)
        }
        // The radios of a few of their songs, held to the neighbourhood.
        val seeds = artistSongs.shuffled().take(MORE_LIKE_SEEDS).ifEmpty {
            topSongsOf(artist).shuffled().take(MORE_LIKE_SEEDS)
        }
        val radios = seeds.map { seed ->
            async {
                limiter.withPermit {
                    val match = findOnYouTube(seed) ?: return@withPermit emptyList()
                    val early = if (hood.names.isEmpty()) EARLY_WITHOUT_HOOD else EARLY_WITH_HOOD
                    YtMusicRepository.radio(match.videoId).getOrNull().orEmpty().withIndex().filter { (index, song) ->
                        usable(song) && (artistsOf(song).any { it in hood.names } || index < early)
                    }.map { it.value }
                }
            }
        }

        val strong = relatedLists.awaitAll() + listOf(mix.await())
        val weak = radios.awaitAll()
        val seen = HashSet<String>()
        buildList {
            for (lists in listOf(strong, weak)) {
                for (round in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
                    lists.forEach { list ->
                        val song = list.getOrNull(round) ?: return@forEach
                        if (seen.add(song.videoId)) add(song)
                    }
                }
            }
        }.take(MORE_LIKE_LIMIT)
    }

    private suspend fun topSongsOf(artist: String): List<Song> =
        YtMusicRepository.search(artist, SearchFilter.SONGS).getOrNull()
            ?.filterIsInstance<SearchResult.Track>()
            ?.map { it.song }
            ?.filter { norm(artist) in artistsOf(it) }
            .orEmpty()
}
