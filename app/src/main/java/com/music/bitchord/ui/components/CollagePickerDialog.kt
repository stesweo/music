package com.music.bitchord.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.bitchord.data.PlaylistCollage
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow

/** A playlist whose cover collage is being chosen, with the songs to choose the sleeves from. */
data class CollageRequest(val browseId: String, val title: String, val songs: List<Song>)

object CollagePicker {
    val request = MutableStateFlow<CollageRequest?>(null)

    fun open(browseId: String, title: String, songs: List<Song>) {
        request.value = CollageRequest(browseId, title, songs)
    }
}

/** Pick up to four of the playlist's album arts; they become its cover as a square, as in Spotify. */
@Composable
fun CollagePickerHost() {
    val req by CollagePicker.request.collectAsState()
    req?.let { CollagePickerDialog(it) { CollagePicker.request.value = null } }
}

@Composable
private fun CollagePickerDialog(request: CollageRequest, onDismiss: () -> Unit) {
    val arts = remember(request) {
        request.songs.mapNotNull { it.thumbnailUrl?.takeIf(String::isNotBlank) }.distinct()
    }
    val chosen = remember(request) { mutableStateListOf<String>().apply { addAll(PlaylistCollage.picked(request.browseId)) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("choose cover art") },
        text = {
            Column {
                Text(
                    text = "pick up to four album arts from this playlist for its cover.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                if (arts.isEmpty()) {
                    Text("no album art in this playlist yet.")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 380.dp),
                    ) {
                        items(arts) { url ->
                            val index = chosen.indexOf(url)
                            Box(
                                Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (index >= 0) chosen.remove(url) else if (chosen.size < 4) chosen.add(url)
                                    },
                            ) {
                                AsyncImage(
                                    model = url.artworkAt(300) ?: url,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                )
                                if (index >= 0) {
                                    Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)))
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${index + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = chosen.isNotEmpty(),
                onClick = {
                    PlaylistCollage.setPicks(request.browseId, chosen.toList())
                    onDismiss()
                },
            ) { Text("done") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    PlaylistCollage.setPicks(request.browseId, emptyList())
                    onDismiss()
                }) { Text("reset") }
                TextButton(onClick = onDismiss) { Text("cancel") }
            }
        },
    )
}
