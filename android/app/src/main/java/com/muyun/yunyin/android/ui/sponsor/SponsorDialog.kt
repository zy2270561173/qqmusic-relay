package com.muyun.yunyin.android.ui.sponsor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import com.muyun.yunyin.android.api.SponsorInfo
import com.muyun.yunyin.android.ui.theme.LocalYunExtra

/**
 * 赞助支持对话框：标题、说明、二维码（Coil 加载 `baseUrl + qr_url`），
 * 底部提示「长按识别 / 扫码支持」。
 */
@Composable
fun SponsorDialog(
    info: SponsorInfo,
    qrUrl: String,
    onDismiss: () -> Unit
) {
    val extra = LocalYunExtra.current
    var loadFailed by remember(qrUrl) { mutableStateOf(false) }
    var loading by remember(qrUrl) { mutableStateOf(qrUrl.isNotBlank()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(info.title.ifBlank { "赞助支持" })
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (info.description.isNotBlank()) {
                    Text(
                        text = info.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                }

                Box(
                    modifier = Modifier
                        .size(220.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        qrUrl.isBlank() -> Text(
                            text = "二维码暂不可用",
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.textFaint
                        )

                        loadFailed -> Text(
                            text = "二维码加载失败\n请检查网络后重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )

                        else -> {
                            AsyncImage(
                                model = qrUrl,
                                contentDescription = "赞助二维码",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp),
                                onLoading = { loading = true },
                                onSuccess = { loading = false; loadFailed = false },
                                onError = { _: AsyncImagePainter.State.Error ->
                                    loading = false
                                    loadFailed = true
                                }
                            )
                            if (loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "长按识别 / 扫码支持",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.textFaint
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
