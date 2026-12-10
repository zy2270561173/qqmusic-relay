package com.muyun.yunyin.tv.api

import kotlinx.serialization.json.JsonElement
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * qqmr 中转后端接口（与手机端一致）。
 * 返回体原样透传 QQ 音乐 JSON，解析交给 [QqJson]。
 */
interface QqService {

    @POST("api/auth/device/code")
    suspend fun deviceCode(): JsonElement

    @GET("api/auth/device/poll")
    suspend fun devicePoll(@Query("code") code: String): JsonElement

    @GET("v1/health")
    suspend fun health(): JsonElement

    @GET("v1/search")
    suspend fun search(
        @Query("keyword") keyword: String,
        @Query("type") type: String = "song",
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20
    ): JsonElement

    @GET("v1/search/hotkey")
    suspend fun hotKey(): JsonElement

    @GET("v1/song/{mid}")
    suspend fun songDetail(@Path("mid") mid: String): JsonElement

    @GET("v1/song/{mid}/url")
    suspend fun songUrl(
        @Path("mid") mid: String,
        @Query("quality") quality: String
    ): JsonElement

    @GET("v1/lyric/{mid}")
    suspend fun lyric(
        @Path("mid") mid: String,
        @Query("format") format: String = "timed",
        @Query("trans") trans: Boolean = false,
        @Query("roma") roma: Boolean = false
    ): JsonElement

    /** 回退：`format=lrc` 返回 text/plain。 */
    @GET("v1/lyric/{mid}")
    suspend fun lyricRaw(
        @Path("mid") mid: String,
        @Query("format") format: String = "lrc",
        @Query("trans") trans: Boolean = false
    ): ResponseBody

    @GET("v1/songlist/{id}")
    suspend fun songlist(
        @Path("id") id: Long,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100
    ): JsonElement

    @GET("v1/album/{mid}")
    suspend fun album(@Path("mid") mid: String): JsonElement

    @GET("v1/album/{mid}/songs")
    suspend fun albumSongs(
        @Path("mid") mid: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100
    ): JsonElement

    @GET("v1/singer/{mid}")
    suspend fun singer(@Path("mid") mid: String): JsonElement

    @GET("v1/singer/{mid}/songs")
    suspend fun singerSongs(
        @Path("mid") mid: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100
    ): JsonElement

    @GET("v1/singer/{mid}/albums")
    suspend fun singerAlbums(
        @Path("mid") mid: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100
    ): JsonElement

    @GET("v1/top")
    suspend fun topLists(): JsonElement

    @GET("v1/top/{id}")
    suspend fun topDetail(
        @Path("id") id: Int,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100
    ): JsonElement

    @GET("v1/mv/{vid}")
    suspend fun mvDetail(
        @Path("vid") vid: String,
        @Query("source") source: String = "qq"
    ): JsonElement

    @GET("v1/recommend")
    suspend fun recommend(
        @Query("type") type: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20,
        @Query("region") region: Int = 5
    ): JsonElement

    // ---------------- 账号登录（会话 Cookie qr_session） ----------------

    @POST("api/auth/login")
    suspend fun login(@Body body: RequestBody): JsonElement

    @GET("api/auth/me")
    suspend fun me(): JsonElement

    /** 用会话 Cookie 换取/轮换 API Token（旧 Token 会立即失效）。 */
    @POST("api/auth/token")
    suspend fun authToken(): JsonElement

    @POST("api/auth/logout")
    suspend fun logout(): JsonElement
}
