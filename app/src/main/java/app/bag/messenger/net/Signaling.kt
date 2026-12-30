package app.bag.messenger.net

import app.bag.messenger.i18n.tr

import app.bag.messenger.data.normalizeServerUrl
import app.bag.messenger.data.sameServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
internal enum class FrameSendResult { SENT, RETRY, TOO_LARGE }

// 5 MiB file -> nested base64/AES-GCM -> ~9.32 MB JSON envelope.
// The server's hard frame limit is 10 MiB, with a bounded routing envelope.
internal const val LEGACY_SERVER_FRAME_BYTES = 6 * 1024 * 1024
internal const val MAX_SERVER_FRAME_BYTES = 10 * 1024 * 1024
internal const val MAX_SIGNAL_FRAME_CHARS = MAX_SERVER_FRAME_BYTES + 64 * 1024
internal fun fitsSignalFrame(text: String): Boolean = text.length <= MAX_SIGNAL_FRAME_CHARS
private fun wireBytes(text: String): Int =
    if (text.all { it.code < 128 }) text.length else text.toByteArray(Charsets.UTF_8).size
internal fun fitsOutgoingFrame(text: String, limit: Int): Boolean =
    text.length <= limit && wireBytes(text) <= limit
internal fun negotiatedFrameLimit(advertised: Int): Int =
    if (advertised in 1024..MAX_SERVER_FRAME_BYTES) advertised else LEGACY_SERVER_FRAME_BYTES
// OkHttp's outgoing buffer is 16 MiB. Never overflow it (which closes the
// socket), especially when two encrypted files are queued back-to-back.
private const val SAFE_SOCKET_BUFFER = 14L * 1024 * 1024

class Signaling(private val scope: CoroutineScope) {
    private val client = OkHttpClient.Builder()
        .pingInterval(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val queue = Channel<Pair<Long, JSONObject>>(512)
    @Volatile private var generation = 0L
    val events = queue.receiveAsFlow().filter { it.first == generation }.map { it.second }
    private val _state = MutableStateFlow(ConnState.OFFLINE)
    val state: StateFlow<ConnState> = _state
    @Volatile private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var handshakeJob: Job? = null
    @Volatile private var running = false
    val hasSession: Boolean get() = running
    @Volatile private var frameLimit = LEGACY_SERVER_FRAME_BYTES
    val serverFrameLimit: Int get() = frameLimit
    val hasQueuedFrames: Boolean get() = (socket?.queueSize() ?: 0L) > 0L
    private var url = ""
    private var endpoints = SignalEndpointPlan("")
    private var greetingSent = false
    private var handshakeAnswered = false
    private var hello: JSONObject? = null
    private var attempt = 0
    @Volatile var lastError: String? = null
    @Volatile var durableAck: Boolean = false
        private set
    @Volatile var deferredFiles: Boolean = false
        private set
    @Volatile var chunkedFiles: Boolean = false
        private set

    fun start(serverUrl: String, id: String, name: String, token: String, device: String = "", pub: String = "", push: String = "", hideOnline: Boolean = false, storyViews: Boolean = true, storyAudience: String = "public", storyContacts: List<String> = emptyList()) {
        startRaw(serverUrl, JSONObject().put("type", "hello").put("id", id).put("name", name).put("token", token)
            .put("device", device).put("pub", pub).put("durableAck", true).put("deferredFiles", true).put("chunkedFiles", true).put("rxFrameBytes", MAX_SIGNAL_FRAME_CHARS).put("hideOnline", hideOnline).put("storyViews", storyViews).put("storyAudience", storyAudience).put("storyContacts", org.json.JSONArray(storyContacts))
            .apply { if (push.isNotBlank()) put("fcm", push) })
    }

    @Synchronized fun startRaw(serverUrl: String, first: JSONObject) {
        // A transport restart is distinct from a deliberate offline/logout.
        // Server can temporarily retain its displayed presence over this handover.
        stopInternal(if (running && first.optString("type") == "hello" && hello?.optString("id") == first.optString("id") &&
            hello?.optString("token") == first.optString("token") && sameServer(url, serverUrl)) 1012 else 1000)
        running = true
        attempt = 0
        lastError = null
        url = normalizeServerUrl(serverUrl)
        endpoints = SignalEndpointPlan(url)
        hello = JSONObject(first.toString())
        connect()
    }

    @Synchronized fun stop() = stopInternal(1000)

    private fun stopInternal(code: Int) {
        generation++
        running = false
        reconnectJob?.cancel()
        handshakeJob?.cancel()
        socket?.close(code, if (code == 1000) "bye" else "reconnect")
        socket = null
        frameLimit = LEGACY_SERVER_FRAME_BYTES
        durableAck = false
        deferredFiles = false
        chunkedFiles = false
        _state.value = ConnState.OFFLINE
    }

    // Network callbacks should expedite an existing retry without replacing
    // a connecting socket or resetting backoff over and over.
    @Synchronized fun retryPendingConnection() {
        if (running && socket == null && _state.value == ConnState.OFFLINE) {
            reconnectJob?.cancel()
            endpoints.beginRetryCycle()
            connect()
        }
    }

    @Synchronized fun send(obj: JSONObject): Boolean {
        val text = obj.toString()
        return sendEncoded(text, wireBytes(text))
    }

    private fun sendEncoded(text: String, bytes: Int): Boolean {
        if (_state.value != ConnState.ONLINE || bytes > frameLimit) return false
        val ws = socket ?: return false
        if (ws.queueSize() + bytes > SAFE_SOCKET_BUFFER) return false
        if (ws.send(text)) return true
        lastError = tr("Соединение закрыто, переподключение")
        ws.cancel()
        lost(generation, ws)
        return false
    }

    /** Wait for socket capacity for a large msg/sync pair, without creating a
     * second over-limit frame or blocking the UI. A new generation replays it. */
    internal suspend fun sendAwait(obj: JSONObject): FrameSendResult {
        val started = generation
        val (text, bytes) = withContext(Dispatchers.Default) {
            val encoded = obj.toString()
            encoded to wireBytes(encoded)
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 180_000L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            synchronized(this) {
                if (generation != started || _state.value != ConnState.ONLINE) return FrameSendResult.RETRY
                if (bytes > frameLimit) return FrameSendResult.TOO_LARGE
                val ws = socket ?: return FrameSendResult.RETRY
                if (ws.queueSize() + bytes <= SAFE_SOCKET_BUFFER)
                    return if (sendEncoded(text, bytes)) FrameSendResult.SENT else FrameSendResult.RETRY
            }
            delay(150L)
        }
        return FrameSendResult.RETRY
    }

    /** Keep the current token in the reconnect greeting, even before ONLINE. */
    @Synchronized fun updatePushToken(token: String) {
        if (token.isBlank()) return
        hello?.takeIf { it.optString("type") == "hello" }?.put("fcm", token)
        if (_state.value == ConnState.ONLINE) send(JSONObject().put("type", "push-token").put("token", token))
    }

    @Synchronized private fun emit(g: Long, msg: JSONObject) {
        if (g != generation) return
        if (queue.trySend(g to msg).isFailure) {
            lastError = tr("Переполнена очередь сообщений, повторное подключение")
            socket?.cancel() // negotiated durable server will replay unacknowledged envelopes
        }
    }

    @Synchronized private fun connect() {
        if (!running || socket != null || hello == null) return
        val g = ++generation
        handshakeJob?.cancel()
        greetingSent = false
        handshakeAnswered = false
        _state.value = ConnState.CONNECTING
        val request = try {
            val endpoint = endpoints.current
            require(endpoint.startsWith("wss://"))
            Request.Builder().url(endpoint).build()
        } catch (e: IllegalArgumentException) {
            _state.value = ConnState.OFFLINE
            emit(g, JSONObject().put("type", "error").put("code", "bad-url"))
            return
        }
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(this@Signaling) {
                    if (g != generation || webSocket != socket) { webSocket.close(1000, "stale"); return }
                    greetingSent = webSocket.send(hello?.toString().orEmpty())
                    if (!greetingSent) webSocket.cancel()
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!fitsSignalFrame(text)) {
                    synchronized(this@Signaling) {
                        if (g != generation || webSocket != socket) return
                        lastError = tr("Слишком большой пакет сервера")
                        webSocket.cancel()
                    }
                    return
                }
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                synchronized(this@Signaling) {
                    if (g != generation || webSocket != socket) return
                    val type = msg.optString("type")
                    if (type in setOf("hello-ok", "link-ok", "link-fail", "error")) handshakeAnswered = true
                    if (type in setOf("hello-ok", "link-ok", "link-fail")) handshakeJob?.cancel()
                    if (type == "hello-ok") {
                        endpoints.beginRetryCycle()
                        lastError = null
                        attempt = 0
                        durableAck = msg.optBoolean("durableAck")
                        deferredFiles = durableAck && msg.optBoolean("deferredFiles")
                        chunkedFiles = durableAck && msg.optBoolean("chunkedFiles") && msg.optLong("maxAttachmentBytes") >= 100L * 1024 * 1024
                        frameLimit = negotiatedFrameLimit(msg.optInt("maxFrameBytes"))
                        _state.value = ConnState.ONLINE
                    }
                    emit(g, msg)
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(this@Signaling) {
                    if (g != generation || webSocket != socket) return
                    runCatching { webSocket.close(if (code == 1005) 1000 else code, null) }
                    if (code == 4000 || code == 4001) {
                        running = false
                        emit(g, JSONObject().put("type", if (code == 4000) "replaced" else "revoked"))
                    }
                    lost(g, webSocket)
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
                    lost(g, webSocket, allowsSignalAlternate(t, response?.code))
                }
            }
        })
        val attemptTimeout = endpoints.attemptTimeoutMs
        handshakeJob = scope.launch {
            delay(attemptTimeout)
            synchronized(this@Signaling) {
                if (g == generation && _state.value == ConnState.CONNECTING) {
                    val ws = socket ?: return@synchronized
                    lastError = tr("Тайм-аут подтверждения соединения")
                    ws.cancel()
                    lost(g, ws, transportFailure = true)
                }
            }
        }
    }

    @Synchronized private fun lost(g: Long, ws: WebSocket, transportFailure: Boolean = false) {
        if (g != generation || ws != socket) return
        handshakeJob?.cancel()
        socket = null
        frameLimit = LEGACY_SERVER_FRAME_BYTES
        durableAck = false
        deferredFiles = false
        chunkedFiles = false
        // During an initial managed-endpoint probe, keep the registration/link
        // waiter alive until the alternate fails. An established connection
        // always emits disconnected; a one-shot raw link join is never replayed
        // once its greeting has been queued.
        if (running && endpoints.tryAlternateBeforeConfirmation(
                connecting = _state.value == ConnState.CONNECTING,
                greetingSent = greetingSent,
                repeatableGreeting = hello?.optString("type") == "hello",
                answered = handshakeAnswered,
                transportFailure = transportFailure)) {
            reconnectJob?.cancel()
            ws.cancel()
            connect()
            return
        }
        _state.value = ConnState.OFFLINE
        emit(g, JSONObject().put("type", "disconnected"))
        if (!running) return
        // A link join can consume its single-use code. Let its caller retry
        // deliberately after an ambiguous response, not the persistent loop.
        if (hello?.optString("type") != "hello") {
            running = false
            return
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val wait = minOf(30_000L, 1_000L shl minOf(attempt, 5))
            attempt++
            delay(wait + Random.nextLong(0, 351))
            synchronized(this@Signaling) {
                if (g == generation && running && socket == null) {
                    endpoints.beginRetryCycle()
                    connect()
                }
            }
        }
    }
}
