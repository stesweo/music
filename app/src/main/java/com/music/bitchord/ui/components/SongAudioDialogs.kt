package com.music.bitchord.ui.components

import android.graphics.Bitmap
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.AudioXray
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.OnlineMetadata
import com.music.bitchord.data.OnlineTrackMetadata
import com.music.bitchord.data.XrayReport
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.FineVolume
import java.util.Locale
import kotlin.math.roundToInt

/** The shared card every dialog below sits on. */
@Composable
private fun AudioDialogCard(title: String, song: Song?, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 420.dp)
                .clip(RoundedCornerShape(ALERT_CORNER))
                .background(MaterialTheme.colorScheme.surface),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.W600),
                    color = onSurface,
                    textAlign = TextAlign.Center,
                )
                if (song != null) {
                    Text(
                        text = song.title,
                        modifier = Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                        color = onSurface.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            AlertRule()
            Box(Modifier.fillMaxWidth().heightIn(max = 520.dp)) { content() }
            AlertRule()
            AlertAction(label = "Done", emphasised = true, onClick = onDismiss)
        }
    }
}

@Composable
private fun DataRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
        Text(
            value,
            modifier = Modifier.padding(start = 16.dp).weight(1f),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.W600),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
    )
}

@Composable
private fun Busy(text: String, progress: Float?) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (progress != null) "$text ${(progress * 100).roundToInt()}%" else text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
        )
    }
}

private class AnalysisState(val done: Boolean, val report: XrayReport?)

@Composable
private fun rememberXray(song: Song, progress: (Float) -> Unit): AnalysisState {
    val context = LocalContext.current
    var state by remember(song.localUri) { mutableStateOf(AnalysisState(false, null)) }
    LaunchedEffect(song.localUri) {
        val report = AudioXray.analyze(context, song, progress)
        state = AnalysisState(true, report)
    }
    return state
}

/** The X-ray: what is really inside the file. */
@Composable
internal fun SongXrayDialog(song: Song, onDismiss: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    val state = rememberXray(song) { progress = it }
    val report = state.report
    AudioDialogCard("X-ray", song, onDismiss) {
        when {
            !state.done -> Busy("Reading the file…", progress)
            report == null -> Busy("This is only available for songs stored on this device.", null)
            else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                report.verdict?.let {
                    Text(
                        it,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                SectionLabel("FORMAT")
                DataRow("Codec", report.codec + if (report.lossless) " (lossless)" else " (lossy)")
                report.container?.let { DataRow("Container", it) }
                report.bitrateKbps?.let { DataRow("Bitrate", "$it kbps") }
                report.sampleRateHz?.let { DataRow("Sample rate", String.format(Locale.US, "%.1f kHz", it / 1000.0)) }
                report.bitDepth?.let { DataRow("Bit depth", "$it-bit") }
                report.channels?.let { DataRow("Channels", if (it == 1) "Mono" else if (it == 2) "Stereo" else "$it") }
                DataRow("Duration", clock(report.durationSeconds))
                report.fileBytes?.let { DataRow("File size", String.format(Locale.US, "%.2f MB", it / 1_048_576.0)) }
                SectionLabel("SIGNAL")
                report.peakDb?.let { DataRow("Peak", String.format(Locale.US, "%.1f dBFS", it)) }
                report.rmsDb?.let { DataRow("Average level (RMS)", String.format(Locale.US, "%.1f dBFS", it)) }
                report.crestDb?.let { DataRow("Dynamic range (crest)", String.format(Locale.US, "%.1f dB", it)) }
                DataRow(
                    "Clipped samples",
                    if (report.clippedSamples == 0L) "None" else {
                        val share = report.clippedSamples * 100.0 / report.analysedSamples.coerceAtLeast(1)
                        "${report.clippedSamples} (" + String.format(Locale.US, "%.3f", share) + "%)"
                    },
                )
                report.cutoffHz?.let { DataRow("Bandwidth", String.format(Locale.US, "up to %.1f kHz", it / 1000.0)) }
                if (report.tags.isNotEmpty() || report.hasEmbeddedArt) SectionLabel("TAGS IN THE FILE")
                report.tags.forEach { (label, value) -> DataRow(label, value) }
                if (report.hasEmbeddedArt) DataRow("Embedded cover", "Yes")
            }
        }
    }
}

/** The spectrogram: frequency against time, brighter is louder. */
@Composable
internal fun SongSpectrogramDialog(song: Song, onDismiss: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    val state = rememberXray(song) { progress = it }
    val report = state.report
    val image = report?.spectrogram
    AudioDialogCard("Spectrogram", song, onDismiss) {
        when {
            !state.done -> Busy("Analysing…", progress)
            image == null -> Busy("This is only available for songs stored on this device.", null)
            else -> {
                val bitmap = remember(image) {
                    Bitmap.createBitmap(image.pixels, image.columns, image.rows, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.width(36.dp).height(240.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            for (i in 0..4) {
                                val hz = image.maxHz * (4 - i) / 4.0
                                Text(
                                    String.format(Locale.US, "%.0fk", hz / 1000.0),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                )
                            }
                        }
                        Image(
                            bitmap = bitmap,
                            contentDescription = "Spectrogram",
                            modifier = Modifier.weight(1f).height(240.dp).clip(RoundedCornerShape(6.dp)),
                            contentScale = ContentScale.FillBounds,
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(start = 36.dp, top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        listOf(0.0, image.durationSeconds / 2, image.durationSeconds).forEach {
                            Text(
                                clock(it),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            )
                        }
                    }
                    report.cutoffHz?.let {
                        Text(
                            String.format(Locale.US, "The sound reaches about %.1f kHz.", it / 1000.0),
                            modifier = Modifier.padding(top = 10.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        )
                    }
                }
            }
        }
    }
}

/** Direct volume: the app's own level, one percent at a time. */
@Composable
internal fun FineVolumeDialog(onDismiss: () -> Unit) {
    val percent by FineVolume.percent.collectAsStateWithLifecycle()
    val keys by FineVolume.keys.collectAsStateWithLifecycle()
    AudioDialogCard("Volume", null, onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "$percent%",
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.W600),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Slider(
                value = percent.toFloat(),
                onValueChange = { FineVolume.setPercent(it.roundToInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { FineVolume.step(-10) }) { Text("−10") }
                TextButton(onClick = { FineVolume.step(-1) }) { Text("−1") }
                TextButton(onClick = { FineVolume.step(1) }) { Text("+1") }
                TextButton(onClick = { FineVolume.step(10) }) { Text("+10") }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Volume keys change this",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "The buttons move it one percent at a time instead of the phone's coarse steps.",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                }
                Switch(checked = keys, onCheckedChange = FineVolume::setKeys, modifier = Modifier.padding(start = 12.dp))
            }
            Text(
                "Works on top of the phone's volume, so keep that high. It does not apply to bit-perfect output.",
                modifier = Modifier.padding(top = 10.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            )
        }
    }
}

/** Looks the song up online and lets the listener keep what it finds. */
@Composable
internal fun SongMetadataDialog(song: Song, onDismiss: () -> Unit) {
    var attempt by remember(song.videoId) { mutableIntStateOf(0) }
    var saved by remember(song.videoId) { mutableStateOf(OnlineMetadata.stored(song)) }
    var found by remember(song.videoId) { mutableStateOf<OnlineTrackMetadata?>(null) }
    var status by remember(song.videoId) { mutableStateOf("Looking it up…") }
    var loading by remember(song.videoId) { mutableStateOf(true) }
    LaunchedEffect(song.videoId, attempt) {
        loading = true
        status = "Looking it up…"
        val result = runCatching { OnlineMetadata.fetch(song) }
        loading = false
        result.onSuccess {
            found = it
            if (it == null) status = "No match found online."
        }.onFailure { status = "Couldn't reach the internet." }
    }
    AudioDialogCard("Metadata", song, onDismiss) {
        val shown = found ?: saved
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
            if (shown == null) {
                Busy(status, null)
            } else {
                if (found == null && !loading) {
                    Text(
                        "$status Showing what was saved earlier.",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                }
                DataRow("Title", shown.title)
                DataRow("Artist", shown.artist)
                shown.album?.let { DataRow("Album", it) }
                shown.year?.let { DataRow("Year", it) }
                shown.genre?.let { DataRow("Genre", it) }
                shown.trackNumber?.let {
                    DataRow("Track", if (shown.trackCount != null) "$it of ${shown.trackCount}" else "$it")
                }
                shown.discNumber?.let { DataRow("Disc", "$it") }
                shown.durationMs?.let { DataRow("Length", clock(it / 1000.0)) }
                shown.country?.let { DataRow("Store", it) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { attempt++ }, enabled = !loading) { Text("Search again") }
                    if (found != null && found != saved) {
                        TextButton(onClick = {
                            OnlineMetadata.save(song, found!!)
                            saved = found
                        }) { Text("Save") }
                    }
                    if (saved != null) {
                        TextButton(onClick = {
                            OnlineMetadata.forget(song)
                            saved = null
                        }) { Text("Remove saved") }
                    }
                }
            }
        }
    }
}

private fun clock(seconds: Double): String {
    val total = seconds.roundToInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}

@Composable
private fun StageBlock(title: String, lines: List<String>, last: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        lines.forEach {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 19.sp),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
            )
        }
        if (!last) {
            Text(
                "↓",
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            )
        }
    }
}

private fun pretty(name: String): String =
    name.lowercase(Locale.ROOT).replace('_', ' ').replaceFirstChar { it.titlecase(Locale.ROOT) }

private fun khz(hz: Int): String = String.format(Locale.US, "%.1f kHz", hz / 1000.0).replace(".0 kHz", " kHz")

private fun deviceLabel(device: AudioDeviceInfo): String {
    val kind = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headset"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB audio"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth (A2DP)"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth (call audio)"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line out"
        else -> "Audio output"
    }
    val name = device.productName?.toString()?.takeIf { it.isNotBlank() }
    return if (name != null && !kind.equals(name, ignoreCase = true)) "$kind: $name" else kind
}

/** The path the sound takes, from the file to the speaker, as far as the app and Android report it. */
@Composable
internal fun SongAudioInfoDialog(song: Song, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val playing by NerdStats.current.collectAsStateWithLifecycle()
    val stats = playing?.takeIf { it.mediaId == null || it.mediaId == song.videoId }
    val eqOn by AppSettings.equalizerEnabled.collectAsStateWithLifecycle()
    val eqMode by AppSettings.equalizerMode.collectAsStateWithLifecycle()
    val eqPreset by AppSettings.equalizerPreset.collectAsStateWithLifecycle()
    val spatial by AppSettings.spatialAudio.collectAsStateWithLifecycle()
    val speed by AppSettings.playbackSpeed.collectAsStateWithLifecycle()
    val skipSilence by AppSettings.skipSilence.collectAsStateWithLifecycle()
    val crossfade by AppSettings.crossfadeSeconds.collectAsStateWithLifecycle()
    val normalise by AppSettings.loudnessNormalization.collectAsStateWithLifecycle()
    val bitPerfect by AppSettings.bitPerfectMode.collectAsStateWithLifecycle()
    val direct by FineVolume.percent.collectAsStateWithLifecycle()

    val audio = context.getSystemService(AudioManager::class.java)
    val outRate = audio?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
    val outFrames = audio?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
    val devices = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
    val device = listOf(
        listOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET),
        listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES),
        listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP),
        listOf(AudioDeviceInfo.TYPE_HDMI),
        listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
    ).firstNotNullOfOrNull { types -> devices.firstOrNull { it.type in types } } ?: devices.firstOrNull()

    val trackLines = buildList {
        if (stats == null) {
            add("Play this song to see what the decoder receives.")
        } else {
            val codec = (stats.container ?: stats.mimeType?.removePrefix("audio/"))?.let { pretty(it) }
            val head = listOfNotNull(
                codec,
                stats.channels?.let { if (it == 2) "2 channels" else "$it channels" },
                stats.bitrateKbps?.let { "$it kbps" },
            ).joinToString(" · ")
            if (head.isNotEmpty()) add(head)
            stats.sampleRateHz?.let { add(khz(it)) }
            stats.bitDepth?.let { add("$it bit") }
            if (stats.isLossless) add("Lossless")
            stats.sourceName?.let { add("Source: $it") }
        }
    }
    val rateLine = if (stats?.sampleRateHz != null && outRate != null && stats.sampleRateHz != outRate) {
        "${khz(stats.sampleRateHz!!)} → ${khz(outRate)}"
    } else {
        null
    }
    val dspLines = buildList {
        outRate?.let { add(khz(it)) }
        add("Float32 processing")
        add(if (eqOn) "Equalizer: ${pretty(eqMode.name)}, preset ${pretty(eqPreset.name)}" else "Equalizer: off")
        add("Spatial audio: " + if (spatial) "on" else "off")
        add("Crossfade: " + if (crossfade > 0) "$crossfade s" else "off")
        if (speed != 1.0f) add("Speed: ${speed}x")
        if (skipSilence) add("Skip silence: on")
    }
    val volumeLines = buildList {
        add(if (direct < 100) "Direct volume: $direct%" else "Direct volume: 100% (untouched)")
        if (direct in 1..99) {
            val db = 40.0 * kotlin.math.log10(direct / 100.0)
            add(String.format(Locale.US, "Gain: %.1f dB", db))
        }
        if (audio != null) {
            add("System volume: ${audio.getStreamVolume(AudioManager.STREAM_MUSIC)} of ${audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}")
        }
        add("Loudness normalization: " + if (normalise) "on" else "off")
    }
    val outputLines = buildList {
        add(if (bitPerfect.name == "OFF") "AudioTrack output" else "Bit-perfect: ${pretty(bitPerfect.name)}")
        outRate?.let { add(khz(it)) }
        if (outRate != null && outFrames != null && outRate > 0) {
            add("Buffer: ${outFrames * 1000 / outRate} ms ($outFrames frames)")
        }
    }
    val deviceLines = buildList {
        if (device == null) {
            add("No output device found.")
        } else {
            add(deviceLabel(device))
            val rates = device.sampleRates
            if (rates.isNotEmpty()) add("Up to ${khz(rates.max())}")
            val channels = device.channelCounts
            if (channels.isNotEmpty()) add("Up to ${channels.max()} channels")
        }
    }

    AudioDialogCard("Audio info", song, onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
            StageBlock("Track", trackLines)
            StageBlock("Decoder", listOf("Media3 ExoPlayer") + listOfNotNull(stats?.mimeType))
            StageBlock("Sample rate", listOfNotNull(rateLine ?: stats?.sampleRateHz?.let { "${khz(it)} (no resampling)" }))
            StageBlock("DSP", dspLines)
            StageBlock("Volume control", volumeLines)
            StageBlock("Output", outputLines)
            StageBlock("Output device", deviceLines, last = true)
        }
    }
}
