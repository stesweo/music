package com.music.bitchord.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.music.bitchord.data.CoverOverrides
import com.music.bitchord.data.CoverSearch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the cover picker is currently asked to choose a picture for. */
data class CoverRequest(val key: String, val title: String, val artist: Boolean)

object CoverPicker {
    val request = MutableStateFlow<CoverRequest?>(null)
    var galleryKey: String? = null

    fun open(key: String, title: String) {
        request.value = CoverRequest(key, title, key.startsWith("artist:"))
    }
}

/** The cover search dialog and the gallery picker, kept out of the (enormous) app composable. */
@Composable
fun CoverPickerHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val req by CoverPicker.request.collectAsState()
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked ->
        val key = CoverPicker.galleryKey
        CoverPicker.galleryKey = null
        if (key != null && picked != null && !CoverOverrides.set(context, key, picked)) {
            Toast.makeText(context, "Couldn't use that picture", Toast.LENGTH_SHORT).show()
        }
    }
    // A playlist's cover comes from this device's pictures only: straight to the gallery.
    LaunchedEffect(req) {
        val r = req
        if (r != null && !r.artist) {
            CoverPicker.request.value = null
            CoverPicker.galleryKey = r.key
            gallery.launch("image/*")
        }
    }
    req?.takeIf { it.artist }?.let { r ->
        CoverSearchDialog(
            initialQuery = r.title,
            artist = r.artist,
            onPick = { url ->
                CoverPicker.request.value = null
                scope.launch {
                    if (!CoverSearch.apply(context, r.key, url)) {
                        Toast.makeText(context, "Couldn't use that picture", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onPickFromGallery = {
                CoverPicker.request.value = null
                CoverPicker.galleryKey = r.key
                gallery.launch("image/*")
            },
            onDismiss = { CoverPicker.request.value = null },
        )
    }
}
