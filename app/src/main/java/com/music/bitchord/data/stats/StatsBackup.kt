package com.music.bitchord.data.stats

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * A copy of the listening stats in the `Music` folder, so they survive uninstalling
 * the app, like the liked songs backup beside it. Written a couple of minutes after
 * the stats change; read back on start when this install has none of its own.
 */
object StatsBackup {
    private const val MARK = "#BITCHORD-STATS:"
    private const val FILE_NAME = "hertz_listening_stats.m3u"
    private const val SPACED_FILE_NAME = "hertz listening stats.m3u"
    private const val OLD_FILE_NAME = "bitchord_listening_stats.m3u"
    private const val WAIT_MS = 120_000L

    private var appContext: Context? = null
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(StoredBucket.serializer())

    fun init(context: Context) {
        appContext = context.applicationContext
        io.launch { runCatching { restoreIfEmpty(context.applicationContext) } }
    }

    /** Asks for a fresh copy soon; calls made while one is already waiting share it. */
    fun schedule() {
        if (appContext == null || pending?.isActive == true) return
        pending = io.launch {
            delay(WAIT_MS)
            runCatching { save() }
        }
    }

    private suspend fun save() {
        val context = appContext ?: return
        val buckets = ListeningStats.exportAll().filter { it.tracks.isNotEmpty() }
        if (buckets.isEmpty()) return
        val body = "#EXTM3U\n$MARK${json.encodeToString(serializer, buckets)}\n"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val target = find(context) ?: context.contentResolver.insert(
                MediaStore.Files.getContentUri("external"),
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-mpegurl")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/")
                },
            ) ?: return
            context.contentResolver.openOutputStream(target, "wt")?.use { it.write(body.toByteArray()) }
        } else {
            musicFolder.mkdirs()
            File(musicFolder, FILE_NAME).writeText(body)
        }
    }

    /** Tries again once storage access may have been granted since start. */
    fun retryRestore() {
        val context = appContext ?: return
        io.launch { runCatching { restoreIfEmpty(context, 0L) } }
    }

    private suspend fun restoreIfEmpty(context: Context, wait: Long = 3_000) {
        // Give the stats a moment to open their own month first.
        delay(wait)
        val own = ListeningStats.exportAll()
        if (own.any { it.tracks.isNotEmpty() }) return
        val text = read(context) ?: return
        val line = text.lineSequence().firstOrNull { it.startsWith(MARK) } ?: return
        val buckets = runCatching { json.decodeFromString(serializer, line.removePrefix(MARK)) }.getOrNull()
            ?.filter { it.tracks.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() } ?: return
        ListeningStats.importAll(buckets)
    }

    private val musicFolder: File
        get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)

    private fun find(context: Context, name: String = FILE_NAME): android.net.Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val collection = MediaStore.Files.getContentUri("external")
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
            arrayOf(name, "Music/"),
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        )?.use { c -> if (c.moveToFirst()) return ContentUris.withAppendedId(collection, c.getLong(0)) }
        return null
    }

    private fun read(context: Context): String? =
        readNamed(context, FILE_NAME) ?: readNamed(context, SPACED_FILE_NAME) ?: readNamed(context, OLD_FILE_NAME)

    private fun readNamed(context: Context, name: String): String? {
        val viaStore = runCatching {
            val uri = find(context, name) ?: return@runCatching null
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        }.getOrNull()
        return viaStore ?: File(musicFolder, name).takeIf { it.isFile && it.canRead() }?.readText()
    }
}
