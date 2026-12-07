package com.leslie.tvhome.cloud

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.HandlerThread
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Secure WebSocket link to salOS Cloud. One handler thread owns the connection state; commands run
 * on a separate single worker so a slow command never blocks pings or the launcher UI thread.
 * Everything is HTTPS/WSS only.
 */
class CloudClient(private val ctx: Context) {
    enum class State { DISABLED, UNPAIRED, PAIRING, CONNECTING, CONNECTED, WAITING }

    @Volatile var state = State.DISABLED; private set
    @Volatile var pairCode: String? = null; private set
    @Volatile var pairUrl: String? = null; private set
    @Volatile var retryInMs: Long = 0; private set
    @Volatile var lastError: String? = null; private set

    private val store = CloudStore(ctx)
    private val controller = CloudController(ctx)
    private val thread = HandlerThread("salos-cloud").apply { start() }
    private val h = Handler(thread.looper)
    private val commands = Executors.newSingleThreadExecutor()
    private val backoff = Backoff()
    private val http = OkHttpClient.Builder()
        .pingInterval(30, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // WebSocket: pings detect a dead link
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private var ws: WebSocket? = null
    private var connectedAt = 0L
    private var running = false
    private var pairSecret: String? = null
    private var lastSent: Map<String, String> = emptyMap()
    private val seenCommands = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Boolean>?) = size > 128
    }
    /** Set by the settings page while it is on screen; cleared when it closes. */
    @Volatile var uiListener: (() -> Unit)? = null
    private fun changed() { runCatching { uiListener?.invoke() } }

    private val system = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { h.post { syncStates(false) } }
    }
    private val net = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { h.post { if (running && state == State.WAITING) { h.removeCallbacks(connectRun); h.post(connectRun) } } }
    }

    private val connectRun = Runnable { connect() }
    private val pollRun = object : Runnable { override fun run() { pollPairing() } }
    private val stateTick = object : Runnable {
        override fun run() { if (state == State.CONNECTED) { syncStates(false); h.postDelayed(this, 60_000) } }
    }

    // ---- lifecycle ----

    fun start() = h.post {
        if (running) return@post
        if (!store.enabled) { state = State.DISABLED; changed(); return@post }
        running = true
        val f = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION"); addAction("android.media.STREAM_MUTE_CHANGED_ACTION")
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
        }
        runCatching { ctx.applicationContext.registerReceiver(system, f) }
        runCatching { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).registerDefaultNetworkCallback(net) }
        if (store.hasToken()) connect() else { state = State.UNPAIRED; changed() }
    }

    fun stop() = h.post {
        running = false
        h.removeCallbacksAndMessages(null)
        ws?.close(1000, "stop"); ws = null
        runCatching { ctx.applicationContext.unregisterReceiver(system) }
        runCatching { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(net) }
        state = if (store.enabled) State.UNPAIRED else State.DISABLED
        changed()
    }

    fun reconnectNow() = h.post {
        if (!running) { start(); return@post }
        h.removeCallbacks(connectRun)
        ws?.cancel(); ws = null
        backoff.reset()
        if (store.hasToken()) connect() else beginPairing()
    }

    fun unlink() = h.post {
        ws?.close(1000, "unlinked"); ws = null
        store.clearToken(); pairCode = null; pairSecret = null
        state = State.UNPAIRED; changed()
    }

    // ---- pairing ----

    fun beginPairing() = h.post {
        h.removeCallbacks(pollRun)
        state = State.PAIRING; lastError = null; changed()
        val body = JSONObject().put("name", "salOS TV").toString().toRequestBody(JSON)
        call(Request.Builder().url(store.serverUrl + "/tv/pair/start").post(body).build()) { code, text ->
            if (code == 200) {
                val j = JSONObject(text)
                pairCode = j.getString("code"); pairSecret = j.getString("pairSecret"); pairUrl = j.optString("approveUrl")
                changed(); h.postDelayed(pollRun, 3_000)
            } else fail("Pairing could not start ($code)")
        }
    }

    private fun pollPairing() {
        val secret = pairSecret ?: return
        val code = pairCode ?: return
        if (state != State.PAIRING) return
        val body = JSONObject().put("code", code).put("pairSecret", secret).toString().toRequestBody(JSON)
        call(Request.Builder().url(store.serverUrl + "/tv/pair/status").post(body).build()) { http, text ->
            val status = runCatching { JSONObject(text).optString("status") }.getOrDefault("")
            when {
                http == 200 && status == "approved" -> {
                    val j = JSONObject(text)
                    store.saveToken(j.getString("deviceToken")); store.saveDeviceId(j.optString("deviceId", CloudStore.DEFAULT_DEVICE_ID))
                    pairCode = null; pairSecret = null; backoff.reset(); connect()
                }
                http == 200 && status == "pending" -> h.postDelayed(pollRun, 3_000)
                else -> { pairCode = null; pairSecret = null; fail("Pairing code expired. Press Pair again."); state = State.UNPAIRED; changed() }
            }
        }
    }

    // ---- connection ----

    private fun connect() {
        if (!running || !store.enabled) return
        val token = store.token()
        if (token == null) { state = State.UNPAIRED; changed(); return }
        state = State.CONNECTING; changed()
        val url = store.serverUrl.replaceFirst("https://", "wss://") + "/tv/connect"
        require(url.startsWith("wss://")) { "salOS Cloud only uses wss" }
        ws = http.newWebSocket(Request.Builder().url(url).header("Authorization", "Bearer $token").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = h.post {
                connectedAt = System.currentTimeMillis(); lastError = null; state = State.CONNECTED; lastSent = emptyMap(); store.lastError = null
                webSocket.send(JSONObject().put("t", "hello").put("appVersion", (runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""))
                    .put("supported", JSONArray(controller.supported())).put("states", JSONArray()).toString())
                syncStates(true); h.postDelayed(stateTick, 60_000); changed()
            }.let { }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (m.optString("t")) {
                    "hello_ack" -> h.post { store.linkedToSmartThings = m.optBoolean("stLinked", false); changed() }
                    "cmd" -> commands.execute { handleCommand(webSocket, m) }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { h.post { lost(webSocket, "closed $code") } }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val http = response?.code
                h.post {
                    if (http == 401) { store.clearToken(); lastError = "This TV was unlinked on the server. Pair again."; state = State.UNPAIRED; ws = null; changed() }
                    else lost(webSocket, if (http != null) "HTTP $http" else "network error")
                }
            }
        })
    }

    private fun lost(socket: WebSocket, why: String) {
        if (socket !== ws && ws != null) return
        ws = null
        h.removeCallbacks(stateTick)
        if (!running || !store.enabled) return
        // A link that lasted a while was healthy: start the backoff over.
        if (connectedAt > 0 && System.currentTimeMillis() - connectedAt > 30_000) backoff.reset()
        connectedAt = 0
        val d = backoff.nextDelayMs()
        retryInMs = d; state = State.WAITING; lastError = why; store.lastError = why; changed()
        h.postDelayed(connectRun, d)
    }

    // ---- commands and state ----

    private fun handleCommand(socket: WebSocket, m: JSONObject) {
        val id = m.optString("id")
        val result = JSONObject().put("t", "result").put("id", id)
        synchronized(seenCommands) {
            if (id.isEmpty() || seenCommands.containsKey(id)) return // replay or malformed: never run twice
            seenCommands[id] = true
        }
        val deadline = m.optLong("deadline", 0)
        if (deadline > 0 && System.currentTimeMillis() > deadline + 2_000) {
            socket.send(result.put("ok", false).put("error", "timeout").toString()); return
        }
        val r = controller.execute(m.optString("capability"), m.optString("command"), m.optJSONArray("args") ?: JSONArray())
        result.put("ok", r.ok)
        if (!r.ok) result.put("error", r.error ?: "failed").put("detail", r.detail ?: "")
        // Report what the TV looks like now, so SmartThings shows the real state, not the requested one.
        result.put("states", JSONArray(controller.states()))
        socket.send(result.toString())
    }

    private fun syncStates(all: Boolean) {
        val socket = ws ?: return
        if (state != State.CONNECTED) return
        Thread {
            val now = controller.states()
            val key = { o: JSONObject -> o.getString("capability") + "." + o.getString("attribute") }
            val changedRows = now.filter { all || lastSent[key(it)] != it.get("value").toString() }
            if (changedRows.isEmpty()) return@Thread
            h.post {
                lastSent = lastSent + changedRows.associate { key(it) to it.get("value").toString() }
                socket.send(JSONObject().put("t", "state").put("states", JSONArray(changedRows)).toString())
            }
        }.start()
    }

    // ---- helpers ----

    private fun fail(msg: String) { lastError = msg; store.lastError = msg; changed() }

    private fun call(req: Request, done: (Int, String) -> Unit) {
        require(req.url.isHttps) { "salOS Cloud only uses https" }
        http.newCall(req).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) { h.post { fail("No connection to salOS Cloud"); if (state == State.PAIRING) h.postDelayed(pollRun, 5_000) } }
            override fun onResponse(call: okhttp3.Call, response: Response) {
                val text = response.use { it.body?.string().orEmpty() }
                h.post { done(response.code, text) }
            }
        })
    }

    companion object { private val JSON = "application/json; charset=utf-8".toMediaType() }
}
