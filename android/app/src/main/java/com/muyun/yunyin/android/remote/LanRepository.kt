package com.muyun.yunyin.android.remote

import android.content.Context
import com.muyun.yunyin.android.data.AppScope
import com.muyun.yunyin.android.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
    private val client = LanClient()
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

    suspend fun requestSongs(songs: List<Song>, priority: String = "next"): Result<Int> {
        if (songs.isEmpty()) return Result.failure(IOException("没有可点的歌曲"))
        val host = connectedHost
            ?: return Result.failure(IOException("请先连接电脑"))
        return client.request(host, songs.map { it.toLanSong() }, priority)
            .onFailure { _lastError.value = it.message }
    }

    suspend fun requestLanSongs(songs: List<LanSong>, priority: String = "next"): Result<Int> {
        if (songs.isEmpty()) return Result.failure(IOException("没有可点的歌曲"))
        val host = connectedHost
            ?: return Result.failure(IOException("请先连接电脑"))
        return client.request(host, songs, priority)
            .onFailure { _lastError.value = it.message }
    }

    suspend fun currentStatus(): Result<String?> {
        val host = connectedHost ?: return Result.failure(IOException("请先连接电脑"))
        return client.status(host)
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
