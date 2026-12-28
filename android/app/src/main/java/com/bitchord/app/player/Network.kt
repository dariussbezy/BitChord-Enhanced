package com.bitchord.app.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.data.Prefs
import com.music.bitchord.data.innertube.StreamDownloadBridge
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** What the phone is connected through. */
object NetworkState {
    var connected by mutableStateOf(true); private set
    var metered by mutableStateOf(false); private set
    var changes = 0; private set
    private var path: String? = null

    fun start(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        val scope = MainScope()
        fun look() {
            val network = manager.activeNetwork
            val can = network?.let(manager::getNetworkCapabilities)
            val on = can?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val costs = on && !can!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val now = network?.toString().orEmpty()
            scope.launch {
                val was = connected
                connected = on
                metered = costs
                AppSettings.setMeteredConnection(costs)
                StreamDownloadBridge.networkStatus(on)
                if (path != null && path != now) {
                    changes++
                    if (on && was) StreamDownloadBridge.networkChanged()
                }
                path = now
            }
        }
        look()
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = look()
            override fun onLost(network: Network) = look()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = look()
        })
    }

    val maxKbps: Int get() = AppSettings.effectiveAudioQuality(metered).maxKbps
    val canvasAllowed: Boolean get() = Prefs.bool("animated_canvas", true) && (!metered || Prefs.bool("canvas_over_cellular"))

    var offline: Boolean
        get() = Prefs.bool("offline_playback")
        set(value) = Prefs.put("offline_playback", value)
}
