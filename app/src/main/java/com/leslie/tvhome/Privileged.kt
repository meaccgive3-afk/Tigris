package com.leslie.tvhome

import android.content.Context
import android.content.pm.ApplicationInfo
import java.util.concurrent.TimeUnit

/**
 * Two extra operating modes beyond a normal user app:
 *  - PRIVILEGED: installed as a system/priv-app with the permission allowlist (NETWORK_SETTINGS),
 *    unlocking full Wi-Fi control through the regular WifiManager calls.
 *  - ROOT: the user rooted the TV and opted in; a few operations go through a `su` shell.
 * Every privileged call is wrapped and reported; nothing here may crash a user-app install.
 */
enum class PrivilegeMode { USER, PRIVILEGED, ROOT }

object Privileged {
    fun detect(ctx: Context, prefs: Prefs): PrivilegeMode {
        val system = ctx.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        if (system && runCatching {
                ctx.checkSelfPermission("android.permission.NETWORK_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)) return PrivilegeMode.PRIVILEGED
        if (prefs.rootMode && suPresent()) return PrivilegeMode.ROOT
        return PrivilegeMode.USER
    }

    /** Presence check only: no `su` execution here, so no root prompt appears just by opening settings. */
    fun suPresent(): Boolean = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/magisk/su", "/apex/com.android.art/bin/su").any { java.io.File(it).exists() }

    /** Run a root shell command; null on any failure. Never throws. */
    fun shell(command: String): String? = runCatching {
        val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(12, TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
        if (p.exitValue() != 0) null else out
    }.getOrNull()
}
