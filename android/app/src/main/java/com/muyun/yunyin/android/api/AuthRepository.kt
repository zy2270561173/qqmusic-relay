package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.PersistentCookieJar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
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
    val avatar: String = ""
) {
    val displayName: String get() = nickname.ifBlank { username }
}

sealed interface AuthState {
    /** 尚未检查会话（启动中） */
    data object Unknown : AuthState
    data object LoggedOut : AuthState
    data class LoggedIn(val user: AuthUser) : AuthState
}

/**
 * 账号登录：调用中转后端的 `/api/auth/login`，服务端用 `Set-Cookie: qr_session`
 * 下发会话，之后所有 `/v1/` 下的请求自动带上该 Cookie（同一个 OkHttpClient 的 CookieJar）。
 *
 * 这说明：不再需要让用户手动粘贴 API Token；Token 仅作为可选的覆盖方式保留。
 */
class AuthRepository(
    private val service: QqService,
    private val cookieJar: PersistentCookieJar
) {

    private val _state = MutableStateFlow<AuthState>(AuthState.Unknown)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /** 启动时判断是否已登录（Cookie 有效则直接进首页）。 */
    suspend fun checkSession(): AuthState = withContext(Dispatchers.IO) {
        val result = runCatching {
            val data = service.me().unwrapData()
            parseUser(data)
        }
        val next = result.getOrNull()?.let { AuthState.LoggedIn(it) } ?: AuthState.LoggedOut
        _state.value = next
        next
    }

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
                Result.success(
                    fromMe ?: fromLogin ?: AuthUser(username = trimmedUser)
                )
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

    suspend fun logout(): Result<Unit> = withContext(Dispatchers.IO) {
        val requestResult = runCatching { service.logout().unwrapData() }
        // 无论服务端是否成功，本地会话都必须清掉
        cookieJar.clear()
        _state.value = AuthState.LoggedOut
        requestResult.fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { Result.success(Unit) } // 登出失败也视为本地已登出
        )
    }

    /** 供「设置」里手动退出后重置状态。 */
    fun markLoggedOut() {
        cookieJar.clear()
        _state.value = AuthState.LoggedOut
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
            nickname = userObj.str("nickname", "display_name", "displayName", "nick") ?: "",
            avatar = userObj.str("avatar", "avatar_url", "avatarUrl", "pic") ?: ""
        )
    }
}
