package com.music.bitchord.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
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
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Direct volume control (DVC): the volume in whole percent, 0 to 100, one
 * percent at a time, instead of Android's coarse steps.
 *
 * The device volume mirrors it: at 20% the system volume sits at 20% too, at
 * 2% at its lowest audible step. The device's steps are too coarse for the
 * rest, so the app's own gain makes up the difference and the sound follows
 * the DVC level exactly. A change made on the device (a button, a headset)
 * is adopted the other way.
 *
 * DVC starts at 0 when it is switched on. It never goes above [ceiling], the
 * most the listener allows, so the sound cannot be louder than that.
 */
object FineVolume {

    private const val PREFS = "fine_volume"
    private const val KEY_PERCENT = "percent"
    private const val KEY_ENABLED = "dvc_enabled_v2"
    private const val KEY_PANEL_IN_PLAYER = "panel_in_player"
    private const val KEY_CUBIC = "cubic_taper"
    private const val KEY_CEILING = "device_ceiling"
    private const val DEFAULT_PERCENT = 15

    /** What a launch may start at, however loud the last session ended. */
    private const val START_CAP = 30
    private const val DEFAULT_CEILING = 50
    private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"

    /** The ceilings the setting steps through, in percent. */
    val CEILINGS = listOf(30, 40, 50, 60, 75, 100)

    private var prefs: android.content.SharedPreferences? = null
    private var appContext: Context? = null
    private var toast: Toast? = null
    private var receiver: BroadcastReceiver? = null

    /** The device level DVC last set, so its own change is not taken for a button press. */
    @Volatile private var expectedLevel = -1

    @Volatile private var curve = 1f

    /** How much of full volume the device level lets through, as the device reports it. */
    @Volatile private var deviceLinear = 1f

    private val _percent = MutableStateFlow(DEFAULT_PERCENT)
    val percent: StateFlow<Int> = _percent.asStateFlow()

    private val _ceiling = MutableStateFlow(DEFAULT_CEILING)

    /** The loudest DVC goes, in percent. */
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

    /**
     * Whether DVC is doing anything. Bit-perfect output sends the samples on
     * untouched, so DVC stands aside completely while it is on.
     */
    val active: Boolean
        get() = _enabled.value && (!bitPerfect() || deviceVolumeOnly())

    /** The linear gain the audio chain applies. Read on the audio thread. */
    val gain: Float
        get() = if (_enabled.value && !bitPerfect()) minOf(1f, curve / deviceLinear.coerceAtLeast(0.00001f)) else 1f

    private fun bitPerfect(): Boolean = AppSettings.bitPerfectMode.value != BitPerfectMode.OFF

    /**
     * Android's own bit-perfect mixer for a USB DAC: the samples must stay untouched, so
     * no gain is applied, but the device volume still reaches the DAC. DVC then drives
     * that device volume alone, in the device's own steps.
     */
    private fun deviceVolumeOnly(): Boolean = AppSettings.bitPerfectMode.value == BitPerfectMode.USB_ANDROID

    fun init(context: Context) {
        appContext = context.applicationContext
        val saved = appContext!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = saved
        _ceiling.value = saved.getInt(KEY_CEILING, DEFAULT_CEILING).coerceIn(10, 100)
        _percent.value = saved.getInt(KEY_PERCENT, DEFAULT_PERCENT).coerceIn(0, minOf(START_CAP, _ceiling.value))
        _enabled.value = saved.getBoolean(KEY_ENABLED, true)
        _panelInPlayer.value = saved.getBoolean(KEY_PANEL_IN_PLAYER, true)
        _cubic.value = saved.getBoolean(KEY_CUBIC, true)
        recompute()
        if (_enabled.value) {
            attach()
            mirror()
        }
        // On a DAC with its own volume the keys move the DAC, so DVC's level
        // follows it: leaving bit-perfect (or DVC) then carries on at the level
        // that was playing instead of at a stale one, which used to be silence.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            com.music.bitchord.playback.audio.bitperfect.DacVolume.level.collect { level ->
                if (level == null || !_enabled.value) return@collect
                val percent = (level * 100f).roundToInt().coerceIn(0, 100)
                if (percent != _percent.value) {
                    _percent.value = percent
                    recompute()
                    prefs?.edit()?.putInt(KEY_PERCENT, percent)?.apply()
                }
            }
        }
        // Entering bit-perfect hands the volume back to the device; leaving it takes it over again.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            AppSettings.bitPerfectMode.drop(1).distinctUntilChanged().collect {
                if (!_enabled.value) return@collect
                if (!bitPerfect() || deviceVolumeOnly()) mirror() else handBack()
            }
        }
    }

    fun setEnabled(on: Boolean) {
        if (on == _enabled.value) return
        if (on) {
            // Like the device volume at its lowest: nothing plays until it is raised.
            _percent.value = com.music.bitchord.playback.audio.bitperfect.DacVolume.level.value
                ?.let { (it * 100f).roundToInt().coerceIn(0, 100) } ?: 0
            _enabled.value = true
            recompute()
            mirror()
            attach()
        } else {
            detach()
            if (!bitPerfect() || deviceVolumeOnly()) handBack()
            _enabled.value = false
            deviceLinear = 1f
        }
        prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.putInt(KEY_PERCENT, _percent.value)?.apply()
    }

    fun setPercent(value: Int) {
        _percent.value = value.coerceIn(0, _ceiling.value)
        recompute()
        prefs?.edit()?.putInt(KEY_PERCENT, _percent.value)?.apply()
        if (_enabled.value) mirror()
    }

    fun step(delta: Int) = setPercent(_percent.value + delta)

    fun setCeiling(value: Int) {
        _ceiling.value = value.coerceIn(10, 100)
        prefs?.edit()?.putInt(KEY_CEILING, _ceiling.value)?.apply()
        if (_percent.value > _ceiling.value) setPercent(_ceiling.value)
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

    /** Tells the listener the level after a hardware key press. */
    fun announce() {
        val context = appContext ?: return
        toast?.cancel()
        toast = Toast.makeText(context, "volume ${_percent.value}%", Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun recompute() {
        val linear = _percent.value / 100f
        curve = if (_cubic.value) linear * linear * linear else linear * linear
    }

    private fun audio(): AudioManager? = appContext?.getSystemService(AudioManager::class.java)

    /** Moves the device volume to the DVC level: the same percent, never below the first step unless silent. */
    private fun mirror() {
        if (bitPerfect() && !deviceVolumeOnly()) return
        val audio = audio() ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val percent = _percent.value
        val level = if (percent == 0) 0 else ceil(percent / 100f * max).toInt().coerceIn(1, max)
        expectedLevel = level
        deviceLinear = linearOf(audio, level, max)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) }
    }

    /** Leaves the device at the level that sounds like DVC did, for the volume to carry on without it. */
    private fun handBack() {
        val audio = audio() ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cap = (max * _ceiling.value / 100f).roundToInt().coerceIn(1, max)
        val level = if (_percent.value == 0) {
            0
        } else {
            (1..cap).firstOrNull { linearOf(audio, it, max) >= curve } ?: cap
        }
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) }
    }

    /** How much of full volume device [level] lets through, from the device's own table where it has one. */
    private fun linearOf(audio: AudioManager, level: Int, max: Int): Float {
        if (level >= max) return 1f
        if (level <= 0) return 0.00001f
        if (Build.VERSION.SDK_INT >= 28) {
            runCatching {
                val type = outputType(audio)
                val gap = audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, level, type) -
                    audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, max, type)
                if (!gap.isNaN() && !gap.isInfinite()) {
                    return Math.pow(10.0, gap / 20.0).toFloat().coerceIn(0.00001f, 1f)
                }
            }
        }
        val ratio = level / max.toFloat()
        return ratio * ratio
    }

    private fun outputType(audio: AudioManager): Int {
        val devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val order = listOf(
            listOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET),
            listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES),
            listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP),
            listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
        )
        return order.firstNotNullOfOrNull { types -> devices.firstOrNull { it.type in types } }?.type
            ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }

    /** Follows a change made to the device volume from outside the app. */
    private fun attach() {
        val context = appContext ?: return
        if (receiver != null) return
        val created = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!active || intent?.getIntExtra(EXTRA_STREAM, -1) != AudioManager.STREAM_MUSIC) return
                val audio = audio() ?: return
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (max <= 0 || current == expectedLevel) return
                setPercent((current * 100f / max).roundToInt())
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
