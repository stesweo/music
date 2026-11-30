package com.music.bitchord.data

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate
import java.util.Locale

/** A recent album, single or EP by an artist who has songs on this device. */
class NewRelease(
    val artist: String,
    val title: String,
    /** E.g. "Single • 2026", as the artist's page words it. */
    val kind: String,
    val thumbnailUrl: String?,
    val browseId: String,
    val year: Int,
)

/**
 * Music discovery: what the artists on this device have put out lately.
 *
 * The one thing here that asks the network. Each of the device's most-heard-from
 * artists is looked up by name, and only an exact match on the name is taken, so
 * an artist is never swapped for someone else of a similar name. Their page
 * lists releases newest first; the ones from this year and last are kept.
 */
object LocalNewReleases {
    private const val ARTISTS = 40
    private const val PER_ARTIST = 3
    private const val PARALLEL = 4
    private val YEAR = Regex("""\b(19|20)\d{2}\b""")

    suspend fun load(songs: List<Song>): List<NewRelease> = coroutineScope {
        val names = LocalGroups.artistsOf("local:all", songs)
            .filterNot { it.title.isBlank() || it.title.lowercase(Locale.ROOT).startsWith("various") || it.title == "<unknown>" }
            .sortedByDescending { it.songs.size }
            .take(ARTISTS)
            .map { it.title }
        val limiter = Semaphore(PARALLEL)
        names.map { name -> async { limiter.withPermit { releasesOf(name) } } }
            .awaitAll()
            .flatten()
            .distinctBy { it.browseId }
            .sortedByDescending { it.year }
    }

    private suspend fun releasesOf(name: String): List<NewRelease> {
        val id = YtMusicRepository.findArtistPageId(name).getOrNull() ?: return emptyList()
        val page = YtMusicRepository.artistLanding(id).getOrNull() ?: return emptyList()
        val oldest = LocalDate.now().year - 1
        return page.sections
            // The release shelves are the ones of albums, newest first.
            .flatMap { shelf -> shelf.items.filter { it.browseId?.startsWith("MPRE") == true }.take(PER_ARTIST) }
            .mapNotNull { item ->
                val year = YEAR.findAll(item.subtitle).lastOrNull()?.value?.toIntOrNull() ?: 0
                if (year < oldest) return@mapNotNull null
                NewRelease(
                    artist = name,
                    title = item.title,
                    kind = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    browseId = item.browseId ?: return@mapNotNull null,
                    year = year,
                )
            }
            .take(PER_ARTIST)
    }
}
