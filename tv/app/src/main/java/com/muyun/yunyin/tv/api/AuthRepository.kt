package com.muyun.yunyin.tv.api

import com.muyun.yunyin.tv.data.PersistentCookieJar
import com.muyun.yunyin.tv.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType
import okhttp3.RequestBody
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

data class DeviceCodeInfo(
    val code: String,
    val expiresIn: Int,
    val interval: Int
)

data class DevicePollInfo(
    val status: String,
    val token: String? = null,
    val user: AuthUser? = null
)

data class AuthUser(
    val username: String,
    val nickname: String = ""
) {
    val displayName: String get() = nickname.ifBlank { username }
}

sealed interface AuthState {
    data object Unknown : AuthState
    data object LoggedOut : AuthState
    data class LoggedIn(val user: AuthUser) : AuthState
}

/**
 * 鉴权：账号密码登录 + 自动换取 API Token。
 *
 * 后端同时支持会话 Cookie `qr_session` 与 `X-API-Token`：
 *  - 登录成功后自动调 `POST /api/auth/token` 拿 Token 存进 DataStore；
 *  - `/v1/…` 请求优先带 Token，没有 Token 时由 CookieJar 自动附带会话。
 *
 * ⚠️ `/api/auth/token` 会**轮换** Token（旧 Token 立即失效），
 * 所以只在「本地没有 Token」或「用 Token 请求返回 401」时调用。
 */
class AuthRepository(
    private val service: QqService,
    private val cookieJar: PersistentCookieJar,
    private val settings: SettingsRepository
) {

    private val _state = MutableStateFlow<AuthState>(AuthState.Unknown)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val jsonMediaType: MediaType? = MediaType.parse("application/json; charset=utf-8")

    val hasToken: Boolean get() = settings.current.token.isNotBlank()

    // ------------------------------------------------------------------
    // 启动
    // ------------------------------------------------------------------

    suspend fun bootstrap(): AuthState = withContext(Dispatchers.IO) {
        val token = settings.current.token

        if (token.isBlank()) {
            return@withContext restoreFromSession()
        }

        val probe = probeWithToken()
        when {
            probe.isSuccess -> loggedInFromToken()

            isUnauthorized(probe.exceptionOrNull()) -> {
                val refreshed = fetchAndSaveToken()
                if (refreshed != null) loggedInFromToken()
                else {
                    settings.clearAuth()
                    _state.value = AuthState.LoggedOut
                    AuthState.LoggedOut
                }
            }

            // 网络/服务器暂时不可用：按已登录处理，避免电视离线时被踢回登录页
            else -> loggedInFromToken()
        }
    }

    private suspend fun restoreFromSession(): AuthState {
        val user = runCatching { parseUser(service.me().unwrapData()) }.getOrNull()
        if (user == null) {
            _state.value = AuthState.LoggedOut
            return AuthState.LoggedOut
        }
        persistProfile(user)
        if (settings.current.token.isBlank()) fetchAndSaveToken()
        val state = AuthState.LoggedIn(user)
        _state.value = state
        return state
    }

    private suspend fun loggedInFromToken(): AuthState {
        val user = bestEffortUser()
        val state = AuthState.LoggedIn(user)
        _state.value = state
        return state
    }

    private suspend fun persistProfile(user: AuthUser) {
        settings.saveProfile(user.username, user.nickname)
    }

    private suspend fun bestEffortUser(): AuthUser {
        val fromMe = runCatching { parseUser(service.me().unwrapData()) }.getOrNull()
        if (fromMe != null) {
            persistProfile(fromMe)
            return fromMe
        }
        val cached = settings.current
        return AuthUser(
            username = cached.authUsername.ifBlank { "已登录" },
            nickname = cached.nickname
        )
    }

    private suspend fun probeWithToken(): Result<Unit> = runCatching {
        service.recommend("newsong", 1, 1).unwrapData()
        Unit
    }

    // ------------------------------------------------------------------
    // 登录
    // ------------------------------------------------------------------

    suspend fun login(username: String, password: String): Result<AuthUser> =
        withContext(Dispatchers.IO) {
            val trimmed = username.trim()
            if (trimmed.isEmpty() || password.isEmpty()) {
                return@withContext Result.failure(ApiException("请输入账号和密码"))
            }
            val body = RequestBody.create(jsonMediaType, buildJsonObject {
                put("username", trimmed)
                put("password", password)
            }.toString())

            val result = try {
                val data = service.login(body).unwrapData()
                val fromLogin = parseUser(data)
                val fromMe = runCatching { parseUser(service.me().unwrapData()) }.getOrNull()
                val user = fromMe ?: fromLogin ?: AuthUser(username = trimmed)

                if (settings.current.token.isBlank()) fetchAndSaveToken()
                persistProfile(user)
                Result.success(user)
            } catch (e: ApiException) {
                Result.failure(
                    if (e.code == 401) ApiException("账号或密码错误", 401) else e
                )
            } catch (e: HttpException) {
                val message = when (e.code()) {
                    401, 403 -> "账号或密码错误"
                    429 -> "尝试过于频繁，请稍后再试"
                    else -> "登录失败（HTTP ${e.code()}）"
                }
                Result.failure(ApiException(message, e.code()))
            } catch (e: SocketTimeoutException) {
                Result.failure(ApiException("登录超时，请稍后重试"))
            } catch (e: UnknownHostException) {
                Result.failure(ApiException("无法连接服务器，请检查服务器地址与网络"))
            } catch (e: IOException) {
                Result.failure(ApiException(friendlyNetworkError(e)))
            }

            result.onSuccess { user -> _state.value = AuthState.LoggedIn(user) }
            result
        }

    // ------------------------------------------------------------------
    // 扫码登录（relay 0.3.0 device code）
    // ------------------------------------------------------------------

    suspend fun requestDeviceCode(): Result<DeviceCodeInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val data = service.deviceCode().unwrapData()
            val obj = data as? JsonObject ?: throw ApiException("二维码接口返回异常")
            val code = obj.str("code", "device_code", "deviceCode")
                ?: throw ApiException("二维码接口未返回 code")
            val expires = obj.str("expires_in", "expiresIn")?.toIntOrNull()
                ?: obj.int("expires_in", "expiresIn")
                ?: 300
            val interval = obj.str("interval")?.toIntOrNull()
                ?: obj.int("interval")
                ?: 2
            DeviceCodeInfo(code = code, expiresIn = expires, interval = interval.coerceAtLeast(2))
        }
    }

    suspend fun pollDevice(code: String): Result<DevicePollInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val data = service.devicePoll(code).unwrapData()
            val obj = data as? JsonObject ?: throw ApiException("扫码状态返回异常")
            val status = obj.str("status", "state")?.lowercase() ?: "pending"
            val token = obj.str("token", "api_token", "apiToken")
                ?: (obj["data"] as? JsonObject)?.str("token")
            val userObj = obj["user"] as? JsonObject
            val user = userObj?.let {
                val name = it.str("username", "nickname", "name", "account")
                if (name.isNullOrBlank()) null else AuthUser(
                    username = name,
                    nickname = it.str("nickname", "display_name", "displayName") ?: ""
                )
            }

            if (status == "confirmed" && !token.isNullOrBlank()) {
                settings.saveToken(token)
                val logged = user ?: bestEffortUser()
                persistProfile(logged)
                _state.value = AuthState.LoggedIn(logged)
            }
            DevicePollInfo(status = status, token = token, user = user)
        }
    }

    // ------------------------------------------------------------------
    // Token
    // ------------------------------------------------------------------

    suspend fun refreshToken(): Result<String> = withContext(Dispatchers.IO) {
        val token = fetchAndSaveToken()
        if (token != null) Result.success(token)
        else Result.failure(ApiException("获取 Token 失败，请确认登录状态后重试"))
    }

    private suspend fun fetchAndSaveToken(): String? {
        val token = runCatching {
            extractAuthToken(service.authToken().unwrapData())
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (token != null) settings.saveToken(token)
        return token
    }

    // ------------------------------------------------------------------
    // 登出
    // ------------------------------------------------------------------

    suspend fun logout(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { service.logout().unwrapData() }
        cookieJar.clear()
        settings.clearAuth()
        _state.value = AuthState.LoggedOut
        Result.success(Unit)
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private fun isUnauthorized(error: Throwable?): Boolean = when (error) {
        is ApiException -> error.code == 401
        is HttpException -> error.code() == 401
        else -> false
    }

    private fun parseUser(data: kotlinx.serialization.json.JsonElement): AuthUser? {
        val root = data as? JsonObject ?: return null
        val userObj = (root["user"] as? JsonObject)
            ?: (root["profile"] as? JsonObject)
            ?: (root["account"] as? JsonObject)
            ?: root

        val username = userObj.str(
            "username", "nickname", "name", "display_name", "displayName", "email", "account"
        ) ?: root.str("username", "nickname", "name", "account")
        if (username.isNullOrBlank()) return null

        return AuthUser(
            username = username,
            nickname = userObj.str("nickname", "display_name", "displayName", "nick") ?: ""
        )
    }
}

/**
 * 从 `/api/auth/token` 的返回里取 Token。
 * 兼容 `{token}`、`{api_token}`、`{data:{token}}` 以及直接返回字符串。
 */
/**
 * 4.4 上最常见的失败是 TLS 握手（服务器要求 TLS1.2）。给出可操作的中文提示，
 * 而不是把 SSLSocket 的原始堆栈丢到电视上。
 */
fun friendlyNetworkError(error: Throwable): String {
    val raw = error.message.orEmpty()
    return when {
        raw.contains("SSL", true) || raw.contains("handshake", true) || raw.contains("protocol version", true) ->
            "HTTPS 握手失败：服务器要求 TLS 1.2，当前设备未能协商成功"

        raw.contains("Unable to resolve host", true) || raw.contains("UnknownHost", true) ->
            "无法解析服务器域名，请检查网络/DNS"

        raw.contains("timed out", true) || raw.contains("timeout", true) ->
            "连接超时，请检查网络或服务器地址"

        else -> "网络错误：${raw.ifBlank { "连接失败" }}"
    }
}

fun extractAuthToken(data: kotlinx.serialization.json.JsonElement): String? {
    val obj = data as? JsonObject
        ?: return (data as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val direct = obj.str("token", "api_token", "apiToken", "access_token", "accessToken")
    if (!direct.isNullOrBlank()) return direct
    val nested = (obj["data"] as? JsonObject)
        ?.str("token", "api_token", "apiToken", "access_token", "accessToken")
    return nested?.takeIf { it.isNotBlank() }
}
