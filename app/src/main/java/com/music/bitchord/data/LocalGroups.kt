package com.music.bitchord.data

import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.download.DownloadedCollection
import com.music.bitchord.download.Downloads
import java.util.Locale

/**
 * One album, playlist or artist inside a device folder, opened from the
 * folder's Albums or Artists tab as a page of its own — the same release page
 * an album off YouTube gets, not a list drawn inline in the folder.
 *
 * [browseId] is what makes it a page. A release downloaded whole is its own
 * download record's page ([Downloads.pageIdFor]); anything grouped off tags is
 * a [LocalGroups] id naming the folder and the name, so the page can be read
 * again after a delete or a rescan, or reopened from the player's "Playing
 * from", without anything having to hold on to the rows.
 */
data class LocalGroup(
    val browseId: String,
    val title: String,
    /** The credit under the title: an album's artist, or blank. */
    val subtitle: String,
    val thumbnailUrl: String?,
    /** [BrowseType.ALBUM], [BrowseType.PLAYLIST] for a playlist downloaded whole, [BrowseType.OTHER] for an artist. */
    val type: BrowseType,
    /** In the release's own order — see [sortedForAlbum]. */
    val songs: List<Song>,
    /** The record this was downloaded whole under; null for a tag grouping. */
    val downloadId: String? = null,
)

/**
 * The albums and artists a device folder's tracks group into, and the page ids
 * those groupings are addressed by.
 *
 * Kept out of the UI because both sides need it: the folder draws the
 * groupings, and the view model has to rebuild one from a fresh listing when
 * its page is reloaded or reopened by id.
 */
object LocalGroups {
    /**
     * Under `local:` like every other page whose tracks are already on the
     * device — which is what keeps the download button off it — but in a
     * segment of its own, so it is never mistaken for one of the folders.
     */
    const val PREFIX = "local:group:"
    private const val ALBUM = "album"
    private const val ARTIST = "artist"
    private const val FOLDER = "folder"
    private const val GENRE = "genre"

    fun albumPageId(folderId: String, name: String): String = pageId(ALBUM, folderId, name)

    fun artistPageId(folderId: String, name: String): String = pageId(ARTIST, folderId, name)

    /** One directory on the device, by its full path — see [foldersOf]. */
    fun directoryPageId(folderId: String, path: String): String = pageId(FOLDER, folderId, path)

    // `local:group:album:downloads:Some: Name` — the folder id is always
    // `local:<word>`, so only its word is stored and the name, which may hold
    // colons of its own, is everything after it.
    private fun pageId(kind: String, folderId: String, name: String) =
        "$PREFIX$kind:${folderId.removePrefix("local:")}:$name"

    private val KINDS = setOf(ALBUM, ARTIST, FOLDER, GENRE)

    private class Parsed(val kind: String, val folderId: String, val name: String)

    private fun parse(browseId: String?): Parsed? {
        if (browseId == null || !browseId.startsWith(PREFIX)) return null
        val parts = browseId.removePrefix(PREFIX).split(':', limit = 3)
        if (parts.size != 3 || parts[0] !in KINDS || parts[1].isEmpty()) return null
        return Parsed(parts[0], "local:" + parts[1], parts[2])
    }

    /** The device folder [browseId] groups part of, or null if it isn't a grouping. */
    fun folderOf(browseId: String?): String? = parse(browseId)?.folderId

    /** What kind of page [browseId] is, or null if it isn't a grouping. */
    fun typeOf(browseId: String): BrowseType? =
        parse(browseId)?.let {
            when (it.kind) {
                ALBUM -> BrowseType.ALBUM
                // A directory is a list somebody put together by hand, which is
                // what a playlist is too — and it plays like one.
                FOLDER, GENRE -> BrowseType.PLAYLIST
                else -> BrowseType.OTHER
            }
        }

    fun isArtist(browseId: String?): Boolean = parse(browseId)?.kind == ARTIST

    fun isDirectory(browseId: String?): Boolean = parse(browseId)?.kind == FOLDER

    /** The rows of [folderSongs] the grouping [browseId] names, in the order its page lists them. */
    fun songsOf(browseId: String, folderSongs: List<Song>): List<Song> {
        val group = parse(browseId) ?: return emptyList()
        return when (group.kind) {
            ALBUM -> folderSongs.filter { it.albumName.equals(group.name, ignoreCase = true) }.sortedForAlbum()
            FOLDER -> folderSongs.filter { it.directory() == group.name }.sortedByTitle()
            GENRE -> folderSongs.filter { LocalGenres.has(group.name, it) }.sortedByTitle()
            else -> folderSongs.filter { song -> artistNames(song).any { it.equals(group.name, ignoreCase = true) } }.sortedByTitle()
        }
    }

    /**
     * The Albums tab: the releases downloaded whole, then whatever else the
     * files' own album tags group up.
     *
     * The two are merged rather than shown as separate sections because they are
     * the same kind of thing to whoever is looking for one — a folder of songs
     * with a name they remember. What matters is only that the *named* ones win
     * a collision: an album downloaded whole also stamps its name onto each of
     * its tracks (see `withAlbum` in MainActivity), so without this every one of
     * them would appear twice, once with its cover and once without.
     *
     * A playlist cannot be derived from tags at all — its tracks are off forty
     * different releases and none of them says which playlist it was pulled
     * from — so [collections] is the only way one appears here. Empty for
     * Local Music, where nothing was asked for through this app.
     *
     * Releases lead within their own alphabetical run rather than being sorted
     * together, because a tag grouping is a guess and a recorded release is not.
     */
    fun albumsOf(
        folderId: String,
        songs: List<Song>,
        collections: List<DownloadedCollection>,
    ): List<LocalGroup> {
        val asked = collections.map { collection ->
            LocalGroup(
                browseId = Downloads.pageIdFor(collection.id),
                title = collection.title,
                // A playlist's tracks are off forty releases, so the first
                // one's artist is no credit for it.
                subtitle = collection.subtitle.ifBlank {
                    if (collection.playlist) "" else collection.songs.firstOrNull()?.artist.orEmpty()
                },
                thumbnailUrl = collection.thumbnailUrl,
                type = if (collection.playlist) BrowseType.PLAYLIST else BrowseType.ALBUM,
                songs = collection.songs,
                downloadId = collection.id,
            )
        }
        val claimed = asked.mapTo(HashSet()) { it.title.lowercase(Locale.ROOT) }
        val derived = songs
            .groupBy { it.albumName?.lowercase(Locale.ROOT) }
            .mapNotNull { (_, group) ->
                val name = group.groupingBy { it.albumName }.eachCount().maxByOrNull { it.value }?.key
                // Null is every track that never said what release it was off,
                // and there is no row to draw for "no album" — those are the
                // Songs tab's and nothing else's.
                if (name == null || name.lowercase(Locale.ROOT) in claimed) return@mapNotNull null
                album(folderId, name, group)
            }
        return (asked + derived).sortedWith(
            compareByDescending<LocalGroup> { it.downloadId != null }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )
    }

    /**
     * The Artists tab, by name. The picture is the artist's own, fetched by
     * [LocalArtistPhotos] and saved on the device; until it is there (or if
     * none exists) the page opens on a placeholder, as a track's sleeve is not
     * a picture of whoever made it.
     */
    fun artistsOf(folderId: String, songs: List<Song>, sort: LocalMusicSort = LocalMusicSort.TITLE_ASC): List<LocalGroup> =
        songs.flatMap { song -> artistNames(song).map { name -> name to song } }
            // "ADIL", "Adil" and "adil" are one artist: grouped without regard to case, and
            // shown as the spelling that appears most often.
            .groupBy { it.first.lowercase(Locale.ROOT) }
            .map { (_, pairs) ->
                val name = pairs.groupingBy { it.first }.eachCount().maxByOrNull { it.value }!!.key
                artist(folderId, name, pairs.map { it.second }.distinctBy { it.videoId })
            }
            .let { artists ->
                if (sort == LocalMusicSort.SONG_COUNT) {
                    artists.sortedWith(
                        compareByDescending<LocalGroup> { it.songs.size }.thenBy { it.title.lowercase(Locale.ROOT) },
                    )
                } else {
                    artists.sortedBy { it.title.lowercase(Locale.ROOT) }
                }
            }

    private val ARTIST_SEPARATORS = Regex(
        """\s*(?:,|;|\s&\s|\s(?:feat\.?|ft\.?|featuring|with|x)\s)\s*""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The artists a track is credited to, one by one: "A, B & C" and "A feat. B"
     * are each a list of names, so a collaboration is filed under every one of
     * them rather than as an artist of its own.
     */
    fun artistNames(song: Song): List<String> {
        // A name with a comma in it is one artist, not a credit list: set it
        // aside before the split and put it back after.
        var credit = song.artist
        val kept = SINGLE_ARTISTS.filter { credit.contains(it, ignoreCase = true) }
        kept.forEachIndexed { index, name ->
            credit = credit.replace(Regex(Regex.escape(name), RegexOption.IGNORE_CASE), "\u0001$index\u0001")
        }
        val names = credit.split(ARTIST_SEPARATORS)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { part ->
                kept.foldIndexed(part) { index, text, name -> text.replace("\u0001$index\u0001", name) }
            }
            .distinctBy { it.lowercase(Locale.ROOT) }
        return names.ifEmpty { listOf(song.artist) }
    }

    /** Artists whose name contains a comma or an "&", and so must not be split into two. */
    private val SINGLE_ARTISTS = listOf("Tyler, The Creator")

    /**
     * The Folders tab: every directory on the device holding any of [songs],
     * the way a file manager would name it, with where it sits under it.
     *
     * A track with no path — one off a file server, or a scanner row that never
     * said — has no directory to be in, and is the Songs tab's alone. Two
     * directories of the same name in different places stay two rows; the
     * subtitle is what tells them apart.
     */
    fun foldersOf(folderId: String, songs: List<Song>): List<LocalGroup> =
        songs.groupBy { it.directory() }
            .mapNotNull { (path, group) ->
                if (path == null) return@mapNotNull null
                folder(folderId, path, group)
            }
            .sortedWith(compareBy<LocalGroup> { it.title.lowercase(Locale.ROOT) }.thenBy { it.subtitle })

    /** One device directory offered as a playlist: its full path and the tracks that would go in. */
    class DirectoryChoice(
        val path: String,
        val title: String,
        /** Where it sits, as [foldersOf] reads it, so two folders of one name can be told apart. */
        val subtitle: String,
        val songs: List<Song>,
    )

    /**
     * The directories that hold any of [songs], each with the tracks a playlist
     * made from it would take.
     *
     * With [includeSubfolders] a directory takes everything beneath it as well,
     * so a "Music" folder becomes one playlist of the whole tree; without it,
     * only the files directly inside. Tracks with no known path belong to no
     * directory and are left out.
     */
    fun directoryChoices(songs: List<Song>, includeSubfolders: Boolean): List<DirectoryChoice> {
        val byDirectory = songs.groupBy { it.directory() }
        return byDirectory.keys.filterNotNull().mapNotNull { path ->
            val picked = if (includeSubfolders) {
                byDirectory.entries
                    .filter { (dir, _) -> dir != null && (dir == path || dir.startsWith("$path/")) }
                    .flatMap { it.value }
            } else {
                byDirectory[path].orEmpty()
            }
            if (picked.isEmpty()) return@mapNotNull null
            DirectoryChoice(
                path = path,
                title = path.substringAfterLast('/').ifBlank { path },
                subtitle = path.substringBeforeLast('/', "").readablePath(),
                songs = picked.distinctBy { it.localUri ?: it.videoId }.sortedByTitle(),
            )
        }.sortedWith(compareBy<DirectoryChoice> { it.title.lowercase(Locale.ROOT) }.thenBy { it.subtitle })
    }

    /**
     * The grouping [browseId] names, rebuilt from [songs] — its own rows, as
     * [songsOf] picks them — or null if it isn't a grouping.
     *
     * For a page opened by its id alone, such as from the player's "Playing
     * from", so it gets the same cover and credit as when its tab row opens it.
     */
    fun groupOf(browseId: String, songs: List<Song>): LocalGroup? {
        val group = parse(browseId) ?: return null
        return when (group.kind) {
            ALBUM -> album(group.folderId, group.name, songs)
            FOLDER -> folder(group.folderId, group.name, songs)
            GENRE -> genre(group.folderId, group.name, songs)
            else -> artist(group.folderId, group.name, songs)
        }
    }

    private fun album(folderId: String, name: String, songs: List<Song>) = LocalGroup(
        browseId = albumPageId(folderId, name),
        title = name,
        subtitle = songs.firstOrNull()?.artist.orEmpty(),
        thumbnailUrl = songs.firstNotNullOfOrNull { it.thumbnailUrl },
        type = BrowseType.ALBUM,
        songs = songs.sortedForAlbum(),
    )

    private fun artist(folderId: String, name: String, songs: List<Song>) = LocalGroup(
        browseId = artistPageId(folderId, name),
        title = name,
        subtitle = "",
        thumbnailUrl = CoverOverrides.uriFor(CoverOverrides.artistKey(name)) ?: LocalArtistPhotos.photoUri(name),
        type = BrowseType.OTHER,
        songs = songs.sortedByTitle(),
    )

    /** The page of the device's songs filed under [name]: the Explore tab's way into a genre. */
    fun genreGroup(folderId: String, name: String, songs: List<Song>): LocalGroup = genre(folderId, name, songs)

    private fun genre(folderId: String, name: String, songs: List<Song>) = LocalGroup(
        browseId = pageId(GENRE, folderId, name),
        title = name,
        subtitle = "",
        thumbnailUrl = PlaylistCollage.cover(pageId(GENRE, folderId, name), songs),
        type = BrowseType.PLAYLIST,
        songs = songs.sortedByTitle(),
    )

    private fun folder(folderId: String, path: String, songs: List<Song>) = LocalGroup(
        browseId = directoryPageId(folderId, path),
        title = path.substringAfterLast('/').ifBlank { path },
        subtitle = path.substringBeforeLast('/', "").readablePath(),
        thumbnailUrl = PlaylistCollage.cover(directoryPageId(folderId, path), songs),
        type = BrowseType.PLAYLIST,
        songs = songs.sortedByTitle(),
    )

    /** The directory a device file sits in, or null when its path isn't known. */
    private fun Song.directory(): String? =
        localPath?.replace('\\', '/')?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() }

    /**
     * `/storage/emulated/0/Music/Rock` as `Music/Rock`: the volume is the same
     * for nearly everything on a phone and reads as noise. A memory card keeps
     * its name, since that is exactly what tells its folders apart.
     */
    private fun String.readablePath(): String = when {
        startsWith("/storage/emulated/0") -> removePrefix("/storage/emulated/0").trimStart('/')
        startsWith("/storage/") -> removePrefix("/storage/")
        else -> trimStart('/')
    }
}

/**
 * Whether this track is a hit for a query typed into a page's filter box — or
 * into the Search tab with its Library source picked, which has to find the
 * same tracks a folder would.
 */
fun Song.matchesSearch(query: String): Boolean =
    title.contains(query, ignoreCase = true) ||
        artist.contains(query, ignoreCase = true) ||
        albumName?.contains(query, ignoreCase = true) == true

/** A device folder's running order, per the sort its top bar menu picked. */
fun List<Song>.sortedForLibrary(order: LocalMusicSort): List<Song> = when (order) {
    LocalMusicSort.TITLE_ASC -> sortedByTitle()
    LocalMusicSort.TITLE_DESC -> sortedWith(compareByDescending<Song> { it.title.lowercase(Locale.ROOT) })
    LocalMusicSort.DATE_ADDED -> sortedWith(
        compareByDescending<Song> { it.localDateAddedSeconds ?: Long.MIN_VALUE }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
    )
    LocalMusicSort.SONG_COUNT -> sortedByTitle()
    LocalMusicSort.DATE_MODIFIED -> sortedWith(
        compareByDescending<Song> { it.localDateModifiedSeconds ?: Long.MIN_VALUE }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
    )
}

private fun List<Song>.sortedByTitle(): List<Song> =
    sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

/**
 * Release order for one tag-derived album: by the file's own track number,
 * falling back to title only for rows whose tags say nothing. Untagged rows
 * sort after tagged ones rather than interleaving at the head.
 */
fun List<Song>.sortedForAlbum(): List<Song> {
    if (none { it.trackNumber != null }) return this
    return sortedWith(
        compareBy<Song> { it.trackNumber ?: Int.MAX_VALUE }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
    )
}

/**
 * Whether a track list is one album's own tracks rather than an artist's mixed
 * rows: every song names the same album and at least one carries a tag number.
 * Only then does a numbered row show the tag's number rather than its place.
 */
fun List<Song>.useTrackTags(): Boolean {
    if (isEmpty() || none { it.trackNumber != null }) return false
    val album = first().albumName ?: return false
    return all { it.albumName == album }
}
