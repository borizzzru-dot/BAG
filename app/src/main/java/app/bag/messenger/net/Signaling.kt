package app.bag.messenger.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class ConnState { OFFLINE, CONNECTING, ONLINE }

/**
 * WebSocket-клиент сервера сигналинга. Через него идут только служебные данные:
 * сообщения чата, SDP/ICE для звонков и присутствие. Аудио/видео звонков здесь НЕ ходит.
 */
class Signaling(private val scope: CoroutineScope) {
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val _events = MutableSharedFlow<JSONObject>(extraBufferCapacity = 128)
    val events: SharedFlow<JSONObject> = _events

    private val _state = MutableStateFlow(ConnState.OFFLINE)
    val state: StateFlow<ConnState> = _state

    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var running = false
    private var url = ""
    private var hello: JSONObject? = null
    private var attempt = 0

    /** Причина последнего сбоя соединения (для показа пользователю). */
    @Volatile var lastError: String? = null

    fun start(serverUrl: String, id: String, name: String, token: String, device: String = "", pub: String = "", push: String = "") {
        startRaw(serverUrl, JSONObject().put("type", "hello").put("id", id).put("name", name).put("token", token)
            .put("device", device).put("pub", pub).apply { if (push.isNotBlank()) put("fcm", push) })
    }

    /** Подключение с произвольным первым сообщением (привязка устройства по коду: link-join). */
    fun startRaw(serverUrl: String, first: JSONObject) {
        stop()
        running = true
        lastError = null
        url = serverUrl.trim()
        hello = first
        connect()
    }

    fun stop() {
        running = false
        reconnectJob?.cancel()
        socket?.close(1000, "bye")
        socket = null
        _state.value = ConnState.OFFLINE
    }

    fun send(obj: JSONObject): Boolean = _state.value == ConnState.ONLINE && socket?.send(obj.toString()) == true

    private fun connect() {
        if (!running) return
        _state.value = ConnState.CONNECTING
        val request = try {
            Request.Builder().url(url.replaceFirst("ws://", "http://").replaceFirst("wss://", "https://")).build()
        } catch (e: IllegalArgumentException) {
            _state.value = ConnState.OFFLINE
            _events.tryEmit(JSONObject().put("type", "error").put("code", "bad-url"))
            return
        }
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(hello.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (msg.optString("type") == "hello-ok") {
                    attempt = 0
                    _state.value = ConnState.ONLINE
                }
                _events.tryEmit(msg)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (code == 4000 && webSocket == socket) {
                    // это устройство вытеснено другим сеансом того же устройства — не воюем за соединение
                    running = false
                    _events.tryEmit(JSONObject().put("type", "replaced"))
                }
                if (code == 4001 && webSocket == socket) {
                    // устройство отключено владельцем аккаунта
                    running = false
                    _events.tryEmit(JSONObject().put("type", "revoked"))
                }
                lost(webSocket)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket == socket) lastError = response?.let { "HTTP ${it.code}" } ?: (t.message ?: t.javaClass.simpleName)
                lost(webSocket)
            }
        })
    }

    private fun lost(ws: WebSocket) {
        if (ws != socket) return
        socket = null
        _state.value = ConnState.OFFLINE
        _events.tryEmit(JSONObject().put("type", "disconnected"))
        if (!running) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val wait = minOf(30_000L, 1_000L shl minOf(attempt, 5))
            attempt++
            delay(wait)
            connect()
        }
    }
}
