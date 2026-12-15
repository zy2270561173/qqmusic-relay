package com.muyun.yunyin.android.remote

import com.muyun.yunyin.android.api.QqJson
import com.muyun.yunyin.android.api.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * 局域网聊天室 WebSocket：`ws://desktop/ws/chat`。
 *
 * - 连接后发送 `chat:join {name, avatar}`
 * - 发 `chat:message {text, emoji?}`（本地 600ms 限频）
 * - 收 `chat:history` / `chat:message` / `chat:error`
 */
class LanChatClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var socket: WebSocket? = null
    private var myName: String = "手机用户"
    private var myAvatar: String = ""
    private var lastSendAt = 0L

    fun connect(host: LanHost, name: String, avatar: String = "") {
        close()
        myName = name.ifBlank { "手机用户" }
        myAvatar = avatar
        _error.value = null
        socket = client.newWebSocket(
            Request.Builder().url("ws://${host.ip}:${host.port}/ws/chat").build(),
            listener
        )
    }

    fun close() {
        socket?.close(1000, "client close")
        socket = null
        _connected.value = false
    }

    /** 发送文本或表情；返回 false 表示被本地限频拦截。 */
    fun send(text: String, emoji: String = ""): Boolean {
        val ws = socket ?: return false
        if (!_connected.value) {
            _error.value = "聊天室未连接，正在重连…"
            return false
        }
        if (text.isBlank() && emoji.isBlank()) return false
        val now = System.currentTimeMillis()
        if (now - lastSendAt < 600) {
            _error.value = "发送太快了，稍后再试"
            return false
        }
        lastSendAt = now
        val payload = buildJsonObject {
            put("type", "chat:message")
            put("text", text)
            if (emoji.isNotBlank()) put("emoji", emoji)
        }
        return ws.send(payload.toString())
    }

    fun clearError() {
        _error.value = null
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            _connected.value = true
            _error.value = null
            webSocket.send(
                buildJsonObject {
                    put("type", "chat:join")
                    put("name", myName)
                    put("avatar", myAvatar)
                }.toString()
            )
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val root = QqJson.obj(text) ?: return
            when (root.str("type")) {
                "chat:history" -> {
                    val array = root["messages"] as? JsonArray ?: JsonArray(emptyList())
                    _messages.value = array.mapNotNull { (it as? JsonObject)?.toChatMessage() }
                }

                "chat:message" -> {
                    val message = (root["message"] as? JsonObject)?.toChatMessage() ?: return
                    val current = _messages.value
                    // 去重：服务端可能回放同一条
                    if (current.any { it.id == message.id && it.time == message.time }) return
                    _messages.value = current + message
                }

                "chat:error" -> {
                    _error.value = root.str("error", "message") ?: "聊天室错误"
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _connected.value = false
            _error.value = "聊天室已断开，正在重连…"
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            _connected.value = false
        }
    }
}

private fun JsonObject.toChatMessage(): ChatMessage? {
    val name = str("name", "nickname") ?: return null
    return ChatMessage(
        id = str("id") ?: "${name}_${str("time")}",
        name = name,
        avatar = str("avatar", "avatarUrl") ?: "",
        text = str("text", "content") ?: "",
        emoji = str("emoji") ?: "",
        time = str("time")?.toLongOrNull() ?: 0L
    )
}
