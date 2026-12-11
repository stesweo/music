package com.music.bitchord.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.ContentNames
import java.time.LocalTime

/** The home page's greeting: the time of day, and a first name when one is known. */
@Composable
fun greeting(accountName: String?): String = remember(accountName) {
    val hour = LocalTime.now().hour
    val part = when {
        hour < 5 -> "good night"
        hour < 12 -> "good morning"
        hour < 17 -> "good afternoon"
        else -> "good evening"
    }
    // A nickname chosen earlier in Listen Together, else the account's first name.
    val name = ListenTogether.nickname().trim().takeIf { it.isNotEmpty() }
        ?: accountName?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotBlank() }
    if (name == null) {
        part
    } else {
        // Kept as typed, not lower-cased with the rest of the line.
        ContentNames.note(name)
        "$part, $name"
    }
}
