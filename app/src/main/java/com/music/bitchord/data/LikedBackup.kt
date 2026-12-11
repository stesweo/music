package com.music.bitchord.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.ContentValues
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * A copy of the liked songs and device playlists in a folder the user picked,
 * outside the app's own storage — so it survives uninstalling the app. Pick the
 * same folder again after a reinstall and the lists come back.
 */
object LikedBackup {
    private const val PREFS = "hertz_liked_backup"
    private const val MARK = "#HERTZ-LIKED:"
    private const val KEY_FOLDER = "folder"
    private const val FILE_NAME = "hertz_liked_songs.m3u"
    private const val MIME = "application/json"

    private var appContext: Context? = null
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _folder = MutableStateFlow("")

    /** The chosen folder's tree URI, or empty when no backup folder was chosen. */
    val folder: StateFlow<String> = _folder.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        _folder.value = prefs()?.getString(KEY_FOLDER, "").orEmpty()
        restore()
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Remembers [tree] (with a lasting grant to write to it), writes a backup, or restores from it. */
    fun choose(context: Context, tree: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        appContext = context.applicationContext
        prefs()?.edit()?.putString(KEY_FOLDER, tree.toString())?.apply()
        _folder.value = tree.toString()
        io.launch {
            // A fresh install brings the old lists back; otherwise this folder gets today's.
            if (!restoreNow()) write(OfflinePlaylists.exportJson())
        }
    }

    fun clear() {
        prefs()?.edit()?.remove(KEY_FOLDER)?.apply()
        _folder.value = ""
    }

    fun restore() {
        io.launch { restoreNow() }
    }

    private fun restoreNow(): Boolean {
        val context = appContext ?: return false
        if (OfflinePlaylists.playlists.value.any { it.songs.isNotEmpty() }) return true
        val fromFolder = runCatching {
            val tree = _folder.value.takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: return@runCatching false
            val file = find(context, tree) ?: return@runCatching false
            val text = context.contentResolver.openInputStream(file)?.use { it.readBytes().decodeToString() }
                ?: return@runCatching false
            OfflinePlaylists.restoreFrom(text)
        }.getOrDefault(false)
        if (fromFolder) return true
        return runCatching { readMusic(context)?.let(OfflinePlaylists::restoreFrom) == true }.getOrDefault(false)
    }

    /**
     * The backup lives in the `Music` folder itself, no folder of its own, by
     * default. It is saved as an .m3u playlist file — the one kind of file
     * Android lets an app put in Music through MediaStore, and one that music
     * apps simply ignore — with the lists on a comment line.
     */
    private val musicFolder: java.io.File
        get() = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC)

    private fun wrap(json: String) = "#EXTM3U\n$MARK$json\n"

    private fun unwrap(text: String): String =
        text.lineSequence().firstOrNull { it.startsWith(MARK) }?.removePrefix(MARK) ?: text

    private fun findMusic(context: Context): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val collection = MediaStore.Files.getContentUri("external")
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
            arrayOf(FILE_NAME, "Music/"),
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        )?.use { c ->
            if (c.moveToFirst()) return android.content.ContentUris.withAppendedId(collection, c.getLong(0))
        }
        return null
    }

    private fun readMusic(context: Context): String? {
        val viaStore = runCatching {
            val uri = findMusic(context) ?: return@runCatching null
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        }.getOrNull()
        val text = viaStore ?: java.io.File(musicFolder, FILE_NAME).takeIf { it.isFile && it.canRead() }?.readText()
        return text?.let(::unwrap)
    }

    private fun writeMusic(context: Context, json: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val target = findMusic(context) ?: context.contentResolver.insert(
                MediaStore.Files.getContentUri("external"),
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-mpegurl")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/")
                },
            ) ?: return
            context.contentResolver.openOutputStream(target, "wt")?.use { it.write(wrap(json).toByteArray()) }
        } else {
            musicFolder.mkdirs()
            java.io.File(musicFolder, FILE_NAME).writeText(wrap(json))
        }
    }

    /** Called after every change to the lists; runs on the caller's background thread. */
    fun write(json: String) {
        val context = appContext ?: return
        runCatching { writeMusic(context, json) }
        runCatching {
            val tree = _folder.value.takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: return
            val target = find(context, tree) ?: run {
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                DocumentsContract.createDocument(context.contentResolver, parent, MIME, FILE_NAME) ?: return
            }
            context.contentResolver.openOutputStream(target, "wt")?.use { it.write(json.toByteArray()) }
        }
    }

    private fun find(context: Context, tree: Uri): Uri? {
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == FILE_NAME) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return null
    }
}
