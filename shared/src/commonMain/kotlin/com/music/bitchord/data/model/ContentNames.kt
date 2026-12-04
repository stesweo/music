package com.music.bitchord.data.model

/**
 * The names of songs, artists and albums the app has come across, so text
 * drawn in lower case can leave them as they were written.
 */
expect object ContentNames {
    fun note(value: String?)
    fun has(value: String): Boolean
}
