package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.data.DebugLog as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Pictures of the artists in the files on this device, fetched from the
 * internet (Deezer's public artist search, no key needed) and kept in the app's
 * own storage — `files/artist_photos/` — so they show offline from then on and
 * are fetched once per artist.
 *
 * A name Deezer doesn't know, or knows only as someone with another name, gets
 * no picture and is remembered as a miss for [MISS_TTL_MS] so a library full of
 * obscure names isn't searched again on every launch.
 */
object LocalArtistPhotos {

    private const val TAG = "LocalArtistPhotos"
    private const val FOLDER = "artist_photos"
    private const val MISS_TTL_MS = 14L * 24 * 60 * 60 * 1000
    private const val PARALLEL = 2
    private const val PAUSE_MS = 250L
    private const val ROUNDS = 3
    private const val RETRY_DELAY_MS = 4_000L
    private const val MAX_BYTES = 4L * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true }
    private var dir: File? = null

    private val _version = MutableStateFlow(0)

    /** Bumps whenever new pictures have been saved, so lists showing artists can rebuild. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private val client by lazy {
        Http.client.newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    /** Tells lists showing artists or playlists that a picture changed. */
    fun notifyChanged() {
        _version.value++
    }

    private fun folder(context: Context): File =
        File(context.applicationContext.filesDir, FOLDER).apply { mkdirs() }.also { dir = it }

    private fun String.fileKey(): String =
        MessageDigest.getInstance("SHA-1").digest(trim().lowercase(Locale.ROOT).toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** The saved picture's `file://` URI for [name], or null if there is none (yet). */
    fun photoUri(name: String): String? {
        val file = File(dir ?: return null, name.fileKey() + ".jpg")
        return if (file.isFile && file.length() > 0) file.toURI().toString() else null
    }

    /** Makes [photoUri] answer for pictures already saved by an earlier run. */
    fun init(context: Context) {
        folder(context)
    }

    /**
     * Fetches and saves a picture for each of [names] that has neither a
     * picture nor a recent miss. Returns how many were saved. Never throws.
     */
    suspend fun fetchMissing(context: Context, names: Collection<String>): Int {
        val root = folder(context)
        val now = System.currentTimeMillis()
        val todo = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct().filter { name ->
            val key = name.fileKey()
            val photo = File(root, "$key.jpg")
            val miss = File(root, "$key.nf")
            // An artist tied to one YouTube channel has their own picture; one saved
            // before that (a namesake's, from the search) is replaced once.
            if (ArtistLinks.handleFor(name) != null && !File(root, "$key.link").isFile) return@filter true
            !(photo.isFile && photo.length() > 0) && !(miss.isFile && now - miss.lastModified() < MISS_TTL_MS)
        }
        if (todo.isEmpty()) return 0
        val gate = Semaphore(PARALLEL)
        var pending = todo
        var saved = 0
        // Failures that were the network's or Deezer's rate limit — not an answer — go round again.
        repeat(ROUNDS) { round ->
            if (pending.isEmpty()) return saved
            if (round > 0) delay(RETRY_DELAY_MS)
            val results = coroutineScope {
                pending.map { name ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            val key = name.fileKey()
                            val outcome = runCatching { download(name, File(root, "$key.jpg")) }
                                .onFailure { Log.d(TAG, "fetch failed for $name: $it") }
                                .getOrNull()
                            when (outcome) {
                                true -> _version.value++
                                false -> File(root, "$key.nf").writeText(name)
                                null -> Unit
                            }
                            delay(PAUSE_MS)
                            name to outcome
                        }
                    }
                }.awaitAll()
            }
            saved += results.count { it.second == true }
            pending = results.filter { it.second == null }.map { it.first }
        }
        return saved
    }

    /** true = saved, false = no picture to be had, throws on a network error. */
    private suspend fun download(name: String, target: File): Boolean {
        ArtistLinks.handleFor(name)?.let { handle ->
            val avatar = ArtistLinks.avatarUrl(handle) ?: throw java.io.IOException("no channel picture for $name")
            val tmp = File(target.parentFile, target.name + ".tmp")
            client.newCall(Request.Builder().url(avatar).build()).execute().use { response ->
                if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
                val source = response.body ?: return false
                tmp.outputStream().use { out -> source.byteStream().copyTo(out) }
            }
            if (tmp.length() == 0L || !tmp.renameTo(target)) {
                tmp.delete()
                return false
            }
            File(target.parentFile, target.name.removeSuffix(".jpg") + ".link").writeText(name)
            return true
        }
        val wanted = name.matchKey()
        val hits = SpotifyImages.artists(name)
        // Spotify answers a lookup it couldn't make (token, network) with no hits at all.
        if (hits.isEmpty()) throw java.io.IOException("Spotify: no answer for $name")
        val url = hits.firstOrNull { it.first.matchKey() == wanted }?.second ?: return false
        val tmp = File(target.parentFile, target.name + ".tmp")
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
            val source = response.body ?: return false
            if (source.contentLength() > MAX_BYTES) return false
            tmp.outputStream().use { out -> source.byteStream().copyTo(out) }
        }
        if (tmp.length() == 0L || !tmp.renameTo(target)) {
            tmp.delete()
            return false
        }
        return true
    }

    private fun String.matchKey(): String =
        lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}
