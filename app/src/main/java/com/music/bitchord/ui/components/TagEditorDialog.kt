package com.music.bitchord.ui.components

import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.music.bitchord.data.CoverSearch
import com.music.bitchord.data.SongTags
import com.music.bitchord.data.TagEditor
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.launch

/**
 * Edits the tags stored inside a local song's file — title, artists, album,
 * year, genre, track number — and its cover, which can be fetched from
 * Spotify. The change is written into the file, so it shows in every app.
 */
@Composable
internal fun TagEditorDialog(song: Song, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uri = remember(song.localUri) { song.localUri?.let(Uri::parse) }
    var tags by remember(song.videoId) { mutableStateOf<SongTags?>(null) }
    var saving by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<String>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(-1) }
    var pendingSave by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    androidx.compose.runtime.LaunchedEffect(song.videoId) {
        tags = TagEditor.read(context, song) ?: SongTags(song.title, song.artist, song.albumName.orEmpty())
    }

    fun doWrite() {
        val t = tags ?: return
        saving = true
        scope.launch {
            val bytes = candidates.getOrNull(picked)?.let { TagEditor.download(it) }
            val problem = TagEditor.write(context, song, t, bytes)
            saving = false
            if (problem == null) {
                Toast.makeText(context, "saved to the file. pull down on the library to refresh it.", Toast.LENGTH_LONG).show()
                onDismiss()
            } else {
                error = problem
            }
        }
    }

    val writeRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && pendingSave) doWrite()
        else if (pendingSave) Toast.makeText(context, "allow changing the file to save tags", Toast.LENGTH_SHORT).show()
        pendingSave = false
    }

    fun save() {
        val target = uri ?: return
        val hasAccess = context.checkUriPermission(
            target, android.os.Process.myPid(), android.os.Process.myUid(),
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasAccess || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            doWrite()
        } else {
            val sender = MediaStore.createWriteRequest(context.contentResolver, listOf(target)).intentSender
            pendingSave = true
            writeRequest.launch(IntentSenderRequest.Builder(sender).build())
        }
    }

    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val onSurface = MaterialTheme.colorScheme.onSurface
        Column(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth()
                .clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surface)
                .padding(vertical = 20.dp),
        ) {
            Text(
                "edit tags", color = onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            val t = tags
            if (t == null) {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    Text("reading the file…", color = onSurface.copy(alpha = 0.6f))
                }
            } else {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Cover: what it is now, and what Spotify offers.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = candidates.getOrNull(picked) ?: song.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(84.dp).clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("cover", color = onSurface, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable(enabled = !searching) {
                                        searching = true
                                        scope.launch {
                                            val q = listOf(t.artist, t.album.ifBlank { t.title }).joinToString(" ")
                                            candidates = CoverSearch.search(q, artist = false)
                                            picked = if (candidates.isEmpty()) -1 else 0
                                            searching = false
                                            if (candidates.isEmpty()) {
                                                Toast.makeText(context, "no cover found on spotify", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                            ) { Text(if (searching) "searching…" else "find on spotify", color = onSurface, fontSize = 14.sp) }
                        }
                    }
                    if (candidates.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(candidates) { i, url ->
                                AsyncImage(
                                    model = url, contentDescription = null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp))
                                        .border(
                                            if (i == picked) 2.dp else 0.dp,
                                            MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp),
                                        )
                                        .clickable { picked = i },
                                )
                            }
                        }
                    }
                    Field("title", t.title) { tags = t.copy(title = it) }
                    Field("artists", t.artist) { tags = t.copy(artist = it) }
                    Field("album", t.album) { tags = t.copy(album = it) }
                    Field("album artist", t.albumArtist) { tags = t.copy(albumArtist = it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) { Field("year", t.year) { tags = t.copy(year = it) } }
                        Box(Modifier.weight(1f)) { Field("track", t.track) { tags = t.copy(track = it) } }
                    }
                    Field("genre", t.genre) { tags = t.copy(genre = it) }
                }
            }
            error?.let {
                Text(
                    it, color = MaterialTheme.colorScheme.error, fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                        .heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                )
            }
            Spacer(Modifier.height(14.dp))
            AlertRule()
            AlertAction(label = if (saving) "saving…" else "save", emphasised = true, onClick = { if (!saving && tags != null) save() })
            AlertRule()
            AlertAction(label = "cancel", emphasised = false, onClick = { if (!saving) onDismiss() })
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { androidx.compose.material3.Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
    )
}
