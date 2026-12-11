package com.music.bitchord.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File

/**
 * Sharper covers for songs on this device whose own artwork is small enough to
 * look pixelated: a better picture is fetched from Spotify and saved in the
 * app's storage (`files/hq_covers/<media id>.jpg`), and shows from then on.
 *
 * Only songs in the player's own playlists (Liked songs and the rest) are looked
 * at, each once; a song with no good match is remembered and left alone.
 */
object HqCovers {
    private const val FOLDER = "hq_covers"
    private const val PREFS = "bitchord_hq_covers"
    private const val KEY_CHECKED = "checked"
    /** Below this many pixels on the short side, a cover shows visible pixelation on a phone. */
    private const val MIN_SIDE = 600
    private const val MAX_BYTES = 6L * 1024 * 1024

    private var dir: File? = null
    private var ids: Set<String> = emptySet()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun idOf(uri: String?): String? = uri?.substringAfterLast('/')?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

    fun init(context: Context) {
        val folder = File(context.applicationContext.filesDir, FOLDER).apply { mkdirs() }
        dir = folder
        ids = folder.list().orEmpty().filter { it.endsWith(".jpg") }.map { it.removeSuffix(".jpg") }.toSet()
        val app = context.applicationContext
        io.launch {
            // Wait out app start-up, and only look again when the set of songs
            // changes: saving a sharper cover republishes the lists, which used
            // to start another full pass over every song, again and again.
            delay(20_000)
            OfflinePlaylists.playlists
                .map { lists -> lists.flatMap { it.songs }.mapNotNull { it.localUri }.toSet() }
                .distinctUntilChanged()
                .collectLatest { uris ->
                    delay(3_000)
                    val songs = OfflinePlaylists.playlists.value.flatMap { it.songs }
                        .filter { it.localUri in uris }.distinctBy { it.localUri }
                    upgrade(app, songs)
                }
        }
    }

    /** Drops the saved sharper cover for [song], once the file carries its own new one. */
    fun forget(song: Song) {
        val id = idOf(song.localUri) ?: return
        File(dir ?: return, "$id.jpg").delete()
        ids = ids - id
    }

    /** [song] with its saved sharper cover, when there is one. */
    fun apply(song: Song): Song {
        val id = idOf(song.localUri) ?: return song
        if (id !in ids) return song
        val file = File(dir ?: return song, "$id.jpg")
        if (!file.isFile) return song
        return song.copy(thumbnailUrl = file.toURI().toString() + "?v=" + file.lastModified())
    }

    /** Looks for a sharper cover for [song] right now, ignoring earlier checks; says what happened. */
    suspend fun refreshNow(context: Context, song: Song): String = kotlinx.coroutines.withContext(Dispatchers.IO) {
        refreshNowIo(context, song)
    }

    private suspend fun refreshNowIo(context: Context, song: Song): String {
        val id = idOf(song.localUri) ?: return "This song isn't a file on the device."
        val uri = song.localUri ?: return "This song isn't a file on the device."
        if (dir == null) init(context)
        return runCatching {
            if (!SpotifyImages.reachable()) return "Couldn't reach Spotify. Check the connection and try again."
            val side = embeddedSide(context, uri)
            val url = SpotifyImages.trackCover(song.artist, song.title)
                ?: return "No Spotify match for \"${song.title}\" by ${song.artist} (${SpotifyImages.lastDiag})."
            val target = File(dir ?: return "Storage isn't ready.", "$id.jpg")
            val tmp = File(target.parentFile, "$id.tmp")
            Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return "Spotify's picture couldn't be downloaded (HTTP ${r.code})."
                tmp.outputStream().use { out -> r.body?.byteStream()?.copyTo(out) }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, bounds)
            val got = minOf(bounds.outWidth, bounds.outHeight)
            if (got <= side || !tmp.renameTo(target)) {
                tmp.delete()
                return "The cover in the file (${side}px) is already as sharp as Spotify's (${got}px)."
            }
            ids = ids + id
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).let { p ->
                p.edit().putStringSet(KEY_CHECKED, p.getStringSet(KEY_CHECKED, emptySet()).orEmpty() + id).apply()
            }
            OfflinePlaylists.refreshCovers()
            LocalArtistPhotos.notifyChanged()
            "Saved a sharper cover (${got}px, was ${side}px). It shows in your playlists and Liked songs."
        }.getOrElse { "Something went wrong: ${it.message ?: it::class.java.simpleName}" }
    }

    private suspend fun upgrade(context: Context, songs: List<Song>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val checked = prefs.getStringSet(KEY_CHECKED, emptySet()).orEmpty().toMutableSet()
        var saved = false
        for (song in songs) {
            // Background fetching waits while the phone is saving power.
            val power = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            if (power?.isPowerSaveMode == true) break
            if (com.music.bitchord.data.settings.AppSettings.offlineFor(song)) continue
            val id = idOf(song.localUri) ?: continue
            if (id in checked || id in ids) continue
            val ok = runCatching { fetchIfBlurry(context, song, id) }.getOrNull() ?: continue // null: try again later
            checked += id
            prefs.edit().putStringSet(KEY_CHECKED, checked.toSet()).apply()
            if (ok) saved = true
            delay(400)
        }
        if (saved) {
            OfflinePlaylists.refreshCovers()
            LocalArtistPhotos.notifyChanged()
        }
    }

    /** true = a sharper cover was saved, false = nothing to do for this song, null = couldn't tell (network). */
    private suspend fun fetchIfBlurry(context: Context, song: Song, id: String): Boolean? {
        val uri = song.localUri ?: return false
        val side = embeddedSide(context, uri)
        if (side >= MIN_SIDE) return false
        val url = SpotifyImages.trackCover(song.artist, song.title) ?: return false
        val client = Http.client
        val target = File(dir ?: return null, "$id.jpg")
        val tmp = File(target.parentFile, "$id.tmp")
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val body = r.body ?: return null
            if (body.contentLength() > MAX_BYTES) return false
            tmp.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(tmp.path, bounds)
        // Only worth keeping when it really is sharper than what the file has.
        if (minOf(bounds.outWidth, bounds.outHeight) <= side || !tmp.renameTo(target)) {
            tmp.delete()
            return false
        }
        ids = ids + id
        return true
    }

    /** The short side of the picture embedded in the file, or 0 when it has none. */
    private fun embeddedSide(context: Context, uri: String): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(uri))
            val bytes = retriever.embeddedPicture ?: return 0
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            minOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(0)
        } catch (_: Exception) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }
}
