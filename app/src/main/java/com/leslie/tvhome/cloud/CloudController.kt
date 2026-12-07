package com.leslie.tvhome.cloud

import android.content.Context
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import android.widget.Toast
import com.leslie.tvhome.Prefs
import com.leslie.tvhome.Privileged
import com.leslie.tvhome.PrivilegeMode
import com.leslie.tvhome.tv.TvControls
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runs SmartThings commands on this TV with the APIs a normal app has, and reports what really
 * happened. A command this build cannot do is not in [supported] and answers "unsupported";
 * nothing here pretends to succeed.
 */
class CloudController(private val ctx: Context) {
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val main = Handler(Looper.getMainLooper())
    private val store = CloudStore(ctx)
    private val tv by lazy { TvControls(ctx) }

    class Result(val ok: Boolean, val error: String? = null, val detail: String? = null)

    private fun mode(): PrivilegeMode = runCatching { Privileged.detect(ctx, Prefs(ctx)) }.getOrDefault(PrivilegeMode.USER)

    /** "capability.command" strings this TV can really run right now. */
    fun supported(): List<String> {
        val s = mutableListOf(
            "switch.on",
            "audioVolume.setVolume", "audioVolume.volumeUp", "audioVolume.volumeDown",
            "audioMute.setMute", "audioMute.mute", "audioMute.unmute",
            "mediaPlayback.play", "mediaPlayback.pause", "mediaPlayback.stop", "mediaPlayback.fastForward", "mediaPlayback.rewind",
            "mediaTrackControl.nextTrack", "mediaTrackControl.previousTrack",
            "notification.deviceNotification",
        )
        if (store.allowPowerOff) s += "switch.off"
        if (runCatching { tv.inputs().isNotEmpty() }.getOrDefault(false)) s += "mediaInputSource.setInputSource"
        // Injecting remote keys into other apps needs system rights; only the opt-in root mode has them.
        if (mode() == PrivilegeMode.ROOT) s += "keypadInput.sendKey"
        // Not offered on this build: tvChannel, audioNotification, mediaPlaybackRepeat, mediaPlaybackShuffle.
        return s
    }

    /** Current device state as {capability, attribute, value} rows. Call off the main thread. */
    fun states(): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        fun add(c: String, a: String, v: Any?, unit: String? = null) {
            out += JSONObject().put("capability", c).put("attribute", a).put("value", v).apply { if (unit != null) put("unit", unit) }
        }
        add("switch", "switch", if (power.isInteractive) "on" else "off")
        runCatching { tv.volume() }.getOrNull()?.let { l ->
            val span = (l.max - l.min).coerceAtLeast(1)
            add("audioVolume", "volume", ((l.value - l.min) * 100f / span).toInt().coerceIn(0, 100), "%")
        }
        add("audioMute", "mute", if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) "muted" else "unmuted")
        runCatching { tv.inputs() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { list ->
            add("mediaInputSource", "supportedInputSources", JSONArray(list.map { it.name }))
            val cur = runCatching { tv.currentInput() }.getOrNull()
            list.firstOrNull { it.uri == cur }?.let { add("mediaInputSource", "inputSource", it.name) }
        }
        add("mediaPlayback", "playbackStatus", if (audio.isMusicActive) "playing" else "paused")
        add("mediaPlayback", "supportedPlaybackCommands", JSONArray(listOf("play", "pause", "stop", "fastForward", "rewind")))
        add("mediaTrackControl", "supportedTrackControlCommands", JSONArray(listOf("nextTrack", "previousTrack")))
        if (mode() == PrivilegeMode.ROOT) add("keypadInput", "supportedKeyCodes", JSONArray(KEY_MAP.keys.toList()))
        runCatching {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val rssi = wm.connectionInfo?.rssi
            if (rssi != null && rssi > -127) {
                add("signalStrength", "rssi", rssi, "dBm")
                add("signalStrength", "lqi", WifiManager.calculateSignalLevel(rssi, 101))
            }
        }
        return out
    }

    fun execute(capability: String, command: String, args: JSONArray): Result = try {
        when ("$capability.$command") {
            "switch.on" -> wake()
            "switch.off" -> sleep()
            "audioVolume.setVolume" -> setVolume(args.optInt(0, -1))
            "audioVolume.volumeUp" -> adjust(AudioManager.ADJUST_RAISE)
            "audioVolume.volumeDown" -> adjust(AudioManager.ADJUST_LOWER)
            "audioMute.setMute" -> mute(args.optString(0) == "muted")
            "audioMute.mute" -> mute(true)
            "audioMute.unmute" -> mute(false)
            "mediaInputSource.setInputSource" -> setInput(args.optString(0))
            "mediaPlayback.play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            "mediaPlayback.pause" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "mediaPlayback.stop" -> mediaKey(KeyEvent.KEYCODE_MEDIA_STOP)
            "mediaPlayback.fastForward" -> mediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            "mediaPlayback.rewind" -> mediaKey(KeyEvent.KEYCODE_MEDIA_REWIND)
            "mediaTrackControl.nextTrack" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            "mediaTrackControl.previousTrack" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "notification.deviceNotification" -> notify(args.optString(0))
            "keypadInput.sendKey" -> sendKey(args.optString(0))
            else -> Result(false, "unsupported", "$capability.$command is not available on this TV")
        }
    } catch (e: SecurityException) {
        Result(false, "unsupported", "permission denied")
    } catch (e: Exception) {
        Result(false, "failed", e.javaClass.simpleName)
    }

    @Suppress("DEPRECATION")
    private fun wake(): Result {
        if (power.isInteractive) return Result(true)
        val wl = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "salos:cloud-wake")
        wl.acquire(3_000)
        Thread.sleep(400)
        return if (power.isInteractive) Result(true) else Result(false, "failed", "screen did not wake")
    }

    private fun sleep(): Result {
        if (!store.allowPowerOff) return Result(false, "unsupported", "power off is disabled in salOS Cloud settings")
        if (mode() != PrivilegeMode.ROOT) return Result(false, "unsupported", "putting the TV to sleep needs root or system rights")
        Privileged.shell("input keyevent KEYCODE_SLEEP") ?: return Result(false, "failed", "sleep command failed")
        return Result(true)
    }

    private fun setVolume(percent: Int): Result {
        if (percent !in 0..100) return Result(false, "range", "volume must be 0 to 100")
        val l = tv.volume() ?: return Result(false, "unsupported", "volume is not readable")
        val target = l.min + Math.round((l.max - l.min) * percent / 100f)
        return if (tv.setVolume(l.target, target)) Result(true) else Result(false, "failed", "volume not applied")
    }

    private fun adjust(dir: Int): Result {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        return Result(true)
    }

    private fun mute(on: Boolean): Result {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
        return if (audio.isStreamMute(AudioManager.STREAM_MUSIC) == on) Result(true) else Result(false, "failed", "mute state did not change")
    }

    private fun setInput(name: String): Result {
        val i = tv.inputs().firstOrNull { it.name == name || it.title == name } ?: return Result(false, "range", "unknown input")
        tv.setInput(i)
        return Result(true)
    }

    private fun mediaKey(code: Int): Result {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        Thread.sleep(250)
        return Result(true)
    }

    private fun notify(text: String): Result {
        if (text.isBlank()) return Result(false, "range", "empty notification")
        main.post { Toast.makeText(ctx.applicationContext, text.take(200), Toast.LENGTH_LONG).show() }
        return Result(true)
    }

    private fun sendKey(key: String): Result {
        if (mode() != PrivilegeMode.ROOT) return Result(false, "unsupported", "remote keys need root or system rights")
        val code = KEY_MAP[key] ?: return Result(false, "range", "unknown key")
        Privileged.shell("input keyevent $code") ?: return Result(false, "failed", "key injection failed")
        return Result(true)
    }

    companion object {
        val KEY_MAP: Map<String, Int> = mapOf(
            "UP" to KeyEvent.KEYCODE_DPAD_UP, "DOWN" to KeyEvent.KEYCODE_DPAD_DOWN, "LEFT" to KeyEvent.KEYCODE_DPAD_LEFT,
            "RIGHT" to KeyEvent.KEYCODE_DPAD_RIGHT, "SELECT" to KeyEvent.KEYCODE_DPAD_CENTER, "BACK" to KeyEvent.KEYCODE_BACK,
            "EXIT" to KeyEvent.KEYCODE_ESCAPE, "MENU" to KeyEvent.KEYCODE_MENU, "SETTINGS" to KeyEvent.KEYCODE_SETTINGS,
            "HOME" to KeyEvent.KEYCODE_HOME,
        ) + (0..9).associate { "NUMBER$it" to (KeyEvent.KEYCODE_0 + it) }
    }
}
