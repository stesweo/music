package com.music.bitchord.ui.components

import android.graphics.Bitmap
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
import com.music.bitchord.ui.components.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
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
import com.music.bitchord.data.AudioXray
import com.music.bitchord.data.XrayReport
import com.music.bitchord.data.model.Song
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
            AlertAction(label = "done", emphasised = true, onClick = onDismiss)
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
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            "fidelity",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        )
                        Text(
                            "${report.fidelity}",
                            style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.W600),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        report.fidelityNotes.joinToString("\n"),
                        modifier = Modifier.padding(start = 20.dp).weight(1f),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    )
                }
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
                            contentDescription = "spectrogram",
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

private fun clock(seconds: Double): String {
    val total = seconds.roundToInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}
