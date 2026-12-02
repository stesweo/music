package com.music.bitchord.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Direct volume control (DVC): the volume in whole percent, 0 to 100, applied
 * as a gain inside the app's own audio chain instead of Android's coarse steps.
 *
 * Switched on, it takes over from the device volume. It starts from wherever
 * the device volume was, then pins the device at full so the app's own level
 * is the only one in the way. The volume keys move it one percent at a time,
 * and a change made anywhere else (the system panel, a headset button) is
 * adopted and the device pinned again. Switched off, the level is handed back
 * to the device volume.
 *
 * 100% leaves the audio untouched; below that the level follows a squared
 * curve, so each percent feels about the same size to the ear.
 */
object FineVolume {

    private const val PREFS = "fine_volume"
    private const val KEY_PERCENT = "percent"
    private const val KEY_ENABLED = "dvc_enabled"
    private const val KEY_PANEL_IN_PLAYER = "panel_in_player"
    private const val KEY_CUBIC = "cubic_taper"
    private const val KEY_CEILING = "device_ceiling"
    private const val DEFAULT_PERCENT = 15

    /** What a launch, or switching DVC on, may start at, however loud the last session ended. */
    private const val START_CAP = 30
    private const val DEFAULT_CEILING = 50

    /** The device-volume ceilings the setting steps through, in percent of the device's range. */
    val CEILINGS = listOf(30, 40, 50, 60, 75, 100)
    private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"

    private var prefs: android.content.SharedPreferences? = null
    private var appContext: Context? = null
    private var toast: Toast? = null
    private var receiver: BroadcastReceiver? = null

    /** The device level DVC last set, so its own change is not taken for a button press. */
    @Volatile private var expectedLevel = -1

    private val _percent = MutableStateFlow(DEFAULT_PERCENT)
    val percent: StateFlow<Int> = _percent.asStateFlow()

    private val _ceiling = MutableStateFlow(DEFAULT_CEILING)

    /**
     * The most the device volume is ever raised to while DVC holds it, in
     * percent of its range. DVC's own 100% sits here, so even if the app's gain
     * stage were skipped, the sound could not be louder than this.
     */
    val ceiling: StateFlow<Int> = _ceiling.asStateFlow()

    private val _cubic = MutableStateFlow(true)

    /** Whether the level follows the cubic perceptual taper (x³) rather than the gentler x². */
    val cubic: StateFlow<Boolean> = _cubic.asStateFlow()

    private val _panelInPlayer = MutableStateFlow(true)

    /** Whether the volume panel is also drawn over the full player. */
    val panelInPlayer: StateFlow<Boolean> = _panelInPlayer.asStateFlow()

    private val _enabled = MutableStateFlow(false)

    /** Whether DVC is on. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Volatile
    private var curve: Float = 1f

    /**
     * Whether DVC is doing anything. Bit-perfect output sends the samples on
     * untouched, so DVC stands aside completely while it is on.
     */
    val active: Boolean
        get() = _enabled.value && !bitPerfect()

    /** The linear gain the audio chain applies. Read on the audio thread. */
    val gain: Float
        get() = if (active) curve else 1f

    private fun bitPerfect(): Boolean = AppSettings.bitPerfectMode.value != BitPerfectMode.OFF

    fun init(context: Context) {
        appContext = context.applicationContext
        val saved = appContext!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = saved
        _percent.value = saved.getInt(KEY_PERCENT, DEFAULT_PERCENT).coerceIn(0, START_CAP)
        _ceiling.value = saved.getInt(KEY_CEILING, DEFAULT_CEILING).coerceIn(10, 100)
        _enabled.value = saved.getBoolean(KEY_ENABLED, false)
        _panelInPlayer.value = saved.getBoolean(KEY_PANEL_IN_PLAYER, true)
        _cubic.value = saved.getBoolean(KEY_CUBIC, true)
        recompute()
        if (_enabled.value) {
            attach()
            pinDevice()
        }
        // Entering bit-perfect hands the volume back to the device; leaving it takes it over again.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            AppSettings.bitPerfectMode.drop(1).distinctUntilChanged().collect {
                if (!_enabled.value) return@collect
                if (bitPerfect()) handBack() else pinDevice()
            }
        }
    }

    fun setEnabled(on: Boolean) {
        if (on == _enabled.value) return
        val audio = audio()
        if (on) {
            // Start from where the device volume is, so nothing jumps.
            if (audio != null) {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                if (max > 0) {
                    val device = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).roundToInt().coerceIn(0, 100)
                    // A device already at full is never a level anyone chose to start music at.
                    _percent.value = if (device >= 100) DEFAULT_PERCENT else minOf(device, START_CAP)
                }
            }
            _enabled.value = true
            recompute()
            pinDevice()
            attach()
        } else {
            detach()
            if (!bitPerfect()) handBack()
            _enabled.value = false
            recompute()
        }
        prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.putInt(KEY_PERCENT, _percent.value)?.apply()
    }

    fun setCeiling(value: Int) {
        _ceiling.value = value.coerceIn(10, 100)
        prefs?.edit()?.putInt(KEY_CEILING, _ceiling.value)?.apply()
        if (_enabled.value) pinDevice()
    }

    fun setCubic(on: Boolean) {
        _cubic.value = on
        recompute()
        prefs?.edit()?.putBoolean(KEY_CUBIC, on)?.apply()
    }

    fun setPanelInPlayer(on: Boolean) {
        _panelInPlayer.value = on
        prefs?.edit()?.putBoolean(KEY_PANEL_IN_PLAYER, on)?.apply()
    }

    fun setPercent(value: Int) {
        _percent.value = value.coerceIn(0, 100)
        recompute()
        prefs?.edit()?.putInt(KEY_PERCENT, _percent.value)?.apply()
        // The device follows DVC down to silence: at 0% the system volume is 0 too.
        if (_enabled.value) pinDevice()
    }

    fun step(delta: Int) = setPercent(_percent.value + delta)

    /** Tells the listener the level after a hardware key press. */
    fun announce() {
        val context = appContext ?: return
        toast?.cancel()
        toast = Toast.makeText(context, "Volume ${_percent.value}%", Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun recompute() {
        val linear = _percent.value / 100f
        curve = if (_cubic.value) linear * linear * linear else linear * linear
    }

    /** Puts the device volume at the level DVC was holding. */
    private fun handBack() {
        val audio = audio() ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching {
            // Never above the ceiling: handing back must not make anything louder than it was.
            val level = minOf((_percent.value / 100f * max).roundToInt(), pinnedLevel(audio))
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
        }
    }

    private fun audio(): AudioManager? = appContext?.getSystemService(AudioManager::class.java)

    /**
     * The device level DVC holds: the ceiling, well under full. A press of a
     * device button in either direction shows up as a difference from it.
     */
    private fun pinnedLevel(audio: AudioManager): Int {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return (max * _ceiling.value / 100f).roundToInt().coerceIn(1, max)
    }

    /** Holds the device level: silent when DVC is at 0%, otherwise the fixed level. */
    private fun pinDevice() {
        if (bitPerfect()) return
        val audio = audio() ?: return
        val level = if (_percent.value == 0) 0 else pinnedLevel(audio)
        expectedLevel = level
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) }
    }

    /** Follows a change made to the device volume from outside the app. */
    private fun attach() {
        val context = appContext ?: return
        if (receiver != null) return
        val created = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!active || intent?.getIntExtra(EXTRA_STREAM, -1) != AudioManager.STREAM_MUSIC) return
                val audio = audio() ?: return
                // The device is held at a fixed level, so what a button press or a
                // headset did is the difference from it: one percent a step. Never
                // the device's own level read as a volume, which is how a press
                // while the screen was off used to throw this to ~93%.
                val change = audio.getStreamVolume(AudioManager.STREAM_MUSIC) - expectedLevel
                if (expectedLevel < 0 || change == 0) return
                step(change.coerceIn(-3, 3))
                pinDevice()
            }
        }
        receiver = created
        ContextCompat.registerReceiver(context, created, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    }

    private fun detach() {
        val context = appContext ?: return
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
    }
}
