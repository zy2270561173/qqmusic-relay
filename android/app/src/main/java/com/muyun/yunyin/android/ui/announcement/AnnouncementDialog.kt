package com.muyun.yunyin.android.ui.announcement

import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.muyun.yunyin.android.data.Announcement
import com.muyun.yunyin.android.ui.components.BrandDialog

/** 公告弹窗（品牌卡片样式）：标题 / 正文（保留换行、可滚动）/ 可选链接。 */
@Composable
fun AnnouncementDialog(
    info: Announcement,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val hasLink = info.link.isNotBlank()

    BrandDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Rounded.Campaign,
        iconTint = MaterialTheme.colorScheme.primary,
        title = info.title.ifBlank { "公告" },
        body = info.content,
        linkLabel = if (hasLink) "查看链接" else null,
        onLink = if (hasLink) {
            {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.link)))
                }
            }
        } else null,
        primaryLabel = "知道了",
        onPrimary = onDismiss,
        secondaryLabel = null
    )
}
