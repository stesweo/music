package com.music.bitchord.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether the device has a network to reach the lyric providers over.
 *
 * Lyrics use it to choose where they come from: the providers while there is a
 * connection, and the words already inside a downloaded file only once there is
 * none. See `MainViewModel.loadLyrics`.
 *
 * A loss is confirmed after [LOSS_GRACE_MS] before it is reported. Moving from
 * Wi-Fi to mobile data drops the default network for a moment and brings the
 * next one straight back; reporting that gap would blank the lyrics on screen
 * and look them up again for nothing.
 */
object Connectivity {

    private const val LOSS_GRACE_MS = 1_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _online = MutableStateFlow(true)

    /** True while the device has a network that claims internet access. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    @Volatile
    private var started = false
    private var lossJob: Job? = null

    /** Safe to call repeatedly; only the first call registers anything. */
    fun start(context: Context) {
        if (started) return
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        started = true
        _online.value = isConnected(manager)
        runCatching {
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = report(manager, true)

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    report(manager, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))

                override fun onLost(network: Network) = report(manager, false)
            })
        }.onFailure { started = false }
    }

    private fun report(manager: ConnectivityManager, connected: Boolean) {
        lossJob?.cancel()
        if (connected) {
            _online.value = true
            return
        }
        lossJob = scope.launch {
            delay(LOSS_GRACE_MS)
            // Look again rather than trust the callback that started the wait:
            // the replacement network may already be the active one.
            _online.value = isConnected(manager)
        }
    }

    private fun isConnected(manager: ConnectivityManager): Boolean {
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
