package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.Announcement
import com.muyun.yunyin.android.data.AppLog
import com.muyun.yunyin.android.data.FeedbackInfo
import com.muyun.yunyin.android.data.buildFeedbackPayload
import com.muyun.yunyin.android.data.parseAnnouncement
import com.muyun.yunyin.android.data.parseMyFeedback
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** 公告、意见反馈等非音乐类中转接口。 */
class MiscRepository(private val service: QqService) {

    suspend fun announcement(): Result<Announcement> = runCatching {
        val announcement = parseAnnouncement(service.announcement().toString())
            ?: error("公告解析失败")
        announcement
    }.recoverCatching { error ->
        if (error.message.orEmpty().contains("404")) {
            throw IOException("中转后端版本过旧，暂不支持公告")
        }
        throw error
    }.onFailure { AppLog.log("announcement", "拉取失败: ${it.message}") }

    suspend fun submitFeedback(
        content: String,
        contact: String,
        version: String,
        logs: String
    ): Result<Unit> = runCatching {
        AppLog.log("feedback", "提交反馈，附带日志 ${logs.toByteArray().size} 字节")
        val payload = buildFeedbackPayload(content, contact, version, logs)
            .toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val root = service.submitFeedback(payload) as? JsonObject ?: error("返回格式错误")
        val code = root.str("code")?.toIntOrNull() ?: 0
        if (code != 0) error(root.str("message", "msg") ?: "提交失败")
        Unit
    }.recoverCatching { error ->
        val message = error.message.orEmpty()
        throw when {
            message.contains("404") -> IOException("中转后端版本过旧，暂不支持意见反馈")
            else -> error
        }
    }.onFailure { AppLog.log("feedback", "提交失败: ${it.message}") }

    /** 我的反馈与回复；接口不存在时返回空列表（UI 隐藏）。 */
    suspend fun myFeedback(): Result<List<FeedbackInfo>> = runCatching {
        parseMyFeedback(service.myFeedback().toString())
    }.recoverCatching { error ->
        if (error.message.orEmpty().contains("404")) emptyList() else throw error
    }
}
