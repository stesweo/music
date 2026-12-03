package com.music.bitchord.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import com.music.bitchord.ui.icons.BitChordIcons
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * What stands in for a cover that isn't there: a device folder, a playlist
 * with nothing on it yet, an album whose files carry no picture.
 *
 * Apple Music's answer rather than a flat hole the size of a sleeve — a soft
 * diagonal gradient off the surface colour with a glyph for what the thing is.
 * Callers draw it behind the image, so a cover that loads late simply covers
 * it and nothing changes size.
 */
@Composable
fun CoverPlaceholder(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    /** The surface the gradient is cut from — a release page passes its palette's. */
    base: Color = MaterialTheme.colorScheme.surfaceVariant,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    /** The glyph's share of the tile. */
    iconFraction: Float = 0.36f,
) {
    // A plain "this is music" tile wears the launcher icon: the silver note on
    // the same dark gradient. Folders, artists and the heart keep their own glyphs.
    if (icon == Icons.Rounded.MusicNote || icon == BitChordIcons.MusicNote ||
        icon == Icons.Rounded.Album || icon == Icons.AutoMirrored.Rounded.QueueMusic
    ) {
        Box(
            modifier = modifier.background(
                Brush.linearGradient(listOf(Color(0xFF0E1719), Color(0xFF050608))),
            ),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                painter = org.jetbrains.compose.resources.painterResource(
                    com.music.bitchord.sharedui.resources.Res.drawable.app_icon_silver,
                ),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(0.62f),
            )
        }
        return
    }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(listOf(lerp(base, tint, 0.16f), base)),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint.copy(alpha = 0.6f),
            modifier = Modifier.fillMaxSize(iconFraction),
        )
    }
}
