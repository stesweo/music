package com.music.bitchord.data

import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.RankedSong
import java.util.Locale

/**
 * The Explore tab, built from the files on this device alone.
 *
 * Discovery here means music already on the phone that has gone unheard: a
 * surprise mix, what has never been played, what has barely been played, and
 * the unplayed songs by the artists listened to most. Under those sit the
 * device's genres, the ones played most first.
 */
object LocalExplore {
    const val PREFIX = "local:explore:"

    const val SURPRISE = "surprise mix"
    const val NEVER_PLAYED = "never played"
    const val RARELY_PLAYED = "Rarely played"
    const val FAVOURITE_ARTISTS = "From artists you play"

    private const val MIX_SIZE = 50
    private const val DISCOVER_LIMIT = 200
    private const val TOP_ARTISTS = 5
    private const val RARE_PLAYS = 2

    /** Every card's songs, by the card's browse id. */
    class Result(
        val sections: List<MoodGenreSection>,
        val collections: Map<String, LocalGenre>,
    )

    fun build(songs: List<Song>, genres: List<LocalGenre>, ranked: List<RankedSong>): Result {
        val byVideoId = songs.associateBy { it.videoId }
        val byUri = songs.filter { it.localUri != null }.associateBy { it.localUri!! }
        val plays = HashMap<String, Int>()
        ranked.forEach { played ->
            val local = byVideoId[played.song.videoId] ?: played.song.localUri?.let(byUri::get) ?: return@forEach
            plays[local.videoId] = (plays[local.videoId] ?: 0) + played.plays
        }

        val unplayed = songs.filter { (plays[it.videoId] ?: 0) == 0 }
        val rare = songs.filter { (plays[it.videoId] ?: 0) in 1..RARE_PLAYS }
        val favouriteArtists = songs
            .filter { it.artist.isNotBlank() && (plays[it.videoId] ?: 0) > 0 }
            .groupBy { it.artist }
            .mapValues { (_, list) -> list.sumOf { plays[it.videoId] ?: 0 } }
            .entries.sortedByDescending { it.value }
            .take(TOP_ARTISTS)
            .map { it.key }
            .toSet()
        val fromFavourites = unplayed.filter { it.artist in favouriteArtists }

        val discover = listOf(
            Triple(SURPRISE, 0xFFCC6A55L, songs.shuffled().take(MIX_SIZE)),
            Triple(NEVER_PLAYED, 0xFF9C8AC0L, unplayed.shuffled().take(DISCOVER_LIMIT)),
            Triple(FAVOURITE_ARTISTS, 0xFFC07A92L, fromFavourites.shuffled().take(DISCOVER_LIMIT)),
            Triple(RARELY_PLAYED, 0xFF6A88B0L, rare.shuffled().take(DISCOVER_LIMIT)),
        ).filter { it.third.isNotEmpty() }

        val collections = LinkedHashMap<String, LocalGenre>()
        val discoverCards = discover.map { (title, color, list) ->
            val id = PREFIX + "discover:" + title
            collections[id] = LocalGenre(title, list)
            MoodGenre(
                title = title,
                browseId = id,
                params = null,
                thumbnailUrl = list.firstNotNullOfOrNull { it.thumbnailUrl },
                stripeColor = color,
            )
        }

        val genreCards = genres
            .sortedWith(
                compareByDescending<LocalGenre> { genre -> genre.songs.sumOf { plays[it.videoId] ?: 0 } }
                    .thenBy { it.name.lowercase(Locale.ROOT) },
            )
            .map { genre ->
                val id = PREFIX + "genre:" + genre.name
                collections[id] = genre
                MoodGenre(
                    title = genre.name,
                    browseId = id,
                    params = null,
                    thumbnailUrl = genre.songs.firstNotNullOfOrNull { it.thumbnailUrl },
                )
            }

        val sections = buildList {
            if (discoverCards.isNotEmpty()) add(MoodGenreSection("Discover", discoverCards))
            if (genreCards.isNotEmpty()) add(MoodGenreSection("Genres", genreCards))
        }
        return Result(sections, collections)
    }
}
