package com.music.bitchord.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.runtime.mutableIntStateOf
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * A playlist's own cover: its four most recently added songs' sleeves in a square,
 * newest top-left. Built once per set of four, kept in `files/playlist_collage/`.
 */
object PlaylistCollage {
    private const val FOLDER = "playlist_collage"
    private const val SIDE = 600
    private const val TILE_FETCH_PX = 400

    private var app: Context? = null
    private val ready = ConcurrentHashMap<String, String>()
    private val building = ConcurrentHashMap.newKeySet<String>()

    /** Read while composing, so a cover that finishes building redraws whatever showed its absence. */
    private val version = mutableIntStateOf(0)

    fun init(context: Context) {
        app = context.applicationContext
    }

    /** The collage for [songs] (oldest first), a lone sleeve when only one exists, or null while it builds. */
    fun cover(songs: List<Song>): String? {
        version.intValue // subscribe
        val urls = songs.asReversed().mapNotNull { it.thumbnailUrl?.takeIf(String::isNotBlank) }.take(4)
        if (urls.isEmpty()) return null
        if (urls.size == 1) return urls[0]
        val key = sha(urls.joinToString("|"))
        ready[key]?.let { return it }
        val context = app ?: return null
        val file = File(File(context.filesDir, FOLDER).apply { mkdirs() }, "$key.jpg")
        if (file.isFile && file.length() > 0) {
            return (file.toURI().toString() + "?v=" + file.lastModified()).also { ready[key] = it }
        }
        if (building.add(key)) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    if (build(context, urls, file)) version.intValue += 1
                } finally {
                    building.remove(key)
                }
            }
        }
        return null
    }

    private suspend fun build(context: Context, urls: List<String>, out: File): Boolean {
        val tiles = urls.map { url -> load(context, url) ?: return false }
        val canvasBitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        val half = SIDE / 2
        val cells = when (tiles.size) {
            2 -> listOf(Rect(0, 0, half, SIDE), Rect(half, 0, SIDE, SIDE))
            3 -> listOf(Rect(0, 0, half, SIDE), Rect(half, 0, SIDE, half), Rect(half, half, SIDE, SIDE))
            else -> listOf(Rect(0, 0, half, half), Rect(half, 0, SIDE, half), Rect(0, half, half, SIDE), Rect(half, half, SIDE, SIDE))
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        tiles.forEachIndexed { i, tile ->
            val cell = cells[i]
            // Centre-crop the sleeve into its cell.
            val scale = maxOf(cell.width().toFloat() / tile.width, cell.height().toFloat() / tile.height)
            val w = (cell.width() / scale).toInt().coerceAtMost(tile.width)
            val h = (cell.height() / scale).toInt().coerceAtMost(tile.height)
            val src = Rect((tile.width - w) / 2, (tile.height - h) / 2, (tile.width + w) / 2, (tile.height + h) / 2)
            canvas.drawBitmap(tile, src, cell, paint)
        }
        val tmp = File(out.parentFile, out.name + ".tmp")
        val ok = runCatching {
            tmp.outputStream().use { canvasBitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            tmp.renameTo(out)
        }.getOrDefault(false)
        canvasBitmap.recycle()
        return ok
    }

    private suspend fun load(context: Context, url: String): Bitmap? {
        val request = ImageRequest.Builder(context)
            .data(url.artworkAt(TILE_FETCH_PX) ?: url)
            .size(TILE_FETCH_PX)
            .allowHardware(false)
            .build()
        val result = runCatching { SingletonImageLoader.get(context).execute(request) }.getOrNull()
        return (result as? SuccessResult)?.image?.toBitmap()
    }

    private fun sha(text: String) =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
