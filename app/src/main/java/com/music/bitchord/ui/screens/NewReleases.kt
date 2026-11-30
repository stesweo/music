package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.NewRelease
import com.music.bitchord.data.model.UiState
import com.music.bitchord.ui.components.PAGE_GUTTER

/**
 * Explore's music discovery: the newest releases by the artists on this device,
 * one row each, down the page.
 */
internal fun LazyListScope.newReleaseItems(
    state: UiState<List<NewRelease>>,
    onClick: (NewRelease) -> Unit,
) {
    item(key = "new-releases-header") {
        Column(Modifier.padding(horizontal = PAGE_GUTTER, vertical = 10.dp)) {
            Text(
                text = "New from your artists",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Latest releases by the artists on this device",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    when (state) {
        is UiState.Loading -> item(key = "new-releases-loading") {
            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        is UiState.Error -> item(key = "new-releases-error") {
            Text(
                text = state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = PAGE_GUTTER, vertical = 12.dp),
            )
        }
        is UiState.Success -> items(state.data.size, key = { "release-" + state.data[it].browseId }) { index ->
            val release = state.data[index]
            Box(Modifier.padding(horizontal = PAGE_GUTTER)) {
                com.music.bitchord.ui.screens.CompactTrackRow(
                    title = release.title,
                    subtitle = release.artist + " · " + release.kind,
                    thumbnailUrl = release.thumbnailUrl,
                    onClick = { onClick(release) },
                    onLongPress = null,
                )
            }
        }
    }
}
