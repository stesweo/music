package com.music.bitchord.data

import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.ShelfLayout
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.RankedSong

/**
 * Home, built from the files on this device alone: the most played of them as
 * Quick picks, and the albums and singles their tags group into.
 */
object LocalHome {
    const val QUICK_PICKS = "Quick picks"
    const val ALBUMS_AND_SINGLES = "Albums & singles"

    private const val QUICK_PICKS_LIMIT = 20
    private const val ALBUMS_LIMIT = 40

    /** The shelves, and what a tap on one of their cards has to look up. */
    class Result(
        val shelves: List<HomeShelf>,
        /** Every track a card can name, by its video id. */
        val songs: Map<String, Song>,
        /** Every album a card can name, by its page id. */
        val groups: Map<String, LocalGroup>,
        /** The Quick picks in shelf order: the queue a tap on one of them plays. */
        val quickPicks: List<Song>,
    )

    /**
     * [ranked] is the listening history, most played first or not: it is
     * ordered here. Only tracks still on the device [songs] make the shelf.
     */
    fun build(songs: List<Song>, ranked: List<RankedSong>): Result {
        val byVideoId = songs.associateBy { it.videoId }
        val byUri = songs.filter { it.localUri != null }.associateBy { it.localUri!! }
        val picks = ranked
            .sortedWith(compareByDescending<RankedSong> { it.plays }.thenByDescending { it.ms })
            .mapNotNull { played -> byVideoId[played.song.videoId] ?: played.song.localUri?.let(byUri::get) }
            .distinctBy { it.videoId }
            .take(QUICK_PICKS_LIMIT)
        val albums = LocalGroups.albumsOf("local:all", songs, emptyList()).take(ALBUMS_LIMIT)
        val shelves = buildList {
            if (picks.isNotEmpty()) {
                add(
                    HomeShelf(
                        title = QUICK_PICKS,
                        items = picks.map { song ->
                            ShelfItem(
                                title = song.title,
                                subtitle = song.artist,
                                thumbnailUrl = song.thumbnailUrl,
                                videoId = song.videoId,
                                browseId = null,
                            )
                        },
                        layout = ShelfLayout.LIST,
                    ),
                )
            }
            if (albums.isNotEmpty()) {
                add(
                    HomeShelf(
                        title = ALBUMS_AND_SINGLES,
                        items = albums.map { group ->
                            ShelfItem(
                                title = group.title,
                                subtitle = group.subtitle,
                                thumbnailUrl = group.thumbnailUrl,
                                videoId = null,
                                browseId = group.browseId,
                            )
                        },
                        layout = ShelfLayout.VERTICAL,
                    ),
                )
            }
        }
        return Result(
            shelves = shelves,
            songs = picks.associateBy { it.videoId },
            groups = albums.associateBy { it.browseId },
            quickPicks = picks,
        )
    }
}
