package com.music.bitchord.data

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

/** The text tags of a song, as the editor shows them. */
data class SongTags(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val year: String = "",
    val genre: String = "",
    val track: String = "",
)

/**
 * Reads and writes the tags *inside* the audio file, so a change shows up in
 * every other app too. The file is edited as a copy in the cache and written
 * back through the content resolver, which is the only way into a media file
 * that scoped storage leaves open.
 */
object TagEditor {
    init {
        // Android has no javax.imageio; the library's own switch keeps it off that path.
        runCatching {
            val options = Class.forName("org.jaudiotagger.tag.TagOptionSingleton")
                .getMethod("getInstance").invoke(null)
            options.javaClass.getMethod("setAndroid", Boolean::class.javaPrimitiveType).invoke(options, true)
        }
    }

    private fun Throwable.where(): String =
        (this::class.java.name + ": " + (message ?: "")) + "\n  @ " +
            stackTrace.take(8).joinToString("\n  < ") { it.className + "." + it.methodName + ":" + it.lineNumber }

    private fun extensionOf(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0).orEmpty()
                val ext = name.substringAfterLast('.', "")
                if (ext.isNotEmpty()) return ext.lowercase()
            }
        }
        return "mp3"
    }

    private fun copyToCache(context: Context, uri: Uri): File {
        val out = File(context.cacheDir, "tag_edit.${extensionOf(context, uri)}")
        context.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { input.copyTo(it) }
        } ?: error("The file couldn't be opened.")
        return out
    }

    /** The tags stored in the file, or null when it can't be read. */
    suspend fun read(context: Context, song: Song): SongTags? = withContext(Dispatchers.IO) {
        val uri = song.localUri?.let(Uri::parse) ?: return@withContext null
        val tmp = runCatching { copyToCache(context, uri) }.getOrNull() ?: return@withContext null
        try {
            val tag = AudioFileIO.read(tmp).tag
            fun f(key: FieldKey) = runCatching { tag?.getFirst(key) }.getOrNull().orEmpty()
            SongTags(
                title = f(FieldKey.TITLE).ifBlank { song.title },
                artist = f(FieldKey.ARTIST).ifBlank { song.artist },
                album = f(FieldKey.ALBUM).ifBlank { song.albumName.orEmpty() },
                albumArtist = f(FieldKey.ALBUM_ARTIST),
                year = f(FieldKey.YEAR),
                genre = f(FieldKey.GENRE),
                track = f(FieldKey.TRACK),
            )
        } catch (e: Throwable) {
            DebugLog.w("TagEditor", "read failed: ${e.where()}")
            SongTags(title = song.title, artist = song.artist, album = song.albumName.orEmpty())
        } finally {
            tmp.delete()
        }
    }

    /** Downloads a picture and returns its bytes as a JPEG or PNG, or null. */
    suspend fun download(url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful) r.body?.bytes() else null
            }
        }.getOrNull()
    }

    /**
     * Writes [tags] (and [cover], when given) into the file behind [song] and
     * tells MediaStore. Needs write access to the file already granted.
     * Returns null on success, or a message saying what went wrong.
     */
    suspend fun write(context: Context, song: Song, tags: SongTags, cover: ByteArray?): String? =
        withContext(Dispatchers.IO) {
            val uri = song.localUri?.let(Uri::parse) ?: return@withContext "This song isn't a file on the device."
            var coverProblem: String? = null
            val tmp = try {
                copyToCache(context, uri)
            } catch (e: Throwable) {
                return@withContext "Couldn't open the file: ${e.message}"
            }
            try {
                val audio = AudioFileIO.read(tmp)
                val tag = audio.tagOrCreateAndSetDefault
                fun put(key: FieldKey, value: String) {
                    if (value.isBlank()) runCatching { tag.deleteField(key) } else tag.setField(key, value.trim())
                }
                put(FieldKey.TITLE, tags.title)
                put(FieldKey.ARTIST, tags.artist)
                put(FieldKey.ALBUM, tags.album)
                put(FieldKey.ALBUM_ARTIST, tags.albumArtist)
                put(FieldKey.YEAR, tags.year)
                put(FieldKey.GENRE, tags.genre)
                put(FieldKey.TRACK, tags.track)
                if (cover != null) {
                    try {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(cover, 0, cover.size, bounds)
                        val mime = if (bounds.outMimeType == "image/png") "image/png" else "image/jpeg"
                        if (tag is org.jaudiotagger.tag.flac.FlacTag) {
                            // The generic artwork path reads the picture with desktop-only code;
                            // a FLAC picture block can be built from the bytes directly.
                            val picture = org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture(
                                cover, 3, mime, "", bounds.outWidth, bounds.outHeight, 24, 0,
                            )
                            tag.deleteArtworkField()
                            tag.setField(picture)
                        } else {
                            val art = org.jaudiotagger.tag.images.ArtworkFactory.getNew()
                            art.binaryData = cover
                            art.mimeType = mime
                            art.pictureType = 3
                            art.description = ""
                            // Built before the old one goes, so a failure leaves the cover as it was.
                            val field = tag.createField(art)
                            tag.deleteArtworkField()
                            tag.setField(field)
                        }
                    } catch (e: Throwable) {
                        coverProblem = e.where()
                    }
                }
                audio.commit()
                context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    tmp.inputStream().use { it.copyTo(out) }
                } ?: return@withContext "The file couldn't be written."
            } catch (e: SecurityException) {
                return@withContext "Android didn't allow changing this file."
            } catch (e: Throwable) {
                return@withContext "Couldn't save the tags: ${e.where()}"
            } finally {
                tmp.delete()
            }
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.TITLE, tags.title)
                    put(MediaStore.Audio.Media.ARTIST, tags.artist)
                    put(MediaStore.Audio.Media.ALBUM, tags.album)
                    tags.year.toIntOrNull()?.let { put(MediaStore.Audio.Media.YEAR, it) }
                    tags.track.substringBefore('/').toIntOrNull()?.let { put(MediaStore.Audio.Media.TRACK, it) }
                }
                context.contentResolver.update(uri, values, null, null)
            }
            // What the app had cached about this file is stale now.
            File(context.cacheDir, "embedded_art").deleteRecursively()
            HqCovers.forget(song)
            OfflinePlaylists.retag(uri.toString(), tags.title, tags.artist, tags.album)
            LocalArtistPhotos.notifyChanged()
            coverProblem?.let { "TAGS SAVED, BUT THE COVER FAILED:\n$it" }
        }
}
