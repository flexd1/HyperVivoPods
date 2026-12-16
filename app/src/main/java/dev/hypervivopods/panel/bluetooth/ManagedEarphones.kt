package dev.hypervivopods.panel.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import dev.hypervivopods.panel.pods.VivoModelRegistry

internal val earphoneProfiles = listOf(
    BluetoothProfile.A2DP,
    BluetoothProfile.HEADSET,
)

/** vivo / iQOO TWS earbuds (vivo GAIA-over-RFCOMM protocol). */
internal fun isVivoEarphoneName(name: String?): Boolean = VivoModelRegistry.isVivoName(name)

internal fun isManagedEarphoneName(context: Context?, name: String?): Boolean =
    isVivoEarphoneName(name)

@SuppressLint("MissingPermission")
internal fun queryConnectedEarphones(
    context: Context,
    profile: Int,
    onResult: (List<BluetoothDevice>) -> Unit,
): Boolean {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
    return runCatching {
        adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val devices = try {
                    proxy.connectedDevices
                } catch (error: SecurityException) {
                    Log.w("HyperVivoPods", "Could not read connected Bluetooth devices", error)
                    emptyList()
                } finally {
                    adapter.closeProfileProxy(profile, proxy)
                }
                onResult(devices)
            }

            override fun onServiceDisconnected(profile: Int) = Unit
        }, profile)
    }.getOrDefault(false)
}
