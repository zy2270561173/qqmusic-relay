package com.muyun.yunyin.tv.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 应用内更新：DownloadManager 下载 APK → FileProvider 拉起系统安装器。
 *
 * 电视上通常没有浏览器，「未知来源安装」需要用户在系统设置里授权一次。
 */
class ApkUpdater(private val context: Context) {

    fun canInstallPackages(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
    }

    fun openUnknownSourcesSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * 下载并安装。回调只传简短状态文案（下载进度/错误），
     * 真正的安装 Intent 由本类直接拉起。
     */
    suspend fun downloadAndInstall(
        release: ReleaseInfo,
        onStatus: (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val apkUrl = release.apkUrl
        if (apkUrl.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("该 Release 没有附带 APK"))
        }
        if (!canInstallPackages()) {
            openUnknownSourcesSettings()
            return@withContext Result.failure(
                IllegalStateException("请先在系统设置里允许「沄音 TV」安装未知来源应用")
            )
        }

        runCatching {
            val fileName = "yunyin-tv-${release.version}.apk"
            val request = DownloadManager.Request(Uri.parse(apkUrl))
                .setTitle("沄音 TV ${release.tagName}")
                .setDescription("正在下载更新…")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(
                    context,
                    Environment.DIRECTORY_DOWNLOADS,
                    fileName
                )
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)

            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val downloadId = manager.enqueue(request)
            onStatus("开始下载…")

            val file = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                fileName
            )

            // 轮询下载状态：比广播可靠（TV 上部分系统会裁剪隐式广播）
            repeat(MAX_POLLS) {
                delay(POLL_INTERVAL_MS)
                val info = query(manager, downloadId) ?: return@repeat
                when (info.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        if (!file.exists() || file.length() <= 0L) {
                            error("下载完成但 APK 文件不存在")
                        }
                        onStatus("下载完成，正在打开安装器…")
                        install(file)
                        return@runCatching
                    }

                    DownloadManager.STATUS_FAILED -> {
                        val reason = when (info.reason) {
                            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "存储空间不足"
                            DownloadManager.ERROR_HTTP_DATA_ERROR -> "网络数据错误"
                            DownloadManager.ERROR_CANNOT_RESUME -> "断点续传失败"
                            else -> "下载失败（${info.reason}）"
                        }
                        error(reason)
                    }

                    else -> {
                        val percent = if (info.total > 0) {
                            (info.downloaded * 100 / info.total).toInt()
                        } else {
                            -1
                        }
                        onStatus(
                            if (percent >= 0) "下载中 $percent%（${info.downloaded / 1024 / 1024}MB）"
                            else "下载中…"
                        )
                    }
                }
            }
            error("下载超时，请稍后在设置中重试")
        }.recoverCatching { throw it }
    }

    private data class DownloadInfo(val status: Int, val downloaded: Long, val total: Long, val reason: Int)

    private fun query(manager: DownloadManager, id: Long): DownloadInfo? {
        val cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return null
        return cursor.use {
            if (!it.moveToFirst()) return@use null
            DownloadInfo(
                status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                downloaded = it.getLong(
                    it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                ),
                total = it.getLong(
                    it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                ),
                reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            )
        }
    }

    private fun install(file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    companion object {
        private const val POLL_INTERVAL_MS = 1500L
        private const val MAX_POLLS = 1200 // 约 30 分钟
    }
}
