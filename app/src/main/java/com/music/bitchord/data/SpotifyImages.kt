package com.music.bitchord.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Artist pictures and album covers from Spotify, with no login: an anonymous
 * web-player token (TOTP-signed) and the web player's `searchDesktop` query.
 *
 * Ported from FoamPlayer's `spotify` module (https://github.com/RemiSchirra/FoamPlayer,
 * GPL-3.0) — SpotifyAuth, SpotifyArtistImageResolver and SpotifyAlbumArtResolver.
 */
object SpotifyImages {
    private const val TOKEN_URL = "https://open.spotify.com/api/token"
    private const val SERVER_TIME_URL = "https://open.spotify.com/api/server-time"
    private const val NUANCE_URL =
        "https://gist.githubusercontent.com/sonic-liberation/22ed9c6ba463899e933427f7de1f0eef/raw/nuances.json"
    private const val PARTNER_URL = "https://api-partner.spotify.com/pathfinder/v1/query"
    private const val SEARCH_HASH = "4801118d4a100f756e833d33984436a3899cff359c532f8fd3aaf174b60b3b49"
    private const val NUANCE_TTL_MS = 5L * 60 * 1000
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy {
        Http.client.newBuilder().callTimeout(14, TimeUnit.SECONDS).connectTimeout(8, TimeUnit.SECONDS).build()
    }
    private val tokenMutex = Mutex()
    private var token: String? = null
    private var tokenExpires = 0L
    private var nuance: Triple<String, Int, Long>? = null

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "en")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return client.newCall(req).execute().use {
            if (!it.isSuccessful) throw java.io.IOException("HTTP ${it.code}")
            it.body?.string().orEmpty()
        }
    }

    private fun currentNuance(): Triple<String, Int, Long>? {
        nuance?.let { if (System.currentTimeMillis() - it.third < NUANCE_TTL_MS) return it }
        val parsed = runCatching {
            json.parseToJsonElement(get(NUANCE_URL)).jsonArray.mapNotNull { e ->
                val o = e.jsonObject
                val s = o["s"]?.jsonPrimitive_content()?.uppercase() ?: return@mapNotNull null
                val v = (o["v"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                if (v > 0 && Regex("^[A-Z2-7]+=*$").matches(s)) Triple(s, v, System.currentTimeMillis()) else null
            }.maxByOrNull { it.second }
        }.getOrNull()
        if (parsed != null) nuance = parsed
        return nuance
    }

    private fun JsonElement.jsonPrimitive_content(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun totp(base32: String, serverSec: Long): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val key = ArrayList<Byte>()
        var buffer = 0
        var bits = 0
        for (c in base32.uppercase().replace("=", "")) {
            val v = alphabet.indexOf(c)
            if (v < 0) continue
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                key += ((buffer shr bits) and 0xFF).toByte()
            }
        }
        var step = serverSec / 30
        val msg = ByteArray(8)
        for (i in 7 downTo 0) {
            msg[i] = (step and 0xFF).toByte()
            step = step shr 8
        }
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA1")) }
        val h = mac.doFinal(msg)
        val o = h[h.size - 1].toInt() and 0x0F
        val code = ((h[o].toInt() and 0x7F) shl 24) or ((h[o + 1].toInt() and 0xFF) shl 16) or
            ((h[o + 2].toInt() and 0xFF) shl 8) or (h[o + 3].toInt() and 0xFF)
        return (code % 1_000_000).toString().padStart(6, '0')
    }

    private suspend fun accessToken(): String? = tokenMutex.withLock {
        if (token != null && System.currentTimeMillis() < tokenExpires) return@withLock token
        runCatching {
            val n = currentNuance() ?: return@withLock token
            val serverSec = json.parseToJsonElement(get(SERVER_TIME_URL)).jsonObject["serverTime"]
                ?.jsonPrimitive_content()?.toLongOrNull() ?: return@withLock token
            val code = totp(n.first, serverSec)
            val body = get("$TOKEN_URL?reason=transport&productType=web-player&totp=$code&totpServer=$code&totpVer=${n.second}")
            val obj = json.parseToJsonElement(body).jsonObject
            val t = obj["accessToken"]?.jsonPrimitive_content()
            if (!t.isNullOrBlank()) {
                token = t
                val expiresIn = (obj["expiresIn"] as? JsonPrimitive)?.intOrNull ?: 3600
                tokenExpires = System.currentTimeMillis() + expiresIn * 1000L - 60_000L
            }
        }
        token
    }

    /** Whether Spotify's anonymous token could be had at all — false when offline or blocked. */
    suspend fun reachable(): Boolean = withContext(Dispatchers.IO) { accessToken() != null }

    private fun searchUrl(query: String): String {
        val variables = buildJsonObject {
            put("searchTerm", query)
            put("offset", 0)
            put("limit", 10)
            put("numberOfTopResults", 10)
            put("includeAudiobooks", false)
            put("includeArtistHasConcertsField", false)
            put("includePreReleases", false)
            put("includeLocalConcertsField", false)
            put("includeAuthors", false)
        }.toString()
        val extensions = buildJsonObject {
            putJsonObject("persistedQuery") {
                put("version", 1)
                put("sha256Hash", SEARCH_HASH)
            }
        }.toString()
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        return "$PARTNER_URL?operationName=searchDesktop&variables=${enc(variables)}&extensions=${enc(extensions)}"
    }

    private fun JsonArray.widest(): String? = mapNotNull { it as? JsonObject }
        .mapNotNull { s ->
            val url = s["url"]?.jsonPrimitive_content()
            val w = (s["width"] as? JsonPrimitive)?.intOrNull ?: 0
            if (url != null) url to w else null
        }
        .maxByOrNull { it.second }?.first

    private suspend fun search(query: String): JsonObject? = withContext(Dispatchers.IO) {
        val t = accessToken() ?: return@withContext null
        runCatching {
            val root = json.parseToJsonElement(get(searchUrl(query), mapOf("Authorization" to "Bearer $t"))).jsonObject
            (root["data"] as? JsonObject)?.get("searchV2") as? JsonObject
        }.getOrNull()
    }

    /** Spotify's artist name and picture URL for each artist hit of [query], best match first. */
    suspend fun artists(query: String): List<Pair<String, String>> {
        val items = (search(query)?.get("artists") as? JsonObject)?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { entry ->
            val data = (entry as? JsonObject)?.get("data") as? JsonObject ?: return@mapNotNull null
            val name = (data["profile"] as? JsonObject)?.get("name")?.jsonPrimitive_content().orEmpty()
            val visuals = data["visuals"] as? JsonObject ?: return@mapNotNull null
            val url = ((visuals["avatarImage"] as? JsonObject)?.get("sources") as? JsonArray)?.widest()
                ?: ((visuals["headerImage"] as? JsonObject)?.get("sources") as? JsonArray)?.widest()
            url?.let { name to it }
        }
    }

    /** Album covers of the tracks [query] finds, without repeats. */
    suspend fun covers(query: String): List<String> {
        val items = (search(query)?.get("tracksV2") as? JsonObject)?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { entry ->
            val track = ((entry as? JsonObject)?.get("item") as? JsonObject)?.get("data") as? JsonObject
            ((track?.get("albumOfTrack") as? JsonObject)?.get("coverArt") as? JsonObject)
                ?.get("sources")?.let { it as? JsonArray }?.widest()
        }.distinct()
    }

    /**
     * The album cover of the track that matches [artist] and [title] on Spotify, as the widest
     * picture there is — or null when no result is that track.
     */
    /** What the last [trackCover] saw, for a message when it finds nothing. */
    @Volatile var lastDiag: String = ""

    suspend fun trackCover(artist: String, title: String): String? {
        val result = search("$artist $title".trim())
        if (result == null) { lastDiag = "no search answer"; return null }
        val items = (result["tracksV2"] as? JsonObject)?.get("items") as? JsonArray
        if (items == null) { lastDiag = "no tracks section: " + result.keys.take(6).joinToString(); return null }
        fun key(v: String) = v.lowercase().substringBefore('(').substringBefore(" - ").filter { it.isLetterOrDigit() }
        val wantedTitle = key(title)
        val wantedArtist = key(artist.split(';', ',', '&').firstOrNull().orEmpty())
        fun cover(data: JsonObject) = ((data["albumOfTrack"] as? JsonObject)?.get("coverArt") as? JsonObject)
            ?.get("sources")?.let { it as? JsonArray }?.widest()
        val dataOf = items.mapNotNull { ((it as? JsonObject)?.get("item") as? JsonObject)?.get("data") as? JsonObject }
        lastDiag = items.size.toString() + " tracks, " + dataOf.size + " readable, first: " + dataOf.firstOrNull()?.get("name")?.jsonPrimitive_content()
        // If Spotify's answer doesn't name its tracks at all, the top hit is the best there is.
        if (dataOf.isNotEmpty() && dataOf.all { it["name"] == null }) return dataOf.firstNotNullOfOrNull(::cover)
        for (data in dataOf) {
            val name = key(data["name"]?.jsonPrimitive_content().orEmpty())
            val by = ((data["artists"] as? JsonObject)?.get("items") as? JsonArray).orEmpty()
                .mapNotNull { ((it as? JsonObject)?.get("profile") as? JsonObject)?.get("name")?.jsonPrimitive_content() }
                .map(::key)
            val titleOk = name.isNotEmpty() && (name == wantedTitle || name in wantedTitle || wantedTitle in name)
            val artistOk = wantedArtist.isEmpty() || by.any { it == wantedArtist || it in wantedArtist || wantedArtist in it }
            if (!titleOk || !artistOk) continue
            ((data["albumOfTrack"] as? JsonObject)?.get("coverArt") as? JsonObject)
                ?.get("sources")?.let { it as? JsonArray }?.widest()?.let { return it }
        }
        return null
    }
}
