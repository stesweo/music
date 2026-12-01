package com.music.bitchord.playback

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Direct volume control: a level in whole percent, 0 to 100, applied as a gain
 * inside the app's own audio chain instead of Android's coarse volume steps.
 *
 * 100% leaves the audio untouched. Below that the level follows a squared
 * curve, so each percent feels about the same size to the ear, and 1% is a
 * whisper rather than a rounding error. It sits on top of the system volume:
 * set that where you want the top of the range to be.
 */
object FineVolume {

    private const val PREFS = "fine_volume"
    private const val KEY_PERCENT = "percent"
    private const val KEY_KEYS = "volume_keys"

    private var prefs: android.content.SharedPreferences? = null
    private var appContext: Context? = null
    private var toast: Toast? = null

    private val _percent = MutableStateFlow(100)
    val percent: StateFlow<Int> = _percent.asStateFlow()

    private val _keys = MutableStateFlow(false)

    /** Whether the hardware volume keys move this level, one percent at a time. */
    val keys: StateFlow<Boolean> = _keys.asStateFlow()

    /** The linear gain the audio chain applies. Read on the audio thread. */
    @Volatile
    var gain: Float = 1f
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        val saved = appContext!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = saved
        apply(saved.getInt(KEY_PERCENT, 100), persist = false)
        _keys.value = saved.getBoolean(KEY_KEYS, false)
    }

    fun setPercent(value: Int) = apply(value, persist = true)

    fun step(delta: Int) = apply(_percent.value + delta, persist = true)

    fun setKeys(on: Boolean) {
        _keys.value = on
        prefs?.edit()?.putBoolean(KEY_KEYS, on)?.apply()
    }

    /** Tells the listener the level after a hardware key press. */
    fun announce() {
        val context = appContext ?: return
        toast?.cancel()
        toast = Toast.makeText(context, "Volume ${_percent.value}%", Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun apply(value: Int, persist: Boolean) {
        val clamped = value.coerceIn(0, 100)
        _percent.value = clamped
        val linear = clamped / 100f
        gain = linear * linear
        if (persist) prefs?.edit()?.putInt(KEY_PERCENT, clamped)?.apply()
    }
}
