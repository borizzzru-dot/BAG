package app.bag.messenger.net

import app.bag.messenger.data.normalizeServerUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.random.Random

enum class ConnState { OFFLINE, CONNECTING, ONLINE }

class Signaling(private val scope: CoroutineScope) {
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val queue = Channel<Pair<Long, JSONObject>>(512)
    @Volatile private var generation = 0L
    val events = queue.receiveAsFlow().filter { it.first == generation }.map { it.second }
    private val _state = MutableStateFlow(ConnState.OFFLINE)
    val state: StateFlow<ConnState> = _state
    @Volatile private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    @Volatile private var running = false
    private var url = ""
    private var hello: JSONObject? = null
    private var attempt = 0
    @Volatile var lastError: String? = null
    @Volatile var durableAck: Boolean = false
        private set

    fun start(serverUrl: String, id: String, name: String, token: String, device: String = "", pub: String = "", push: String = "", hideOnline: Boolean = false, storyViews: Boolean = true, storyAudience: String = "public", storyContacts: List<String> = emptyList()) {
        startRaw(serverUrl, JSONObject().put("type", "hello").put("id", id).put("name", name).put("token", token)
            .put("device", device).put("pub", pub).put("durableAck", true).put("hideOnline", hideOnline).put("storyViews", storyViews).put("storyAudience", storyAudience).put("storyContacts", org.json.JSONArray(storyContacts))
            .apply { if (push.isNotBlank()) put("fcm", push) })
    }

    @Synchronized fun startRaw(serverUrl: String, first: JSONObject) {
        stop()
        running = true
        attempt = 0
        lastError = null
        url = normalizeServerUrl(serverUrl)
        hello = JSONObject(first.toString())
        connect()
    }

    @Synchronized fun stop() {
        generation++
        running = false
        reconnectJob?.cancel()
        socket?.close(1000, "bye")
        socket = null
        durableAck = false
        _state.value = ConnState.OFFLINE
    }

    @Synchronized fun send(obj: JSONObject): Boolean = _state.value == ConnState.ONLINE && socket?.send(obj.toString()) == true

    @Synchronized private fun emit(g: Long, msg: JSONObject) {
        if (g != generation) return
        if (queue.trySend(g to msg).isFailure) {
            lastError = "Переполнена очередь сообщений, повторное подключение"
            socket?.cancel() // negotiated durable server will replay unacknowledged envelopes
        }
    }

    @Synchronized private fun connect() {
        if (!running) return
        val g = ++generation
        val first = hello?.toString() ?: return
        _state.value = ConnState.CONNECTING
        val request = try {
            require(url.startsWith("wss://"))
            Request.Builder().url(url).build()
        } catch (e: IllegalArgumentException) {
            _state.value = ConnState.OFFLINE
            emit(g, JSONObject().put("type", "error").put("code", "bad-url"))
            return
        }
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(this@Signaling) {
                    if (g != generation || webSocket != socket) { webSocket.close(1000, "stale"); return }
                    webSocket.send(first)
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > 4_000_000) { webSocket.cancel(); return }
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                synchronized(this@Signaling) {
                    if (g != generation || webSocket != socket) return
                    if (msg.optString("type") == "hello-ok") {
                        attempt = 0
                        durableAck = msg.optBoolean("durableAck")
                        _state.value = ConnState.ONLINE
                    }
                    emit(g, msg)
                }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(this@Signaling) {
                    if (g != generation || webSocket != socket) return
                    if (code == 4000 || code == 4001) {
                        running = false
                        emit(g, JSONObject().put("type", if (code == 4000) "replaced" else "revoked"))
                    }
                    lost(g, webSocket)
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                synchronized(this@Signaling) {
                    if (g != generation || webSocket != socket) return
                    lastError = response?.let { "HTTP ${it.code}" } ?: (t.message ?: t.javaClass.simpleName)
                    lost(g, webSocket)
                }
            }
        })
    }

    @Synchronized private fun lost(g: Long, ws: WebSocket) {
        if (g != generation || ws != socket) return
        socket = null
        durableAck = false
        _state.value = ConnState.OFFLINE
        emit(g, JSONObject().put("type", "disconnected"))
        if (!running) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val wait = minOf(30_000L, 1_000L shl minOf(attempt, 5))
            attempt++
            delay(wait + Random.nextLong(0, 351))
            synchronized(this@Signaling) { if (g == generation && running) connect() }
        }
    }
}
