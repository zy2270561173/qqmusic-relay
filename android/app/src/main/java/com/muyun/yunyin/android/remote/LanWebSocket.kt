package com.muyun.yunyin.android.remote

import com.muyun.yunyin.android.api.QqJson
import com.muyun.yunyin.android.api.int
import com.muyun.yunyin.android.api.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** WebSocket `state` 推送的快照：播放状态、音量、均衡器、队列。 */
data class WsSnapshot(
    val status: LanStatus? = null,
    val builtinVolume: Int? = null,
    val systemVolume: Int? = null,
    val equalizer: LanEqualizer? = null,
    val queue: LanQueue? = null
)

/**
 * 桌面端实时通道 `ws://host:port/ws`。
 *
 * - 连接后服务端推送 `{type:'state', data:{...}}`
 * - App 发送 `{type:'cmd', id, action, payload}`，服务端回 `{type:'ack', id, ok, error}`
 * - 连接失败/断开由调用方回退 HTTP 轮询
 */
class LanWebSocket {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _snapshot = MutableStateFlow<WsSnapshot?>(null)
    val snapshot: StateFlow<WsSnapshot?> = _snapshot.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var socket: WebSocket? = null
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<Result<Unit>>>()

    fun connect(host: LanHost) {
        close()
        val url = "ws://${host.ip}:${host.port}/ws"
        _lastError.value = null
        socket = client.newWebSocket(Request.Builder().url(url).build(), listener)
    }

    fun close() {
        socket?.close(1000, "client close")
        socket = null
        _connected.value = false
        failPending("连接已关闭")
    }

    private fun failPending(message: String) {
        pending.values.forEach { it.complete(Result.failure(java.io.IOException(message))) }
        pending.clear()
    }

    /** 发送指令并等待 ack（超时 4 秒）。 */
    suspend fun command(
        action: String,
        payload: JsonObject? = null,
        timeoutMs: Long = 4_000
    ): Result<Unit> {
        val ws = socket ?: return Result.failure(java.io.IOException("实时通道未连接"))
        if (!_connected.value) return Result.failure(java.io.IOException("实时通道未连接"))
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<Result<Unit>>()
        pending[id] = deferred
        val message = buildJsonObject {
            put("type", "cmd")
            put("id", id)
            put("action", action)
            if (payload != null) put("payload", payload)
        }.toString()
        val sent = ws.send(message)
        if (!sent) {
            pending.remove(id)
            return Result.failure(java.io.IOException("指令发送失败"))
        }
        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pending.remove(id)
        return result ?: Result.failure(java.io.IOException("指令超时（桌面端未响应）"))
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            _connected.value = true
            _lastError.value = null
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val root = QqJson.obj(text) ?: return
            when (root.str("type")) {
                "state" -> {
                    val data = root["data"] as? JsonObject ?: return
                    _snapshot.value = parseWsSnapshot(data)
                }

                "ack" -> {
                    val id = root.str("id")?.toLongOrNull()
                        ?: ((root["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull())
                    val ok = root.str("ok")?.toBoolean() ?: false
                    val error = root.str("error")
                    if (id != null) {
                        pending.remove(id)?.complete(
                            if (ok) Result.success(Unit)
                            else Result.failure(java.io.IOException(error ?: "设备端拒绝指令"))
                        )
                    }
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _connected.value = false
            _lastError.value = t.message ?: "实时通道断开"
            failPending(_lastError.value ?: "实时通道断开")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            _connected.value = false
            failPending(reason.ifBlank { "实时通道已关闭" })
        }
    }
}

/** 解析 WS `state.data`。 */
fun parseWsSnapshot(data: JsonObject): WsSnapshot {
    val status = runCatching { parseLanStatus(data.toString()) }.getOrNull()
    val equalizer = (data["eq"] as? JsonObject)?.let {
        runCatching { parseEqualizer(it.toString()) }.getOrNull()
    }
    val queue = (data["queue"] as? JsonObject)?.let { parseWsQueue(it) }
        ?: (data["queue"] as? kotlinx.serialization.json.JsonArray)?.let { arr ->
            parseWsQueue(buildJsonObject { put("queue", arr) })
        }
    return WsSnapshot(
        status = status,
        builtinVolume = data.str("builtinVolume")?.toIntOrNull(),
        systemVolume = data.str("systemVolume")?.toIntOrNull(),
        equalizer = equalizer,
        queue = queue
    )
}

private fun parseWsQueue(obj: JsonObject): LanQueue? {
    val array = obj["queue"] as? kotlinx.serialization.json.JsonArray ?: return null
    val items = array.mapNotNull { element ->
        (element as? JsonObject)?.let { parseQueueItem(it) }
    }
    return LanQueue(
        currentSong = (obj["currentSong"] as? JsonObject)?.let { parseQueueItem(it) },
        isPlaying = obj.str("isPlaying")?.toBoolean() ?: false,
        priority = obj.str("priority") ?: "next",
        items = items
    )
}
