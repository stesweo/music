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
 * A playlist's cover as a square of up to four of its own sleeves, picked by the
 * user (see CollagePickerDialog). Nothing is combined on its own: a playlist with
 * no pick keeps the first song's sleeve. Built once per pick, kept in `files/playlist_collage/`.
 */
object PlaylistCollage {
    private const val FOLDER = "playlist_collage"
    private const val PREFS = "playlist_collage_picks"
    private const val SIDE = 600
    private const val TILE_FETCH_PX = 400

    private var app: Context? = null
    private val ready = ConcurrentHashMap<String, String>()
    private val building = ConcurrentHashMap.newKeySet<String>()

    /** Read while composing, so a pick or a finished build redraws whatever showed the old cover. */
    private val version = mutableIntStateOf(0)
    private var picks: Map<String, List<String>> = emptyMap()

    /** Set by the view model: lets an open page swap its header cover when the collage changes. */
    var onChanged: ((String) -> Unit)? = null

    fun init(context: Context) {
        app = context.applicationContext
        val raw = app!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("picks", null) ?: return
        picks = runCatching {
            val json = org.json.JSONObject(raw)
            json.keys().asSequence().associateWith { id ->
                val list = json.getJSONArray(id)
                (0 until list.length()).map(list::getString)
            }
        }.getOrDefault(emptyMap())
    }

    /** The sleeves chosen for [browseId], in the order they sit in the square. */
    fun picked(browseId: String): List<String> {
        version.intValue
        return picks[browseId].orEmpty()
    }

    /** Saves the choice (an empty list goes back to the first song's sleeve). */
    fun setPicks(browseId: String, urls: List<String>) {
        val clean = urls.filter { it.isNotBlank() }.take(4)
        picks = if (clean.isEmpty()) picks - browseId else picks + (browseId to clean)
        val json = org.json.JSONObject()
        picks.forEach { (id, list) -> json.put(id, org.json.JSONArray(list)) }
        app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString("picks", json.toString())?.apply()
        version.intValue += 1
        // The same nudge a new artist photo gives, which the lists and pages already rebuild on.
        LocalArtistPhotos.notifyChanged()
        onChanged?.invoke(browseId)
    }

    /** The heart cover that Liked Songs wears, copied out of the app once. */
    fun likedCover(): String? {
        val context = app ?: return null
        val file = File(context.filesDir, "liked_cover_v1.jpg")
        if (!file.isFile || file.length() == 0L) {
            runCatching {
                context.assets.open("liked_cover.jpg").use { input -> file.outputStream().use { input.copyTo(it) } }
            }
        }
        return file.takeIf { it.isFile && it.length() > 0 }?.toURI()?.toString()
    }

    /** The cover for [browseId]: the chosen collage, else the first song's sleeve. */
    fun cover(browseId: String, songs: List<Song>): String? {
        version.intValue // subscribe
        val first = songs.firstNotNullOfOrNull { it.thumbnailUrl?.takeIf(String::isNotBlank) }
        val urls = picks[browseId].orEmpty()
        if (urls.isEmpty()) return first
        if (urls.size == 1) return urls[0]
        val key = sha(urls.joinToString("|"))
        ready[key]?.let { return it }
        val context = app ?: return first
        val file = File(File(context.filesDir, FOLDER).apply { mkdirs() }, "$key.jpg")
        if (file.isFile && file.length() > 0) {
            return (file.toURI().toString() + "?v=" + file.lastModified()).also { ready[key] = it }
        }
        if (building.add(key)) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    if (build(context, urls, file)) {
                        version.intValue += 1
                        LocalArtistPhotos.notifyChanged()
                        onChanged?.invoke(browseId)
                    }
                } finally {
                    building.remove(key)
                }
            }
        }
        return first
    }

    private suspend fun build(context: Context, urls: List<String>, out: File): Boolean {
        // A sleeve that will not load leaves its cell blank rather than losing the whole cover.
        val tiles = urls.mapNotNull { url -> load(context, url) }
        if (tiles.size < 2) return tiles.isNotEmpty() && false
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
