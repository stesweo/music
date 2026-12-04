package com.music.bitchord.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Device artists that must open one particular YouTube channel, whatever the
 * name search would find first (several artists share a name). The channel is
 * looked up from its handle once and remembered.
 */
object ArtistLinks {
    /** Lower-case artist name -> YouTube handle. */
    private val handles = mapOf("karun" to "beingkarun")

    private var prefs: android.content.SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("bitchord_artist_links", Context.MODE_PRIVATE)
    }

    fun handleFor(name: String): String? = handles[name.trim().lowercase()]

    /** The channel id (UC…) behind [handle], or null when it can't be found right now. */
    suspend fun channelId(handle: String): String? = withContext(Dispatchers.IO) {
        prefs?.getString(handle, null)?.let { return@withContext it }
        runCatching {
            val request = Request.Builder()
                .url("https://www.youtube.com/@$handle")
                .header("Cookie", "CONSENT=YES+1; SOCS=CAI")
                .header("Accept-Language", "en")
                .build()
            val html = Http.client.newCall(request).execute().use { if (it.isSuccessful) it.body?.string() else null }
                ?: return@runCatching null
            val id = Regex("\"(?:externalId|channelId|browseId)\":\"(UC[0-9A-Za-z_-]{22})\"").find(html)?.groupValues?.get(1)
                ?: Regex("channel/(UC[0-9A-Za-z_-]{22})").find(html)?.groupValues?.get(1)
            id?.also { prefs?.edit()?.putString(handle, it)?.apply() }
        }.getOrNull()
    }

    /** The channel's own picture, from its page, or null when it can't be read right now. */
    suspend fun avatarUrl(handle: String): String? = withContext(Dispatchers.IO) {
        prefs?.getString("$handle.avatar", null)?.let { return@withContext it }
        runCatching {
            val request = Request.Builder()
                .url("https://www.youtube.com/@$handle")
                .header("Cookie", "CONSENT=YES+1; SOCS=CAI")
                .header("Accept-Language", "en")
                .build()
            val html = Http.client.newCall(request).execute().use { if (it.isSuccessful) it.body?.string() else null }
                ?: return@runCatching null
            val raw = Regex("<meta property=\"og:image\" content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
                ?: return@runCatching null
            // Ask for a larger rendition than the page's small one.
            val url = raw.replace(Regex("=s\\d+[^/]*$"), "=s800")
            url.also { prefs?.edit()?.putString("$handle.avatar", it)?.apply() }
        }.getOrNull()
    }
}
