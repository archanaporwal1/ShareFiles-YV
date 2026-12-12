package com.example.network.hotspot

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LocalHotspotInfo(
    val isActive: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val hostIp: String = "192.168.43.1",
    val error: String? = null
)

class HotspotManager(private val context: Context) {
    private val _hotspotInfo = MutableStateFlow(LocalHotspotInfo())
    val hotspotInfo: StateFlow<LocalHotspotInfo> = _hotspotInfo.asStateFlow()

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    @SuppressLint("MissingPermission")
    fun startLocalHotspot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            _hotspotInfo.value = LocalHotspotInfo(error = "Local-only hotspot requires Android 8.0+")
            return
        }
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager == null) {
            _hotspotInfo.value = LocalHotspotInfo(error = "Wi-Fi service unavailable")
            return
        }

        stopLocalHotspot()
        try {
            wifiManager.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation?) {
                    reservation = res
                    val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        res?.softApConfiguration?.ssid ?: "ShareFiles-YV"
                    } else {
                        @Suppress("DEPRECATION")
                        res?.wifiConfiguration?.SSID ?: "ShareFiles-YV"
                    }
                    val pass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        res?.softApConfiguration?.passphrase ?: ""
                    } else {
                        @Suppress("DEPRECATION")
                        res?.wifiConfiguration?.preSharedKey ?: ""
                    }
                    _hotspotInfo.value = LocalHotspotInfo(
                        isActive = true,
                        ssid = ssid,
                        passphrase = pass,
                        hostIp = "192.168.43.1",
                        error = null
                    )
                }

                override fun onFailed(reason: Int) {
                    val msg = when (reason) {
                        ERROR_TETHERING_DISALLOWED -> "Hotspot disabled by device policy"
                        ERROR_INCOMPATIBLE_MODE -> "Turn off existing Wi-Fi Hotspot first"
                        else -> "Unable to start local hotspot (code $reason)"
                    }
                    _hotspotInfo.value = LocalHotspotInfo(error = msg)
                }

                override fun onStopped() {
                    reservation = null
                    _hotspotInfo.value = LocalHotspotInfo()
                }
            }, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) {
            _hotspotInfo.value = LocalHotspotInfo(error = "Nearby Wi-Fi permission required for hotspot")
        } catch (e: Exception) {
            _hotspotInfo.value = LocalHotspotInfo(error = e.message ?: "Hotspot failed")
        }
    }

    fun stopLocalHotspot() {
        try {
            reservation?.close()
        } catch (_: Exception) { }
        reservation = null
        _hotspotInfo.value = LocalHotspotInfo()
    }
}
