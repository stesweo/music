package com.music.bitchord.data.model

import java.util.concurrent.ConcurrentHashMap

actual object ContentNames {
    private val names: MutableSet<String> = ConcurrentHashMap.newKeySet()

    actual fun note(value: String?) {
        val v = value?.trim() ?: return
        // Only a name with a capital in it needs remembering.
        if (v.length > 1 && v != v.lowercase()) names.add(v)
    }

    actual fun has(value: String): Boolean = names.contains(value.trim())
}
