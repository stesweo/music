package com.music.bitchord.data

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.smart.AudioDecoder
import com.music.bitchord.playback.smart.LocalAudioSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A spectrogram as ready-to-draw ARGB pixels: [rows] tall, lowest frequency at the bottom. */
class SpectrogramImage(
    val columns: Int,
    val rows: Int,
    val pixels: IntArray,
    /** Frequency at the top edge. */
    val maxHz: Int,
    val durationSeconds: Double,
)

/** What X-ray reports about one file on the device. */
class XrayReport(
    val codec: String,
    val container: String?,
    val lossless: Boolean,
    val bitrateKbps: Int?,
    val sampleRateHz: Int?,
    val channels: Int?,
    val bitDepth: Int?,
    val durationSeconds: Double,
    val fileBytes: Long?,
    val peakDb: Float?,
    val rmsDb: Float?,
    val crestDb: Float?,
    val clippedSamples: Long,
    val analysedSamples: Long,
    val cutoffHz: Int?,
    val verdict: String?,
    val tags: List<Pair<String, String>>,
    val hasEmbeddedArt: Boolean,
    val spectrogram: SpectrogramImage?,
    /** 0 to 100: how faithful the file is to a clean full-bandwidth recording. */
    val fidelity: Int,
    /** What moved the score, one short line each. */
    val fidelityNotes: List<String>,
)

/**
 * The X-ray and spectrogram behind the player menu: reads a file on this
 * device the way a decoder would, and reports what is really in it.
 *
 * The file is decoded once, streamed so the PCM never sits in memory, and
 * both views come from that single pass.
 */
object AudioXray {

    private const val FFT_SIZE = 2048
    private const val TARGET_COLUMNS = 720
    private const val DISPLAY_ROWS = 256
    private const val MAX_SECONDS = 20 * 60.0
    private const val FLOOR_DB = -110f
    private const val CUTOFF_DB = -80.0

    private val cache = object : LinkedHashMap<String, XrayReport>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, XrayReport>?): Boolean = size > 2
    }

    /** Analyses [song]'s file; null when it is not a readable file on this device. */
    suspend fun analyze(context: Context, song: Song, onProgress: (Float) -> Unit = {}): XrayReport? {
        val uriText = song.localUri ?: return null
        synchronized(cache) { cache[uriText] }?.let { return it }
        val job = currentCoroutineContext()[Job]
        val report = withContext(Dispatchers.Default) {
            runCatching { run(context.applicationContext, Uri.parse(uriText), { job?.isActive == false }, onProgress) }
                .onFailure { DebugLog.w("AudioXray", "analysis failed", it) }
                .getOrNull()
        }
        if (report != null) synchronized(cache) { cache[uriText] = report }
        return report
    }

    private fun run(context: Context, uri: Uri, aborted: () -> Boolean, onProgress: (Float) -> Unit): XrayReport? {
        val resolver = context.contentResolver

        // --- What the container says -------------------------------------------------
        var mime: String? = null
        var sampleRate: Int? = null
        var channels: Int? = null
        var bitrate: Int? = null
        var bitDepth: Int? = null
        var durationSeconds = 0.0
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
            if (index != null) {
                val format = extractor.getTrackFormat(index)
                mime = format.getString(MediaFormat.KEY_MIME)
                if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (format.containsKey(MediaFormat.KEY_BIT_RATE)) bitrate = format.getInteger(MediaFormat.KEY_BIT_RATE) / 1000
                if (format.containsKey(MediaFormat.KEY_DURATION)) durationSeconds = format.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
                if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    bitDepth = when (format.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                        android.media.AudioFormat.ENCODING_PCM_8BIT -> 8
                        android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                        android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                        android.media.AudioFormat.ENCODING_PCM_32BIT, android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                        else -> null
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { extractor.release() }
        }

        // --- The tags inside the file ------------------------------------------------
        val tags = ArrayList<Pair<String, String>>()
        var embeddedArt = false
        var container: String? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            fun tag(label: String, key: Int) {
                retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { tags += label to it }
            }
            tag("Title", MediaMetadataRetriever.METADATA_KEY_TITLE)
            tag("Artist", MediaMetadataRetriever.METADATA_KEY_ARTIST)
            tag("Album artist", MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            tag("Album", MediaMetadataRetriever.METADATA_KEY_ALBUM)
            tag("Genre", MediaMetadataRetriever.METADATA_KEY_GENRE)
            tag("Year", MediaMetadataRetriever.METADATA_KEY_YEAR)
            tag("Date", MediaMetadataRetriever.METADATA_KEY_DATE)
            tag("Track", MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            tag("Composer", MediaMetadataRetriever.METADATA_KEY_COMPOSER)
            tag("Writer", MediaMetadataRetriever.METADATA_KEY_WRITER)
            container = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            if (bitrate == null) {
                bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { (it / 1000).toInt() }
            }
            if (durationSeconds <= 0.0) {
                durationSeconds = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
            }
            embeddedArt = retriever.embeddedPicture != null
        } catch (_: Exception) {
        } finally {
            runCatching { retriever.release() }
        }

        val source = LocalAudioSource.open(resolver, uri) ?: return null
        var fileBytes: Long? = null
        var peak = 0f
        var sumSquares = 0.0
        var count = 0L
        var clipped = 0L
        var image: SpectrogramImage? = null
        var cutoff: Int? = null
        try {
            fileBytes = source.size.takeIf { it > 0 }
            if (durationSeconds <= 0.0) durationSeconds = AudioDecoder.containerDurationSeconds(source) ?: 0.0
            if (durationSeconds <= 0.0) return null
            val span = min(durationSeconds, MAX_SECONDS)
            if (bitrate == null && fileBytes != null) bitrate = (fileBytes * 8 / durationSeconds / 1000).toInt()

            val window = FloatArray(FFT_SIZE) { (0.5 - 0.5 * cos(2.0 * PI * it / (FFT_SIZE - 1))).toFloat() }
            val ring = FloatArray(FFT_SIZE)
            var write = 0
            var seen = 0L
            val half = FFT_SIZE / 2
            val real = FloatArray(FFT_SIZE)
            val imag = FloatArray(FFT_SIZE)
            val bins = DoubleArray(half + 1)
            var frames = 0
            val levels = ArrayList<FloatArray>(TARGET_COLUMNS + 8)
            var hop = 0L
            var nextColumn = FFT_SIZE.toLong()
            var rate = sampleRate ?: 44100
            val group = half / DISPLAY_ROWS

            val decoded = AudioDecoder.streamRegion(source, 0.0, span, aborted) { samples, at, chunkRate ->
                if (chunkRate > 0 && chunkRate != rate) {
                    rate = chunkRate
                    hop = 0L
                }
                if (hop == 0L) hop = max(1L, (span * rate / TARGET_COLUMNS).toLong())
                for (value in samples) {
                    val magnitude = abs(value)
                    if (magnitude > peak) peak = magnitude
                    if (magnitude >= 0.999f) clipped++
                    sumSquares += value.toDouble() * value
                    count++
                    ring[write] = value
                    write = (write + 1) % FFT_SIZE
                    seen++
                    if (seen >= nextColumn) {
                        nextColumn += hop
                        for (i in 0 until FFT_SIZE) {
                            real[i] = ring[(write + i) % FFT_SIZE] * window[i]
                            imag[i] = 0f
                        }
                        fft(real, imag)
                        val row = FloatArray(DISPLAY_ROWS) { FLOOR_DB }
                        for (b in 0..half) {
                            val power = (real[b] * real[b] + imag[b] * imag[b]).toDouble()
                            bins[b] += power
                            if (b < half) {
                                val level = 20f * log10(sqrt(power).toFloat() / (FFT_SIZE / 4f) + 1e-9f)
                                val r = b / group
                                if (r < DISPLAY_ROWS && level > row[r]) row[r] = level
                            }
                        }
                        levels += row
                        frames++
                    }
                }
                onProgress(min(1f, (at / span).toFloat()))
            }
            if (decoded == null || count == 0L) return null
            if (frames > 0) {
                val nyquist = rate / 2.0
                var top = -1
                for (b in half downTo 1) {
                    val db = 10.0 * log10(bins[b] / frames / (FFT_SIZE / 4.0) / (FFT_SIZE / 4.0) + 1e-18)
                    if (db > CUTOFF_DB) {
                        top = b
                        break
                    }
                }
                if (top > 0) cutoff = (top * nyquist / half).toInt()
                image = render(levels, frames, rate / 2, span)
            }
            sampleRate = sampleRate ?: rate
        } finally {
            runCatching { source.close() }
        }
        if (aborted()) return null

        val lossless = isLossless(mime)
        val rms = if (count > 0) kotlin.math.sqrt(sumSquares / count).toFloat() else 0f
        val peakDb = db(peak)
        val rmsDb = db(rms)
        val nyquistHz = (sampleRate ?: 44100) / 2
        val verdict = cutoff?.let { hz ->
            val khz = "%.1f kHz".format(java.util.Locale.US, hz / 1000.0)
            when {
                lossless && hz < nyquistHz * 0.86 && hz < 21000 ->
                    "Lossless container, but the sound stops near $khz. This was most likely made from a lossy source."
                lossless -> "Full bandwidth up to $khz. Consistent with genuine lossless audio."
                else -> "Lossy codec. The sound reaches about $khz."
            }
        }
        val notes = ArrayList<String>()
        val rate = sampleRate ?: 44100
        var score = 0.0
        // Source (60): what the codec kept.
        val sourcePoints = if (lossless) {
            val full = cutoff == null || cutoff >= rate / 2 * 0.86 || cutoff >= 21000
            if (!full) notes += "Lossless file, but the sound stops near ${(cutoff ?: 0) / 1000} kHz (-)"
            else notes += "Lossless with full bandwidth (+)"
            if (full) 60.0 else 60.0 * ((cutoff ?: 0) / (rate / 2 * 0.86)).coerceIn(0.2, 1.0)
        } else {
            val kbps = bitrate ?: 128
            notes += "Lossy at ~$kbps kbps (-)"
            (kbps / 320.0).coerceIn(0.0, 1.0) * 45.0
        }
        score += sourcePoints
        // Resolution (20).
        val depth = bitDepth ?: 16
        val depthPoints = if (depth >= 24) 10.0 else if (depth >= 16) 6.0 else 3.0
        val ratePoints = if (rate >= 88200) 10.0 else if (rate >= 44100) 6.0 else 3.0
        if (depth >= 24 || rate >= 88200) notes += "High-resolution format (+)"
        score += depthPoints + ratePoints
        // Integrity (20): headroom and dynamics.
        val clippedShare = clipped * 100.0 / count.coerceAtLeast(1)
        val clipPoints = when {
            clipped == 0L -> 10.0
            clippedShare < 0.01 -> 7.0
            clippedShare < 0.1 -> 4.0
            else -> 0.0
        }
        if (clipped > 0) notes += "Clipped samples found (-)"
        val crest = if (peakDb != null && rmsDb != null) peakDb - rmsDb else null
        val dynamicPoints = if (crest == null) 5.0 else ((crest - 6.0) / 8.0).coerceIn(0.0, 1.0) * 10.0
        if (crest != null && crest < 8) notes += "Heavily compressed dynamics (-)"
        score += clipPoints + dynamicPoints

        return XrayReport(
            codec = codecName(mime),
            container = container,
            lossless = lossless,
            bitrateKbps = bitrate,
            sampleRateHz = sampleRate,
            channels = channels,
            bitDepth = bitDepth,
            durationSeconds = durationSeconds,
            fileBytes = fileBytes,
            peakDb = peakDb,
            rmsDb = rmsDb,
            crestDb = if (peakDb != null && rmsDb != null) peakDb - rmsDb else null,
            clippedSamples = clipped,
            analysedSamples = count,
            cutoffHz = cutoff,
            verdict = verdict,
            tags = tags,
            hasEmbeddedArt = embeddedArt,
            spectrogram = image,
            fidelity = score.toInt().coerceIn(0, 100),
            fidelityNotes = notes,
        )
    }

    private fun sqrt(value: Double): Double = kotlin.math.sqrt(value)

    private fun db(linear: Float): Float? = if (linear <= 1e-6f) null else 20f * log10(linear)

    private fun isLossless(mime: String?): Boolean = when (mime?.lowercase()) {
        "audio/flac", "audio/raw", "audio/x-wav", "audio/alac", "audio/x-alac", "audio/ape" -> true
        else -> false
    }

    private fun codecName(mime: String?): String = when (mime?.lowercase()) {
        "audio/mpeg" -> "MP3"
        "audio/mp4a-latm" -> "AAC"
        "audio/flac" -> "FLAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/raw", "audio/x-wav" -> "PCM / WAV"
        "audio/alac", "audio/x-alac" -> "ALAC"
        "audio/amr-wb", "audio/3gpp" -> "AMR"
        null -> "Unknown"
        else -> mime.removePrefix("audio/")
    }

    /** dB per pixel row, colour-mapped. Row 0 of the image is the highest frequency. */
    private fun render(levels: List<FloatArray>, frames: Int, maxHz: Int, seconds: Double): SpectrogramImage {
        val rows = DISPLAY_ROWS
        val pixels = IntArray(frames * rows)
        for (x in 0 until frames) {
            val column = levels[x]
            for (r in 0 until rows) {
                val shown = max(column[r], FLOOR_DB)
                pixels[(rows - 1 - r) * frames + x] = colour((shown - FLOOR_DB) / -FLOOR_DB)
            }
        }
        return SpectrogramImage(frames, rows, pixels, maxHz, seconds)
    }

    private val stops = arrayOf(
        floatArrayOf(0.00f, 0f, 0f, 4f),
        floatArrayOf(0.25f, 87f, 16f, 110f),
        floatArrayOf(0.50f, 188f, 55f, 84f),
        floatArrayOf(0.75f, 249f, 142f, 9f),
        floatArrayOf(1.00f, 252f, 255f, 164f),
    )

    private fun colour(t: Float): Int {
        val x = t.coerceIn(0f, 1f)
        var i = 0
        while (i < stops.size - 2 && x > stops[i + 1][0]) i++
        val a = stops[i]
        val b = stops[i + 1]
        val f = ((x - a[0]) / (b[0] - a[0])).coerceIn(0f, 1f)
        val r = (a[1] + (b[1] - a[1]) * f).toInt()
        val g = (a[2] + (b[2] - a[2]) * f).toInt()
        val bl = (a[3] + (b[3] - a[3]) * f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    /** In-place radix-2 FFT; the length is a power of two. */
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wr = cos(angle).toFloat()
            val wi = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f
                var ci = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
