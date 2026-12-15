package com.muyun.yunyin.android.api

import kotlinx.serialization.json.JsonElement
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * qqmr 中转后端 `/v1` 接口（见 .docs/relay_docs.md）。
 * 返回体原样透传 QQ 音乐 JSON，解析交给 QqJson。
 */
interface QqService {

    @GET("v1/health")
    suspend fun health(): JsonElement

    @GET("v1/search")
    suspend fun search(
        @Query("keyword") keyword: String,
        @Query("type") type: String = "song",
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20
    ): JsonElement

    @GET("v1/netease/search")
    suspend fun neteaseSearch(
        @Query("keyword") keyword: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 30
    ): JsonElement

    @GET("v1/kugou/search")
    suspend fun kugouSearch(
        @Query("keyword") keyword: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 30
    ): JsonElement

    @GET("v1/bili/search")
    suspend fun biliSearch(
        @Query("keyword") keyword: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 30
    ): JsonElement

    @GET("v1/suggest")
    suspend fun suggest(
        @Query("keyword") keyword: String,
        @Query("source") source: String? = null,
        @Query("limit") limit: Int = 8
    ): JsonElement

    @GET("v1/search/hotkey")
    suspend fun hotKey(): JsonElement

    @GET("v1/search/complete")
    suspend fun complete(
        @Query("keyword") keyword: String
    ): JsonElement

    @GET("v1/song/{mid}")
    suspend fun songDetail(@Path("mid") mid: String): JsonElement

    @POST("v1/song/batch")
    suspend fun songBatch(@Body body: RequestBody): JsonElement

    @GET("v1/song/{mid}/url")
    suspend fun songUrl(
        @Path("mid") mid: String,
        @Query("quality") quality: String
    ): JsonElement

    @GET("v1/song/{mid}/qualities")
    suspend fun songQualities(@Path("mid") mid: String): JsonElement

    @GET("v1/song/{mid}/similar")
    suspend fun songSimilar(@Path("mid") mid: String): JsonElement

    @GET("v1/song/{mid}/playlists")
    suspend fun songPlaylists(@Path("mid") mid: String): JsonElement

    @GET("v1/lyric/{mid}")
    suspend fun lyric(
        @Path("mid") mid: String,
        @Query("format") format: String = "timed",
        @Query("trans") trans: Boolean = false,
        @Query("roma") roma: Boolean = false
    ): JsonElement

    /** 回退：`format=lrc` 返回 text/plain，用原始 ResponseBody 读取。 */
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
        @Query("num") num: Int = 100,
        @Query("order") order: Int? = null
    ): JsonElement

    @GET("v1/singer/{mid}/albums")
    suspend fun singerAlbums(
        @Path("mid") mid: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100,
        @Query("order") order: Int? = null
    ): JsonElement

    @GET("v1/top")
    suspend fun topLists(): JsonElement

    @GET("v1/top/{id}")
    suspend fun topDetail(
        @Path("id") id: Int,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100
    ): JsonElement

    @GET("v1/recommend")
    suspend fun recommend(
        @Query("type") type: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20,
        @Query("region") region: Int = 5
    ): JsonElement

    @GET("v1/comments")
    suspend fun comments(
        @Query("mid") mid: String,
        @Query("type") type: String = "hot",
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20
    ): JsonElement

    // ---------------- 账号登录（前台会话 Cookie qr_session） ----------------

    @POST("api/auth/login")
    suspend fun login(@Body body: RequestBody): JsonElement

    @GET("api/auth/me")
    suspend fun me(): JsonElement

    /** 用会话 Cookie 换取/轮换 API Token（旧 Token 会立即失效）。 */
    @POST("api/auth/token")
    suspend fun authToken(): JsonElement

    /** 电视扫码确认登录（需要账号 Cookie/Token，不要用电视设备 Token） */
    @POST("api/auth/device/confirm")
    suspend fun confirmDeviceLogin(@Body body: RequestBody): JsonElement

    /** 网页端扫码登录确认（使用当前登录成员 Token） */
    @POST("api/auth/web/qr/confirm")
    suspend fun confirmWebLogin(@Body body: RequestBody): JsonElement

    /** 当前账号已登录的电视设备列表 */
    @GET("api/auth/device/tokens")
    suspend fun deviceTokens(): JsonElement

    @DELETE("api/auth/device/tokens/{id}")
    suspend fun deleteDeviceToken(@Path("id") id: String): JsonElement

    /** 公告（公开接口） */
    /** 远程唤醒电脑（需要登录态 / 成员 Token） */
    @POST("api/wake")
    suspend fun wake(@Body body: RequestBody): JsonElement

    @GET("api/announcement")
    suspend fun announcement(): JsonElement

    /** 意见反馈（登录态可选，未登录也可提交） */
    @POST("api/feedback")
    suspend fun submitFeedback(@Body body: RequestBody): JsonElement

    /** 我的反馈与回复（可选） */
    @GET("api/feedback/mine")
    suspend fun myFeedback(): JsonElement

    @POST("api/auth/logout")
    suspend fun logout(): JsonElement

    @GET("v1/mv/{vid}")
    suspend fun mvDetail(
        @Path("vid") vid: String,
        @Query("source") source: String = "qq"
    ): JsonElement

    /** 赞助信息（公开接口，无需鉴权） */
    @GET("api/sponsor")
    suspend fun sponsor(): JsonElement

    @GET("v1/mv/search")
    suspend fun mvSearch(
        @Query("mid") midQuery: String,
        @Query("qn") qn: Int = 80
    ): JsonElement
}
