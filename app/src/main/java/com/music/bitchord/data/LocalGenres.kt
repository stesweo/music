package com.music.bitchord.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** One genre found on the device and the files filed under it. */
class LocalGenre(val name: String, val songs: List<Song>)

/**
 * The genres of the files on this device, read from the genre tables MediaStore
 * builds out of each file's own tags.
 *
 * Nothing here asks the network: a file with no genre tag is simply in no genre,
 * and a genre with no file left on the device is not listed.
 */
object LocalGenres {
    private val SEPARATORS = Regex("[;/,\\u0000]")


    /** The audio ids filed under each genre, as of the last [load]. */
    @Volatile
    private var idsByGenre: Map<String, Set<Long>> = emptyMap()

    /** Whether [song] is filed under [genre], by the genre's name as [load] listed it. */
    fun has(genre: String, song: Song): Boolean {
        if (extra[genre]?.contains(song.videoId) == true) return true
        val id = audioId(song) ?: return false
        return idsByGenre[genre]?.contains(id) == true
    }

    /** The genres [song] is filed under, as [load] last listed them; empty for an untagged file. */
    fun genresOf(song: Song): Set<String> {
        val id = audioId(song) ?: return emptySet()
        return idsByGenre.filterValues { id in it }.keys
    }

    /** Song ids of the Explore collections that are not genres (the surprise mix and so on), by name. */
    @Volatile
    private var extra: Map<String, Set<String>> = emptyMap()

    /** Lets a collection page be rebuilt from the device's files by its [name], as a genre page is. */
    fun register(collections: Collection<LocalGenre>) {
        extra = collections.associate { it.name to it.songs.mapTo(HashSet()) { song -> song.videoId } }
    }

    /**
     * The genres that hold at least one of [songs], by name, each with the
     * tracks of [songs] filed under it. Same-named genres that differ only in
     * letter case are one genre.
     */
    suspend fun load(context: Context, songs: List<Song>): List<LocalGenre> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        // Lower-cased name → the first spelling seen, and the ids filed under it.
        val spelling = LinkedHashMap<String, String>()
        val ids = LinkedHashMap<String, MutableSet<Long>>()
        runCatching {
            resolver.query(
                MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME),
                null,
                null,
                null,
            )?.use { genres ->
                val idColumn = genres.getColumnIndexOrThrow(MediaStore.Audio.Genres._ID)
                val nameColumn = genres.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
                while (genres.moveToNext()) {
                    val raw = genres.getString(nameColumn).orEmpty()
                    // A tag such as "Rock; Pop" or "Hip-Hop/Rap" names several genres:
                    // each is listed on its own, holding the same files.
                    val names = raw.split(SEPARATORS)
                        .map { it.trim() }
                        // A bare ID3v1 number such as "(17)" says nothing a person could read.
                        .filter { name -> name.isNotEmpty() && !name.all { it.isDigit() || it == '(' || it == ')' } }
                        .distinctBy { it.lowercase(Locale.ROOT) }
                    if (names.isEmpty()) continue
                    val members = HashSet<Long>()
                    runCatching {
                        resolver.query(
                            MediaStore.Audio.Genres.Members.getContentUri("external", genres.getLong(idColumn)),
                            arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID),
                            null,
                            null,
                            null,
                        )?.use { rows ->
                            val audioColumn = rows.getColumnIndexOrThrow(MediaStore.Audio.Genres.Members.AUDIO_ID)
                            while (rows.moveToNext()) members.add(rows.getLong(audioColumn))
                        }
                    }
                    names.forEach { name ->
                        val key = name.lowercase(Locale.ROOT)
                        spelling.getOrPut(key) { name }
                        ids.getOrPut(key) { HashSet() }.addAll(members)
                    }
                }
            }
        }
        idsByGenre = ids.mapKeys { (key, _) -> spelling.getValue(key) }
        val byId = songs.mapNotNull { song -> audioId(song)?.let { it to song } }.toMap()
        idsByGenre.mapNotNull { (name, members) ->
            val inGenre = members.mapNotNull(byId::get).distinctBy { it.videoId }
            if (inGenre.isEmpty()) null else LocalGenre(name, inGenre.sortedBy { it.title.lowercase(Locale.ROOT) })
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    /** The MediaStore row a device file's content URI names, or null for anything else. */
    private fun audioId(song: Song): Long? =
        song.localUri?.let { uri -> runCatching { ContentUris.parseId(Uri.parse(uri)) }.getOrNull() }
}
