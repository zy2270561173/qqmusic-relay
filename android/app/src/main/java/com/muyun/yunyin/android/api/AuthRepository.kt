package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.PersistentCookieJar
import com.muyun.yunyin.android.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

data class AuthUser(
    val username: String,
    val nickname: String = "",
    /** 个人中心头像的完整 URL（相对路径已按 baseUrl 补全），空表示未上传 */
    val avatarUrl: String = "",
    val vip: Boolean = false
) {
    val displayName: String get() = nickname.ifBlank { username }

    /** 没有头像时的兜底文字：昵称/用户名首字。 */
    val avatarFallback: String get() = displayName.trim().take(1).ifBlank { "沄" }
}

/**
 * 把 `/api/auth/me` 里的 `avatar_url` 补成绝对地址。
 * 可能是 `/api/avatar/2?v=1796651873` 这样的相对路径，也可能已经是 http(s) 绝对地址。
 */
fun absoluteAvatarUrl(baseUrl: String, raw: String?): String {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return ""
    if (value.startsWith("http://") || value.startsWith("https://")) return value
    val base = baseUrl.trim().trimEnd('/')
    return if (value.startsWith("/")) base + value else "$base/$value"
}

sealed interface AuthState {
    /** 尚未检查会话（启动中） */
    data object Unknown : AuthState
    data object LoggedOut : AuthState
    data class LoggedIn(val user: AuthUser) : AuthState
}

/**
 * 鉴权：账号密码登录 + 自动换取 API Token。
 *
 * 后端同时支持两种凭据：
 *  - 会话 Cookie `qr_session`（r3+ 版本）
 *  - `X-API-Token`（所有版本）
 *
 * 因此登录成功后自动调 `POST /api/auth/token` 拿一个 Token 存进 DataStore，
 * 之后 `/v1/` 下的请求优先用 Token；没有 Token 时自动退回 Cookie。
 *
 * ⚠️ `/api/auth/token` 会**轮换**该账号的 Token（旧 Token 立即失效），
 * 所以只在两种情况下调用：
 *  1. 本地没有 Token；
 *  2. 用现有 Token 请求 `/v1` 返回 401（说明已过期/被轮换）。
 */
class AuthRepository(
    private val service: QqService,
    private val cookieJar: PersistentCookieJar,
    private val settings: SettingsRepository
) {

    private val _state = MutableStateFlow<AuthState>(AuthState.Unknown)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    val hasToken: Boolean get() = settings.current.token.isNotBlank()

    // ------------------------------------------------------------------
    // 启动
    // ------------------------------------------------------------------

    /**
     * 启动鉴权：
     * - 有 Token → 先用 Token 打一个需要鉴权的 `/v1` 接口校验；只有 401 才刷新一次；
     * - 没 Token → 用 Cookie 调 `/api/auth/me`，成功后再自动换取 Token。
     *
     * 网络异常等非 401 错误不会触发刷新（避免把桌面端正在用的 Token 顶掉）。
     */
    suspend fun bootstrap(): AuthState = withContext(Dispatchers.IO) {
        val token = settings.current.token

        if (token.isBlank()) {
            return@withContext restoreFromSession()
        }

        val probe = probeWithToken()
        when {
            probe.isSuccess -> loggedInFromToken()

            isUnauthorized(probe.exceptionOrNull()) -> {
                // Token 失效：尝试用会话换新 Token；会话也失效则回到登录页
                val refreshed = fetchAndSaveToken()
                if (refreshed != null) {
                    loggedInFromToken()
                } else {
                    // 会话也失效：清掉这个已经不可用的 Token，避免下次登录复用它
                    settings.clearAuthToken()
                    _state.value = AuthState.LoggedOut
                    AuthState.LoggedOut
                }
            }

            // 网络/服务器暂时不可用：先按已登录处理，避免离线时被踢回登录页
            else -> loggedInFromToken()
        }
    }

    /** 只用会话校验（设置页「保存并测试」用）。 */
    suspend fun checkSession(): AuthState = withContext(Dispatchers.IO) {
        restoreFromSession()
    }

    private suspend fun restoreFromSession(): AuthState {
        val user = runCatching {
            parseUser(service.me().unwrapData())
        }.getOrNull()

        if (user == null) {
            _state.value = AuthState.LoggedOut
            return AuthState.LoggedOut
        }

        persistProfile(user)
        if (settings.current.token.isBlank()) {
            fetchAndSaveToken()
        }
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

    /** 把资料写入 DataStore，重启后仍能立刻显示头像/昵称。 */
    private suspend fun persistProfile(user: AuthUser) {
        settings.saveProfile(
            username = user.username,
            nickname = user.nickname,
            avatarUrl = user.avatarUrl,
            vip = user.vip
        )
    }

    /**
     * 进入「我的」页 / 手动刷新时调用：重新拉 `/api/auth/me`，
     * 头像、昵称、会员状态有变化会同步到 UI 与本地存储。
     */
    suspend fun refreshProfile(): Result<AuthUser> = withContext(Dispatchers.IO) {
        runCatching {
            val user = parseUser(service.me().unwrapData())
                ?: throw ApiException("无法解析用户资料")
            persistProfile(user)
            if (_state.value is AuthState.LoggedIn) {
                _state.value = AuthState.LoggedIn(user)
            }
            user
        }
    }

    private suspend fun bestEffortUser(): AuthUser {
        val fromMe = runCatching { parseUser(service.me().unwrapData()) }.getOrNull()
        if (fromMe != null) {
            persistProfile(fromMe)
            return fromMe
        }
        // 离线时用上次持久化的资料兜底，头像仍能显示
        val cached = settings.current
        return AuthUser(
            username = cached.authUsername.ifBlank { "已登录" },
            nickname = cached.nickname,
            avatarUrl = cached.avatarUrl,
            vip = cached.vip
        )
    }

    /** 用一个需要鉴权的 `/v1` 接口探测 Token 是否还有效。 */
    private suspend fun probeWithToken(): Result<Unit> = runCatching {
        service.recommend("newsong", 1, 1).unwrapData()
        Unit
    }

    // ------------------------------------------------------------------
    // 登录
    // ------------------------------------------------------------------

    suspend fun login(username: String, password: String): Result<AuthUser> =
        withContext(Dispatchers.IO) {
            val trimmedUser = username.trim()
            if (trimmedUser.isEmpty() || password.isEmpty()) {
                return@withContext Result.failure(ApiException("请输入账号和密码"))
            }
            val body = buildJsonObject {
                put("username", trimmedUser)
                put("password", password)
            }.toString().toRequestBody(jsonMediaType)

            val result = try {
                val data = service.login(body).unwrapData()
                val fromLogin = parseUser(data)
                // 登录接口不一定返回用户信息，再用 /api/auth/me 取权威用户名
                val fromMe = runCatching { parseUser(service.me().unwrapData()) }.getOrNull()
                val user = fromMe ?: fromLogin ?: AuthUser(username = trimmedUser)

                // 登录成功：本地没有 Token 时自动换取（有则保留，避免无谓轮换）
                if (settings.current.token.isBlank()) {
                    fetchAndSaveToken()
                }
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
                Result.failure(ApiException("无法连接服务器，请检查 baseUrl 与网络"))
            } catch (e: IOException) {
                Result.failure(ApiException("网络错误：${e.message ?: "连接失败"}"))
            }

            result.onSuccess { user ->
                _state.value = AuthState.LoggedIn(user)
            }
            result
        }

    // ------------------------------------------------------------------
    // Token 管理
    // ------------------------------------------------------------------

    /** 手动「重新获取」：强制调用 /api/auth/token（会轮换旧 Token）。 */
    suspend fun refreshToken(): Result<String> = withContext(Dispatchers.IO) {
        val token = fetchAndSaveToken()
        if (token != null) {
            Result.success(token)
        } else {
            Result.failure(ApiException("获取 Token 失败，请确认登录状态后重试"))
        }
    }

    /** 清空本地 Token（之后 /v1 会退回 Cookie 鉴权）。 */
    suspend fun clearToken() {
        settings.clearAuthToken()
    }

    private suspend fun fetchAndSaveToken(): String? {
        val token = runCatching {
            val data = service.authToken().unwrapData()
            parseToken(data)
        }.getOrNull()?.takeIf { it.isNotBlank() }

        if (token != null) {
            settings.saveToken(token)
        }
        return token
    }

    private fun parseToken(data: kotlinx.serialization.json.JsonElement): String? =
        extractAuthToken(data)

    // ------------------------------------------------------------------
    // 远程唤醒电脑
    // ------------------------------------------------------------------

    /** `POST /api/wake`：把唤醒请求入队（用当前账号 Token，需已登录）。 */
    suspend fun wakeComputer(): Result<Unit> = withContext(Dispatchers.IO) {
        if (_state.value !is AuthState.LoggedIn) {
            return@withContext Result.failure(IOException("请先登录后再唤醒电脑"))
        }
        runCatching {
            val payload = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
            val root = service.wake(payload) as? JsonObject ?: error("返回格式错误")
            val code = root.str("code")?.toIntOrNull() ?: 0
            if (code != 0) error(root.str("message", "msg") ?: "发送唤醒请求失败")
            Unit
        }.recoverCatching { error ->
            when {
                error is HttpException && (error.code() == 401 || error.code() == 403) ->
                    throw IOException("登录状态已失效，请重新登录")
                error is HttpException && error.code() == 404 ->
                    throw IOException("中转后端版本过旧，暂不支持远程唤醒电脑")
                else -> throw error
            }
        }
    }

    // ------------------------------------------------------------------
    // 电视扫码登录
    // ------------------------------------------------------------------

    /**
     * 确认电视扫码登录。使用当前账号的 Cookie / 成员 Token，
     * 与电视设备 Token 无关（不要用电视自己的 Token 调这个接口）。
     */
    suspend fun confirmTvLogin(code: String, deviceName: String = "手机"): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val normalized = extractTvLoginCode(code)
                    ?: error("请输入 8 位电视验证码")
                val payload = buildJsonObject {
                    put("code", normalized)
                    put("name", deviceName)
                }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val root = service.confirmDeviceLogin(payload) as? JsonObject
                    ?: error("返回格式错误")
                val data = root["data"] as? JsonObject
                val success = data?.str("success")?.toBoolean()
                    ?: root.str("success")?.toBoolean()
                    ?: false
                if (!success) {
                    error(root.str("message", "msg") ?: "确认失败，请检查电视上的验证码")
                }
                Unit
            }.recoverCatching { throw it.toFriendlyTvError() }
        }

    /**
     * 网页端扫码登录确认：`POST /api/auth/web/qr/confirm {key}`（当前账号 Token）。
     * 不调用电视的 device confirm；key 过期/已用按后端 message 提示。
     */
    suspend fun confirmWebLogin(key: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = key.trim()
            if (normalized.length < 8) error("请输入至少 8 位的网页登录 key")
            val payload = buildJsonObject { put("key", normalized) }
                .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val root = service.confirmWebLogin(payload) as? JsonObject
                ?: error("返回格式错误")
            val data = root["data"] as? JsonObject
            val success = data?.str("success")?.toBoolean()
                ?: root.str("success")?.toBoolean()
                ?: (root.str("code") == "0")
            if (!success) {
                error(root.str("message", "msg") ?: "确认失败，请检查网页上的登录二维码")
            }
            Unit
        }.recoverCatching { throw it.toFriendlyTvError() }
    }

    /** 当前账号已登录的电视设备（接口不存在时返回空列表）。 */
    suspend fun tvDevices(): Result<List<TvDevice>> = withContext(Dispatchers.IO) {
        runCatching {
            val root = service.deviceTokens() as? JsonObject ?: return@runCatching emptyList()
            val data = root["data"]
            val array = (data as? JsonArray)
                ?: ((data as? JsonObject)?.get("tokens") as? JsonArray)
                ?: ((data as? JsonObject)?.get("list") as? JsonArray)
                ?: JsonArray(emptyList())
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = obj.str("id") ?: return@mapNotNull null
                TvDevice(
                    id = id,
                    name = obj.str("name", "device_name", "deviceName") ?: "电视",
                    createdAt = obj.long("created_at", "createdAt") ?: 0L,
                    lastUsedAt = obj.long("last_used_at", "lastUsedAt") ?: 0L
                )
            }
        }
    }

    suspend fun deleteTvDevice(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { service.deleteDeviceToken(id); Unit }
            .recoverCatching {
                val message = it.message.orEmpty()
                throw IOException(
                    if (message.contains("404")) "桌面端/中转版本过旧，暂不支持删除设备" else message
                )
            }
    }

    private fun Throwable.toFriendlyTvError(): Throwable = when (this) {
        is HttpException -> {
            val backendMessage = runCatching {
                val text = response()?.errorBody()?.string().orEmpty()
                val obj = QqJson.obj(text) ?: return@runCatching ""
                obj.str("message", "msg").orEmpty()
            }.getOrNull()
            when {
                !backendMessage.isNullOrBlank() -> IOException(backendMessage)
                code() == 401 || code() == 403 -> IOException("登录状态已失效，请重新登录后再试")
                code() == 404 -> IOException("中转后端版本过旧，暂不支持扫码登录")
                else -> IOException("确认失败（HTTP ${code()}）")
            }
        }

        is SocketTimeoutException -> IOException("网络超时，请稍后重试")
        else -> this
    }

    // ------------------------------------------------------------------
    // 登出
    // ------------------------------------------------------------------

    suspend fun logout(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { service.logout().unwrapData() }
        // 无论服务端是否成功，本地凭据必须清干净
        cookieJar.clear()
        settings.update {
            it.copy(token = "", authUsername = "", nickname = "", avatarUrl = "", vip = false)
        }
        _state.value = AuthState.LoggedOut
        Result.success(Unit)
    }

    /** 供其它流程强制置为未登录。 */
    suspend fun markLoggedOut() {
        cookieJar.clear()
        settings.update {
            it.copy(token = "", authUsername = "", nickname = "", avatarUrl = "", vip = false)
        }
        _state.value = AuthState.LoggedOut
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

        val avatarRaw = userObj.str(
            "avatar_url", "avatarUrl", "avatar", "pic", "headurl", "head_img"
        ) ?: root.str("avatar_url", "avatarUrl", "avatar")

        return AuthUser(
            username = username,
            nickname = userObj.str("nickname", "display_name", "displayName", "nick") ?: "",
            avatarUrl = absoluteAvatarUrl(settings.current.baseUrl, avatarRaw),
            vip = userObj.bool("vip", "is_vip", "isVip") ?: false
        )
    }
}

/**
 * 从 `/api/auth/token` 的返回里取 Token。
 * 兼容 `{token}`、`{api_token}`、`{data:{token}}` 以及直接返回字符串等几种写法。
 */
fun extractAuthToken(data: kotlinx.serialization.json.JsonElement): String? {
    val obj = data as? JsonObject
        ?: return (data as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val direct = obj.str("token", "api_token", "apiToken", "access_token", "accessToken")
    if (!direct.isNullOrBlank()) return direct
    val nested = (obj["data"] as? JsonObject)
        ?.str("token", "api_token", "apiToken", "access_token", "accessToken")
    return nested?.takeIf { it.isNotBlank() }
}

/** 已登录的电视设备。 */
data class TvDevice(
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val lastUsedAt: Long = 0L
)

/**
 * 从扫码结果里提取电视验证码：
 * - `yunyin://tv-login?code=XXXXXXXX`
 * - 纯 8 位字母数字
 */
fun extractTvLoginCode(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val candidate = if (text.contains("code=")) {
        text.substringAfter("code=").substringBefore("&").substringBefore("#").trim()
    } else {
        text
    }.uppercase()
    return candidate.takeIf { it.matches(Regex("[A-Z0-9]{8}")) }
}

/** 是否网页登录二维码。 */
fun isWebLoginQr(raw: String): Boolean = raw.contains("web-login", ignoreCase = true)

/** 从网页登录二维码/纯文本提取 key（8 位以上，字母数字/下划线/中划线）。 */
fun extractWebLoginKey(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val candidate = if (text.contains("key=")) {
        text.substringAfter("key=").substringBefore("&").substringBefore("#").trim()
    } else {
        text
    }
    return candidate.takeIf { it.matches(Regex("[A-Za-z0-9_-]{8,}")) }
}
