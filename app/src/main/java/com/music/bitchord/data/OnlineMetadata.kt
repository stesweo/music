package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** What the web knows about one track. */
data class OnlineTrackMetadata(
    val title: String,
    val artist: String,
    val album: String?,
    val year: String?,
    val genre: String?,
    val trackNumber: Int?,
    val trackCount: Int?,
    val discNumber: Int?,
    val durationMs: Long?,
    val artworkUrl: String?,
    val country: String?,
)

/**
 * Looks a song on this device up online (title, artist, album, year, genre,
 * track number, cover) and keeps what the listener accepts on the device, so
 * Song info can show it without asking again.
 */
object OnlineMetadata {

    private const val TAG = "OnlineMetadata"
    private const val FOLDER = "online_metadata"

    private val json = Json { ignoreUnknownKeys = true }
    private var dir: File? = null

    private val client by lazy {
        Http.client.newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .connectTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        dir = File(context.filesDir, FOLDER).also { it.mkdirs() }
    }

    /** What was saved for [song] earlier, if anything. */
    fun stored(song: Song): OnlineTrackMetadata? {
        val file = fileFor(song) ?: return null
        if (!file.exists()) return null
        return runCatching {
            val o = json.parseToJsonElement(file.readText()).jsonObject
            OnlineTrackMetadata(
                title = o["title"]?.jsonPrimitive?.contentOrNull ?: return null,
                artist = o["artist"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                album = o["album"]?.jsonPrimitive?.contentOrNull,
                year = o["year"]?.jsonPrimitive?.contentOrNull,
                genre = o["genre"]?.jsonPrimitive?.contentOrNull,
                trackNumber = o["trackNumber"]?.jsonPrimitive?.intOrNull,
                trackCount = o["trackCount"]?.jsonPrimitive?.intOrNull,
                discNumber = o["discNumber"]?.jsonPrimitive?.intOrNull,
                durationMs = o["durationMs"]?.jsonPrimitive?.longOrNull,
                artworkUrl = o["artworkUrl"]?.jsonPrimitive?.contentOrNull,
                country = o["country"]?.jsonPrimitive?.contentOrNull,
            )
        }.getOrNull()
    }

    fun save(song: Song, meta: OnlineTrackMetadata) {
        val file = fileFor(song) ?: return
        val body: JsonObject = buildJsonObject {
            put("title", meta.title)
            put("artist", meta.artist)
            meta.album?.let { put("album", it) }
            meta.year?.let { put("year", it) }
            meta.genre?.let { put("genre", it) }
            meta.trackNumber?.let { put("trackNumber", it) }
            meta.trackCount?.let { put("trackCount", it) }
            meta.discNumber?.let { put("discNumber", it) }
            meta.durationMs?.let { put("durationMs", it) }
            meta.artworkUrl?.let { put("artworkUrl", it) }
            meta.country?.let { put("country", it) }
        }
        runCatching { file.writeText(body.toString()) }
    }

    fun forget(song: Song) {
        fileFor(song)?.delete()
    }

    /**
     * The best match for [song], or null when nothing close enough is found.
     * Throws on a network error, so the caller can say "offline" rather than
     * "not found".
     */
    suspend fun fetch(song: Song): OnlineTrackMetadata? = withContext(Dispatchers.IO) {
        val title = song.title.cleaned()
        val artist = song.artist.cleaned()
        if (title.isBlank()) return@withContext null
        val term = URLEncoder.encode("$artist $title".trim(), "UTF-8")
        val url = "https://itunes.apple.com/search?media=music&entity=song&limit=15&term=$term"
        val body = client.newCall(Request.Builder().url(url).build()).execute()
            .use { if (it.isSuccessful) it.body?.string() else throw java.io.IOException("HTTP ${it.code}") }
            ?: return@withContext null
        val wantedTitle = title.key()
        val wantedArtist = artist.key()
        val wantedMs = parseDurationMs(song.durationText)
        val results = json.parseToJsonElement(body).jsonObject["results"]?.jsonArray.orEmpty().map { it.jsonObject }
        var best: JsonObject? = null
        var bestScore = 0
        for (row in results) {
            if (row["kind"]?.jsonPrimitive?.contentOrNull != "song") continue
            val name = row["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty().cleaned().key()
            val by = row["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty().key()
            var score = 0
            score += when {
                name == wantedTitle -> 6
                name.isNotEmpty() && (name in wantedTitle || wantedTitle in name) -> 3
                else -> 0
            }
            if (score == 0) continue
            score += when {
                wantedArtist.isEmpty() -> 0
                by == wantedArtist -> 4
                by.isNotEmpty() && (by in wantedArtist || wantedArtist in by) -> 2
                else -> -3
            }
            val ms = row["trackTimeMillis"]?.jsonPrimitive?.longOrNull
            if (wantedMs != null && ms != null) {
                val gap = abs(ms - wantedMs)
                score += if (gap <= 3_000) 3 else if (gap <= 8_000) 1 else -2
            }
            if (score > bestScore) {
                bestScore = score
                best = row
            }
        }
        val row = best?.takeIf { bestScore >= 6 } ?: return@withContext null
        fun text(key: String) = row[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        OnlineTrackMetadata(
            title = text("trackName") ?: song.title,
            artist = text("artistName") ?: song.artist,
            album = text("collectionName"),
            year = text("releaseDate")?.take(4)?.takeIf { it.all(Char::isDigit) },
            genre = text("primaryGenreName"),
            trackNumber = row["trackNumber"]?.jsonPrimitive?.intOrNull,
            trackCount = row["trackCount"]?.jsonPrimitive?.intOrNull,
            discNumber = row["discNumber"]?.jsonPrimitive?.intOrNull,
            durationMs = row["trackTimeMillis"]?.jsonPrimitive?.longOrNull,
            artworkUrl = text("artworkUrl100")?.replace("100x100bb", "1000x1000bb"),
            country = text("country"),
        )
    }

    private fun fileFor(song: Song): File? {
        val folder = dir ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest(song.videoId.toByteArray())
        return File(folder, digest.joinToString("") { "%02x".format(it) } + ".json")
    }

    private fun parseDurationMs(text: String?): Long? {
        val parts = text?.trim()?.split(":")?.mapNotNull { it.toLongOrNull() } ?: return null
        if (parts.isEmpty() || parts.size > 3) return null
        return parts.fold(0L) { acc, part -> acc * 60 + part } * 1000
    }

    /** Drops "(feat. …)", "[Official Audio]" and the like, which no catalogue lists in the title. */
    private fun String.cleaned(): String =
        replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").replace(Regex("""\s+"""), " ").trim()

    private fun String.key(): String = lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}
