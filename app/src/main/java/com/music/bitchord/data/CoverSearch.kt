package com.music.bitchord.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Finds candidate cover pictures online (iTunes and Deezer) so one can be picked inside the app. */
object CoverSearch {
    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy {
        Http.client.newBuilder().callTimeout(12, TimeUnit.SECONDS).connectTimeout(6, TimeUnit.SECONDS).build()
    }

    private fun get(url: String): String? = runCatching {
        client.newCall(Request.Builder().url(url).build()).execute()
            .use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    /** Picture URLs for [query]; artists first draw on Deezer's artist photos. Never throws. */
    suspend fun search(query: String, artist: Boolean): List<String> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        if (q.isEmpty()) return@withContext emptyList()
        val out = LinkedHashSet<String>()
        fun deezer(kind: String, vararg fields: String) {
            val body = get("https://api.deezer.com/search/$kind?q=$q&limit=15") ?: return
            runCatching {
                json.parseToJsonElement(body).jsonObject["data"]?.jsonArray.orEmpty().forEach { row ->
                    val o = row.jsonObject
                    val url = fields.firstNotNullOfOrNull { o[it]?.jsonPrimitive?.contentOrNull?.takeIf { u -> u.isNotBlank() } }
                    if (url != null && "/artist//" !in url) out += url
                }
            }
        }
        fun itunes() {
            val body = get("https://itunes.apple.com/search?media=music&entity=album&limit=20&term=$q") ?: return
            runCatching {
                json.parseToJsonElement(body).jsonObject["results"]?.jsonArray.orEmpty().forEach { row ->
                    row.jsonObject["artworkUrl100"]?.jsonPrimitive?.contentOrNull
                        ?.let { out += it.replace("100x100bb", "600x600bb") }
                }
            }
        }
        if (artist) {
            deezer("artist", "picture_xl", "picture_big")
            itunes()
        } else {
            deezer("album", "cover_xl", "cover_big")
            deezer("playlist", "picture_xl", "picture_big")
            itunes()
        }
        out.toList()
    }

    /** Downloads [url] and saves it as the cover for [key]. */
    suspend fun apply(context: Context, key: String, url: String): Boolean = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "cover_pick.tmp")
        runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext false
                tmp.outputStream().use { o -> r.body?.byteStream()?.copyTo(o) }
            }
            CoverOverrides.set(context, key, Uri.fromFile(tmp))
        }.getOrDefault(false).also { tmp.delete() }
    }
}
