package com.offlineradar.app.core.network

import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.LocationManager
import android.net.wifi.WifiManager

data class DeviceReadiness(
    val isLocationEnabled: Boolean,
    val isWifiEnabled: Boolean,
    val isBluetoothEnabled: Boolean
) {
    val isAllReady: Boolean
        get() = isLocationEnabled && isWifiEnabled && isBluetoothEnabled
}

object DeviceReadinessChecker {
    fun check(context: Context): DeviceReadiness {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val gpsEnabled = runCatching {
            locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true ||
                locationManager?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true
        }.getOrDefault(false)

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiEnabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btEnabled = runCatching { btManager?.adapter?.isEnabled == true }.getOrDefault(false)

        return DeviceReadiness(
            isLocationEnabled = gpsEnabled,
            isWifiEnabled = wifiEnabled,
            isBluetoothEnabled = btEnabled
        )
    }
}
