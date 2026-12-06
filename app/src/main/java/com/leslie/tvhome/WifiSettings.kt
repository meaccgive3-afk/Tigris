package com.leslie.tvhome

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.Settings

/**
 * In-app Wi-Fi with three operating modes (see Privileged):
 *  - PRIVILEGED (system/priv-app with NETWORK_SETTINGS): full control — toggle, saved networks,
 *    add and forget through WifiManager's classic calls, which stay available to privileged apps.
 *  - ROOT (user-opted-in rooted TV): toggle and a few operations through the `su` shell.
 *  - USER (normal install): status, scan and connect through WifiNetworkSuggestion; the rest opens
 *    the system Wi-Fi screen. Android 10+ removed direct network management for normal apps.
 * Every privileged call is wrapped; a denial falls back instead of crashing.
 */
object WifiSettings {

    data class Network(val ssid: String, val secured: Boolean, val level: Int, val connected: Boolean, val suggested: Boolean, val savedId: Int = -1)
    data class Status(val enabled: Boolean, val ssid: String, val rssi: Int, val linkSpeedMbps: Int, val ip: String)

    private fun mgr(ctx: Context) = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    fun hasLocationPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun status(ctx: Context): Status {
        val w = mgr(ctx)
        if (!w.isWifiEnabled) return Status(false, "", 0, 0, "")
        val i = w.connectionInfo ?: return Status(true, "", 0, 0, "")
        var ssid = ""
        if (hasLocationPermission(ctx)) {
            val raw: String = i.ssid ?: ""
            ssid = raw.trim().removeSurrounding("\"").removeSurrounding("\"")
        }
        val ip = (0..3).joinToString(".") { ((i.ipAddress shr (8 * it)) and 0xFF).toString() }
        return Status(true, if (ssid == "<unknown ssid>") "" else ssid, i.rssi, i.linkSpeed, ip)
    }

    /** Toggle Wi-Fi. Only meaningful in PRIVILEGED or ROOT mode; returns false when it could not. */
    @Suppress("DEPRECATION")
    fun setEnabled(ctx: Context, on: Boolean, mode: PrivilegeMode): Boolean = runCatching {
        when (mode) {
            PrivilegeMode.PRIVILEGED -> mgr(ctx).setWifiEnabled(on)
            PrivilegeMode.ROOT -> Privileged.shell(if (on) "svc wifi enable" else "svc wifi disable") != null
            PrivilegeMode.USER -> false
        }
    }.getOrDefault(false)

    /** Scanned networks, one row per SSID, strongest first. Empty without the location permission. */
    fun networks(ctx: Context): List<Network> {
        if (!hasLocationPermission(ctx)) return emptyList()
        val w = mgr(ctx)
        val current = status(ctx).ssid
        val suggested: List<String> = if (Build.VERSION.SDK_INT >= 29)
            runCatching { w.networkSuggestions.mapNotNull { s -> s.ssid } }.getOrDefault(emptyList()) else emptyList()
        return w.scanResults
            .groupBy { r -> r.SSID.ifBlank { " " } }
            .mapNotNull { (ssid, results) ->
                if (ssid.isBlank()) return@mapNotNull null
                val best = results.maxByOrNull { it.level }!!
                Network(ssid, best.capabilities.contains("WPA") || best.capabilities.contains("WEP"),
                    WifiManager.calculateSignalLevel(best.level, 5), ssid == current, ssid in suggested)
            }
            .sortedWith(compareByDescending<Network> { it.connected }.thenByDescending { it.level })
    }

    fun startScan(ctx: Context): Boolean = runCatching { mgr(ctx).startScan() }.getOrDefault(false)

    /** Saved networks. The full list exists only for privileged apps; user apps see nothing. */
    @Suppress("DEPRECATION")
    fun saved(ctx: Context): List<Network> = runCatching {
        val current = status(ctx).ssid
        mgr(ctx).configuredNetworks?.map {
            Network(it.SSID.removePrefix("\"").removeSuffix("\""), true, 0, it.SSID.contains(current) && current.isNotBlank(), false, it.networkId)
        } ?: emptyList()
    }.getOrDefault(emptyList())

    /** Connect. Privileged/root: create or reuse a saved network. User mode: a network suggestion. */
    @Suppress("DEPRECATION")
    fun connect(ctx: Context, ssid: String, passphrase: String?, wpa3: Boolean, mode: PrivilegeMode): Boolean {
        if (mode != PrivilegeMode.USER) {
            val ok = runCatching {
                val w = mgr(ctx)
                val conf = WifiConfiguration()
                conf.SSID = "\"$ssid\""
                if (passphrase == null) conf.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                else { conf.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK); conf.preSharedKey = "\"$passphrase\"" }
                val id = w.addNetwork(conf)
                if (id == -1) return@runCatching false
                w.disconnect(); w.enableNetwork(id, true); w.reconnect()
                true
            }.getOrDefault(false)
            if (ok) return true
            // Fall through to the suggestion path when the privileged call was denied.
        }
        if (Build.VERSION.SDK_INT < 29) return false
        val b = WifiNetworkSuggestion.Builder().setSsid(ssid)
        if (passphrase != null) if (wpa3) b.setWpa3Passphrase(passphrase) else b.setWpa2Passphrase(passphrase)
        return runCatching { mgr(ctx).addNetworkSuggestions(listOf(b.build())) == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS }.getOrDefault(false)
    }

    /** Forget. Privileged: a saved network id. Any mode: a network we suggested. */
    @Suppress("DEPRECATION")
    fun forget(ctx: Context, ssid: String, savedId: Int) {
        if (savedId >= 0) runCatching { mgr(ctx).removeNetwork(savedId) }
        if (Build.VERSION.SDK_INT >= 29) {
            val w = mgr(ctx)
            runCatching { w.removeNetworkSuggestions(w.networkSuggestions.filter { it.ssid == ssid }) }
        }
    }

    /** Signal strength as 0..4 bars for the row icon. */
    fun bars(rssi: Int): Int = when {
        rssi >= -55 -> 4; rssi >= -66 -> 3; rssi >= -77 -> 2; rssi >= -88 -> 1; else -> 0
    }

    fun openSystemWifi(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
