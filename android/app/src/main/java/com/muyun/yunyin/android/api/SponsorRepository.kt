package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.SettingsRepository
import kotlinx.serialization.json.JsonObject

/** `GET /api/sponsor` 的返回。 */
data class SponsorInfo(
    val enabled: Boolean = false,
    val title: String = "",
    val description: String = "",
    /** 相对路径，例如 `/api/sponsor/qr?v=123` */
    val qrUrl: String = "",
    val custom: JsonObject? = null
)

/**
 * 赞助信息（中转后端公开接口，无需鉴权）。
 * 二维码地址按 `baseUrl + qr_url` 拼成绝对地址，交给 Coil 加载。
 */
class SponsorRepository(
    private val service: QqService,
    private val settings: SettingsRepository
) {

    suspend fun sponsor(): Result<SponsorInfo> = runCatching {
        val body = service.sponsor().toString()
        parseSponsor(body) ?: error("赞助信息解析失败")
    }

    /** 二维码绝对地址：`baseUrl + qr_url`（qr_url 已带 `?v=` 版本参数）。 */
    fun qrUrl(info: SponsorInfo): String = absoluteSponsorQr(settings.current.baseUrl, info.qrUrl)
}

/** 解析 `/api/sponsor`：兼容 `{code,data:{...}}` 与直接对象。 */
fun parseSponsor(body: String): SponsorInfo? {
    val root = QqJson.obj(body) ?: return null
    val data = (root["data"] as? JsonObject) ?: root
    val enabled = data.str("enabled")?.toBoolean() ?: false
    return SponsorInfo(
        enabled = enabled,
        title = data.str("title") ?: "赞助支持",
        description = data.str("description") ?: "",
        qrUrl = data.str("qr_url", "qrUrl", "qr") ?: "",
        custom = data["custom"] as? JsonObject
    )
}

/** `baseUrl` 与二维码相对路径拼接；已是绝对地址则原样返回。 */
fun absoluteSponsorQr(baseUrl: String, qrUrl: String): String {
    if (qrUrl.isBlank()) return ""
    if (qrUrl.startsWith("http://") || qrUrl.startsWith("https://")) return qrUrl
    return baseUrl.trimEnd('/') + "/" + qrUrl.trimStart('/')
}
