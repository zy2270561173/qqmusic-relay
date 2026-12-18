package com.muyun.yunyin.android.remote

import android.content.Context
import com.muyun.yunyin.android.data.AppScope
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import java.net.ConnectException
import java.io.IOException

/**
 * 局域网连接与点歌的统一入口。
 *
 * - UDP 发现（主动探测 + 被动监听广播）
 * - 手动 IP:端口 兜底
 * - 记住最后一台电脑，启动自动重连
 * - 点歌 / 点整张歌单到桌面端
 */
class LanRepository private constructor(private val context: Context) {

    private val discovery = LanDiscovery()
    private val client = LanClient {
        runCatching { ServiceLocator.settings.current.token }.getOrDefault("")
    }
    private val ws = LanWebSocket()
    private val prefs = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<LanState>(LanState.Disconnected)
    val state: StateFlow<LanState> = _state.asStateFlow()

    private val _hosts = MutableStateFlow<List<LanHost>>(emptyList())
    val hosts: StateFlow<List<LanHost>> = _hosts.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    /** 上一次操作的错误提示（UI 用 Toast/Snackbar 展示后清空）。 */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    val connectedHost: LanHost? get() = (_state.value as? LanState.Connected)?.host

    /** WebSocket 实时状态（播放/音量/EQ/队列）；未连接时为 null，UI 回退 HTTP。 */
    val wsSnapshot: StateFlow<WsSnapshot?> get() = ws.snapshot
    val wsConnected: StateFlow<Boolean> get() = ws.connected

    // ------------------------------------------------------------------
    // 发现
    // ------------------------------------------------------------------

    suspend fun scan(timeoutMs: Long = 2600) {
        if (_scanning.value) return
        _scanning.value = true
        _hosts.value = emptyList()
        try {
            discovery.discover(timeoutMs) { host ->
                _hosts.value = (_hosts.value.filterNot { it.key == host.key } + host)
            }
        } finally {
            _scanning.value = false
        }
    }

    // ------------------------------------------------------------------
    // 连接
    // ------------------------------------------------------------------

    suspend fun connect(host: LanHost): Result<LanInfo> {
        _state.value = LanState.Connecting
        val infoResult = client.info(host)
        val info = infoResult.getOrNull()
        return if (info != null) {
            val resolved = host.copy(
                name = info.name.ifBlank { host.name },
                port = info.port,
                discoveryPort = info.discoveryPort
            )
            prefs.edit().putString(KEY_LAST_HOST, resolved.toJson()).apply()
            _state.value = LanState.Connected(resolved, info)
            ws.connect(resolved)
            _lastError.value = null
            Result.success(info)
        } else {
            val message = buildFailureMessage(host, infoResult.exceptionOrNull())
            _state.value = LanState.Error(message)
            _lastError.value = message
            Result.failure(IOException(message))
        }
    }

    /** 手动输入 `192.168.1.10:31888` / `192.168.1.10`。 */
    suspend fun connectManual(input: String): Result<LanInfo> {
        val host = parseManual(input)
        if (host == null) {
            val message = "地址格式不正确，示例：192.168.1.10:31888"
            _state.value = LanState.Error(message)
            _lastError.value = message
            return Result.failure(IOException(message))
        }
        return connect(host)
    }

    fun disconnect(clearSaved: Boolean = false) {
        ws.close()
        chat.close()
        _state.value = LanState.Disconnected
        if (clearSaved) prefs.edit().remove(KEY_LAST_HOST).apply()
    }

    /** 启动时自动重连上次的电脑（失败静默，仍可手动连）。 */
    fun autoReconnect() {
        val saved = savedHost() ?: return
        AppScope.scope.launch {
            _state.value = LanState.Connecting
            val result = client.info(saved)
            val info = result.getOrNull()
            if (info != null) {
                val resolved = saved.copy(
                    name = info.name.ifBlank { saved.name },
                    port = info.port
                )
                _state.value = LanState.Connected(resolved, info)
                ws.connect(resolved)
            } else {
                _state.value = LanState.Disconnected
            }
        }
    }

    fun savedHost(): LanHost? {
        val raw = prefs.getString(KEY_LAST_HOST, null) ?: return null
        return LanHost.fromJsonOrNull(raw)
    }

    fun clearLastError() {
        _lastError.value = null
    }

    // ------------------------------------------------------------------
    // 点歌
    // ------------------------------------------------------------------

    suspend fun search(keywords: String, limit: Int = 20): Result<List<LanSong>> {
        val host = connectedHost
            ?: return Result.failure(IOException("请先连接电脑"))
        return client.search(host, keywords, limit)
    }

    /** 当前登录账号的昵称（没有则用户名），作为点歌人。 */
    fun requesterName(): String {
        // 优先当前登录成员的昵称 / 用户名；未登录用访客名「手机用户」
        val authUser = runCatching {
            (ServiceLocator.auth.state.value as? com.muyun.yunyin.android.api.AuthState.LoggedIn)?.user
        }.getOrNull()
        val fromAuth = authUser?.nickname?.ifBlank { authUser.username }.orEmpty()
        if (fromAuth.isNotBlank()) return fromAuth
        val settings = runCatching { ServiceLocator.settings.current }.getOrNull()
            ?: return "手机用户"
        return settings.nickname.ifBlank { settings.authUsername }.ifBlank { "手机用户" }
    }

    /**
     * 把 App 内歌曲点给设备。歌曲数超过 [MAX_BATCH] 时自动分批发送
     * （设备端单次最多 500 首），[onProgress] 回报已发送数量。
     */
    suspend fun requestSongs(
        songs: List<Song>,
        priority: String = "next",
        onProgress: ((sent: Int, total: Int) -> Unit)? = null
    ): Result<Int> {
        if (songs.isEmpty()) return Result.failure(IOException("没有可点的歌曲"))
        val requester = requesterName()
        val lanSongs = songs.map { it.toLanSong().copy(requester = requester) }
        return requestLanSongs(lanSongs, priority, onProgress)
    }

    suspend fun requestLanSongs(
        songs: List<LanSong>,
        priority: String = "next",
        onProgress: ((sent: Int, total: Int) -> Unit)? = null
    ): Result<Int> {
        if (songs.isEmpty()) return Result.failure(IOException("没有可点的歌曲"))
        val host = connectedHost
            ?: return Result.failure(IOException("请先连接电脑"))
        val requester = requesterName()
        val filled = songs.map { if (it.requester.isBlank()) it.copy(requester = requester) else it }

        var sent = 0
        return try {
            for (batch in filled.chunked(MAX_BATCH)) {
                client.request(host, batch, priority, requester).getOrThrow()
                sent += batch.size
                onProgress?.invoke(sent, filled.size)
            }
            Result.success(sent)
        } catch (e: Exception) {
            _lastError.value = e.message
            if (sent > 0) {
                Result.failure(IOException("已发送 $sent/${filled.size} 首后失败：${e.message ?: "未知错误"}"))
            } else {
                Result.failure(IOException(e.message ?: "点歌失败"))
            }
        }
    }

    /** 删除队列第 [index] 首；旧桌面端 404 时提示升级。 */
    suspend fun deleteQueueItem(index: Int): Result<Unit> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        if (ws.connected.value) {
            ws.command("queue-delete", buildJsonObject { put("index", index) })
                .onSuccess { return Result.success(Unit) }
        }
        return client.deleteQueueItem(host, index)
            .recoverCatching { throw queueDeleteError(it) }
            .onFailure { _lastError.value = it.message }
    }

    /** 清空队列（保留当前播放）；旧桌面端 404 时提示升级。 */
    suspend fun clearQueue(): Result<Unit> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        if (ws.connected.value) {
            ws.command("queue-clear").onSuccess { return Result.success(Unit) }
        }
        return client.clearQueue(host)
            .recoverCatching { throw queueDeleteError(it) }
            .onFailure { _lastError.value = it.message }
    }

    private fun queueDeleteError(error: Throwable): IOException {
        val message = error.message.orEmpty()
        return if (message.contains("404")) {
            IOException("桌面端版本过旧，请更新后再删除")
        } else {
            IOException(message.ifBlank { "删除失败" })
        }
    }

    /** 拉取设备端「已点队列」；WS 有推送时优先用实时数据。 */
    suspend fun queue(): Result<LanQueue> {
        ws.snapshot.value?.queue?.let { return Result.success(it) }
        val host = connectedHost ?: return Result.failure(IOException("请先连接电脑"))
        return client.queue(host)
    }

    /** 调整设备队列顺序（从 0 开始）。 */
    suspend fun reorder(from: Int, to: Int): Result<Unit> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接电脑"))
        if (ws.connected.value) {
            val payload = buildJsonObject {
                put("from", from)
                put("to", to)
            }
            ws.command("queue-reorder", payload).onSuccess { return Result.success(Unit) }
        }
        return client.reorder(host, from, to).onFailure { _lastError.value = it.message }
    }

    /** 局域网聊天室（WS /ws/chat）。 */
    val chat: LanChatClient = LanChatClient()

    /** 聊天室表情列表。 */
    suspend fun chatEmojis(): Result<List<ChatEmoji>> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        return client.chatEmojis(host)
    }

    /** 桌面端账号的成员歌单；接口不存在时返回空列表（UI 隐藏）。 */
    suspend fun libraryPlaylists(): Result<List<LanPlaylist>> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        return client.libraryPlaylists(host).recoverCatching { error ->
            val message = error.message ?: ""
            if (message.contains("404")) emptyList() else throw error
        }
    }

    /** 设备端推荐新歌。 */
    suspend fun recommend(limit: Int = 20): Result<List<LanSong>> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接电脑"))
        return client.recommend(host, limit)
    }

    /** 当前播放状态（进度/播放中）。 */
    suspend fun status(): Result<LanStatus?> {
        ws.snapshot.value?.status?.let { return Result.success(it) }
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        return client.status(host)
    }

    suspend fun togglePlay(): Result<Unit> = wsOrHttp("toggle", "toggle-play")
    suspend fun previous(): Result<Unit> = wsOrHttp("prev", "prev")
    suspend fun next(): Result<Unit> = wsOrHttp("next", "next")
    suspend fun volumeUp(): Result<Unit> = wsOrHttp("volume-up", "volume-up")
    suspend fun volumeDown(): Result<Unit> = wsOrHttp("volume-down", "volume-down")
    suspend fun toggleFavorite(): Result<Unit> = action("toggle-favorite")

    /** 内置音量 0..100（仅 WS；旧桌面端请用音量 ± 按钮）。 */
    suspend fun setBuiltinVolume(value: Int): Result<Unit> = wsCommand(
        "set-builtin-volume",
        buildJsonObject { put("volume", value.coerceIn(0, 100)) },
        fallbackMessage = "桌面端版本过旧，请更新后再用音量滑条"
    )

    /** 系统音量 0..100（仅 WS）。 */
    suspend fun setSystemVolume(value: Int): Result<Unit> = wsCommand(
        "set-system-volume",
        buildJsonObject { put("volume", value.coerceIn(0, 100)) },
        fallbackMessage = "桌面端版本过旧，请更新后再用音量滑条"
    )

    private suspend fun wsCommand(
        action: String,
        payload: JsonObject,
        fallbackMessage: String
    ): Result<Unit> {
        if (ws.connected.value) {
            val result = ws.command(action, payload)
            if (result.isSuccess) return result
        }
        return Result.failure(IOException(fallbackMessage))
    }

    private suspend fun wsOrHttp(wsAction: String, httpPath: String): Result<Unit> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        if (ws.connected.value) {
            ws.command(wsAction).onSuccess { return Result.success(Unit) }
        }
        return client.action(host, httpPath).onFailure { _lastError.value = it.message }
    }

    private suspend fun action(path: String): Result<Unit> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        return client.action(host, path).onFailure { _lastError.value = it.message }
    }

    /** 均衡器；404 说明桌面端版本过旧。 */
    suspend fun equalizer(): Result<LanEqualizer> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        return client.equalizer(host).recoverCatching { error ->
            val message = error.message ?: ""
            if (message.contains("404")) {
                throw IOException("桌面端版本过旧，请更新后再使用均衡器")
            }
            throw error
        }
    }

    suspend fun setEqualizer(enabled: Boolean? = null, preset: String? = null): Result<Unit> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接设备"))
        if (ws.connected.value) {
            val payload = buildJsonObject {
                if (enabled != null) put("enabled", enabled)
                if (!preset.isNullOrBlank()) put("preset", preset)
            }
            ws.command("eq", payload).onSuccess { return Result.success(Unit) }
        }
        return client.setEqualizer(host, enabled, preset)
            .recoverCatching { error ->
                val message = error.message ?: ""
                if (message.contains("404")) {
                    throw IOException("桌面端版本过旧，请更新后再使用均衡器")
                }
                throw error
            }
            .onFailure { _lastError.value = it.message }
    }

    /** 断线后重连上次设备。 */
    suspend fun reconnect(): Result<LanInfo> {
        val saved = savedHost()
            ?: return Result.failure(IOException("没有保存的设备，请先手动连接"))
        return connect(saved)
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    fun parseManual(input: String): LanHost? = parseLanHost(input)

    private fun buildFailureMessage(host: LanHost, error: Throwable?): String = when (error) {
        is SocketTimeoutException -> "连接 ${host.endpoint} 超时：请确认电脑端已开启远程控制，且防火墙放行 TCP 31888"
        is ConnectException -> "无法连接 ${host.endpoint}：电脑端服务未启动，或 Windows 防火墙拦截了 TCP 31888"
        is UnknownHostException -> "找不到主机 ${host.ip}，请检查 IP 是否填写正确"
        else -> "连接 ${host.endpoint} 失败：请检查手机与电脑是否在同一 WiFi、电脑端远程控制是否已启用"
    }

    companion object {
        /** 设备端 /api/request 单次上限（后端已放宽到 8MB / 500 首） */
        const val MAX_BATCH = 500
        private const val PREF = "yunyin_lan"
        private const val KEY_LAST_HOST = "last_host"

        @Volatile
        private var instance: LanRepository? = null

        fun init(context: Context): LanRepository = instance ?: synchronized(this) {
            instance ?: LanRepository(context.applicationContext).also { instance = it }
        }

        fun get(): LanRepository = instance ?: error("LanRepository 未初始化")
    }
}
