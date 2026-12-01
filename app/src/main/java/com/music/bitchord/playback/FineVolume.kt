package com.music.bitchord.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"

    private var prefs: android.content.SharedPreferences? = null
    private var appContext: Context? = null
    private var toast: Toast? = null
    private var receiver: BroadcastReceiver? = null

    private val _percent = MutableStateFlow(100)
    val percent: StateFlow<Int> = _percent.asStateFlow()

    private val _enabled = MutableStateFlow(false)

    /** Whether DVC is on. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** The linear gain the audio chain applies. Read on the audio thread. */
    @Volatile
    var gain: Float = 1f
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        val saved = appContext!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = saved
        _percent.value = saved.getInt(KEY_PERCENT, 100).coerceIn(0, 100)
        _enabled.value = saved.getBoolean(KEY_ENABLED, false)
        recompute()
        if (_enabled.value) {
            attach()
            pinDevice()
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
                    _percent.value = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).roundToInt().coerceIn(0, 100)
                }
            }
            _enabled.value = true
            recompute()
            pinDevice()
            attach()
        } else {
            detach()
            _enabled.value = false
            // Hand the level back to the device volume.
            if (audio != null) {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                runCatching {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (_percent.value / 100f * max).roundToInt(), 0)
                }
            }
            recompute()
        }
        prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.putInt(KEY_PERCENT, _percent.value)?.apply()
    }

    fun setPercent(value: Int) {
        _percent.value = value.coerceIn(0, 100)
        recompute()
        prefs?.edit()?.putInt(KEY_PERCENT, _percent.value)?.apply()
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
        gain = if (_enabled.value) linear * linear else 1f
    }

    private fun audio(): AudioManager? = appContext?.getSystemService(AudioManager::class.java)

    private fun pinDevice() {
        val audio = audio() ?: return
        runCatching {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
        }
    }

    /** Follows a change made to the device volume from outside the app. */
    private fun attach() {
        val context = appContext ?: return
        if (receiver != null) return
        val created = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!_enabled.value || intent?.getIntExtra(EXTRA_STREAM, -1) != AudioManager.STREAM_MUSIC) return
                val audio = audio() ?: return
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (max <= 0 || current >= max) return
                setPercent((current * 100f / max).roundToInt())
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
