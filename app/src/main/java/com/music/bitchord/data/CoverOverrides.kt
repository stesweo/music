package com.music.bitchord.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Pictures the user chose for an artist or a playlist, kept in the app's own
 * storage (`files/cover_overrides/`) and always winning over the automatic one.
 */
object CoverOverrides {
    private const val FOLDER = "cover_overrides"
    private const val MAX_SIDE = 800

    private var dir: File? = null

    private fun folder(context: Context): File =
        File(context.applicationContext.filesDir, FOLDER).apply { mkdirs() }.also { dir = it }

    private fun String.fileKey(): String =
        MessageDigest.getInstance("SHA-1").digest(trim().lowercase(Locale.ROOT).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun artistKey(name: String) = "artist:$name"
    fun playlistKey(browseId: String) = "playlist:$browseId"

    fun init(context: Context) {
        folder(context)
    }

    /** The chosen picture's `file://` URI for [key], or null when none was chosen. */
    fun uriFor(key: String): String? {
        val file = File(dir ?: return null, key.fileKey() + ".jpg")
        return if (file.isFile && file.length() > 0) {
            // The modified time keeps the image cache from showing the previous pick.
            file.toURI().toString() + "?v=" + file.lastModified()
        } else {
            null
        }
    }

    /** Copies the picture at [source] in as the cover for [key]. Returns false if it couldn't be read. */
    fun set(context: Context, key: String, source: Uri): Boolean = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > MAX_SIDE * 2 || bounds.outHeight / sample > MAX_SIDE * 2) sample *= 2
        val decoded = resolver.openInputStream(source)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return false
        val scale = MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height)
        val bitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true)
        } else {
            decoded
        }
        val target = File(folder(context), key.fileKey() + ".jpg")
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        LocalArtistPhotos.notifyChanged()
        true
    }.getOrDefault(false)

    fun clear(context: Context, key: String) {
        File(folder(context), key.fileKey() + ".jpg").delete()
        LocalArtistPhotos.notifyChanged()
    }

    fun playlistCover(browseId: String): String? = uriFor(playlistKey(browseId))

    /** [list] with each playlist's picture swapped for the one the user chose, where there is one. */
    @Suppress("UNUSED_PARAMETER")
    fun playlistsWithCovers(
        list: List<com.music.bitchord.data.model.UserPlaylist>,
        version: Int,
    ): List<com.music.bitchord.data.model.UserPlaylist> = list.map { p ->
        playlistCover(p.browseId)?.let { p.copy(thumbnailUrl = it) } ?: p
    }

    fun hasCover(key: String): Boolean = uriFor(key) != null

    /** The override key for an artist or playlist target, or null for anything else. */
    fun keyFor(type: com.music.bitchord.data.model.BrowseType, browseId: String?, title: String): String? = when {
        LocalGroups.isArtist(browseId) || type == com.music.bitchord.data.model.BrowseType.ARTIST -> artistKey(title)
        browseId != null && (type == com.music.bitchord.data.model.BrowseType.PLAYLIST || browseId.startsWith("local:")) ->
            playlistKey(browseId)
        else -> null
    }
}
