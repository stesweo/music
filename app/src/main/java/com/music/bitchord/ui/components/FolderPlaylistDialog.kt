package com.music.bitchord.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import com.music.bitchord.ui.components.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.R
import com.music.bitchord.data.LocalGroups
import com.music.bitchord.data.model.Song

/**
 * Pick device folders and turn each one into a playlist of the music inside it.
 *
 * [songs] is everything the device scan found; the folders offered are the
 * directories those files sit in (see [LocalGroups.directoryChoices]). "Include
 * subfolders" makes a folder take its whole tree instead of only the files
 * directly in it. What happens to the picked folders is the caller's: this only
 * reports them through [onCreate].
 */
@Composable
fun FolderPlaylistDialog(
    songs: List<Song>,
    onDismiss: () -> Unit,
    onCreate: (List<LocalGroups.DirectoryChoice>) -> Unit,
) {
    var includeSubfolders by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val choices = remember(songs, includeSubfolders) {
        LocalGroups.directoryChoices(songs, includeSubfolders)
    }
    val resources = LocalContext.current.resources

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.folder_playlist_title)) },
        text = {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { includeSubfolders = !includeSubfolders }
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = includeSubfolders, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.folder_playlist_subfolders),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                if (choices.isEmpty()) {
                    Text(
                        text = stringResource(R.string.folder_playlist_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(choices, key = { it.path }) { choice ->
                            val checked = choice.path in selected
                            val count = resources.getQuantityString(
                                R.plurals.song_count_plural,
                                choice.songs.size,
                                choice.songs.size,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected = if (checked) selected - choice.path else selected + choice.path
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = checked, onCheckedChange = null)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = choice.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (choice.subtitle.isBlank()) count else "${choice.subtitle} · $count",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(choices.filter { it.path in selected }) },
                enabled = choices.any { it.path in selected },
            ) {
                Text(stringResource(R.string.folder_playlist_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
