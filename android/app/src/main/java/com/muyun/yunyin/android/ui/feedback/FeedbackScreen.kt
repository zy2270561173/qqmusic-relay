package com.muyun.yunyin.android.ui.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.BuildConfig
import com.muyun.yunyin.android.api.AuthState
import com.muyun.yunyin.android.data.AppLog
import com.muyun.yunyin.android.data.FeedbackInfo
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.ui.components.BrandCard
import com.muyun.yunyin.android.ui.components.GradientButton
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 意见反馈（品牌卡片样式）：内容 + 联系方式（必填）+ 可选最近日志（≤100KB），
 * 登录/未登录都可提交；成功提示「已收到反馈」。
 */
@Composable
fun FeedbackScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = LocalYunExtra.current
    val scope = rememberCoroutineScope()
    val authState by ServiceLocator.auth.state.collectAsState()
    val loggedIn = authState is AuthState.LoggedIn
    var content by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var includeLogs by remember { mutableStateOf(true) }
    var submitting by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var mine by remember { mutableStateOf<List<FeedbackInfo>>(emptyList()) }

    fun loadMine() {
        scope.launch {
            ServiceLocator.misc.myFeedback().onSuccess { mine = it }
        }
    }

    LaunchedEffect(Unit) { loadMine() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(onBack = onBack, title = "意见反馈")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            BrandCard(
                icon = Icons.Rounded.Feedback,
                iconTint = MaterialTheme.colorScheme.primary,
                title = "意见反馈",
                subtitle = if (loggedIn) "已登录 · 反馈会关联当前账号"
                else "未登录也可提交 · 请务必填写联系方式"
            ) {
                OutlinedTextField(
                    value = content,
                    onValueChange = {
                        content = it
                        error = null
                        success = false
                    },
                    label = { Text("反馈内容 *") },
                    placeholder = { Text("描述遇到的问题或建议…") },
                    minLines = 4,
                    maxLines = 8,
                    enabled = !submitting,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = contact,
                    onValueChange = {
                        contact = it
                        error = null
                        success = false
                    },
                    label = { Text("联系方式 *") },
                    placeholder = { Text("邮箱 / QQ / 微信，方便回复你") },
                    singleLine = true,
                    enabled = !submitting,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "附带最近日志",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "仅本机最近运行日志，最多 100KB，便于定位问题",
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.textFaint
                        )
                    }
                    Switch(
                        checked = includeLogs,
                        onCheckedChange = { includeLogs = it },
                        enabled = !submitting
                    )
                }
                Spacer(Modifier.height(14.dp))
                GradientButton(
                    label = if (submitting) "提交中…" else "提交反馈",
                    onClick = {
                        if (content.isBlank()) {
                            error = "请填写反馈内容"
                            return@GradientButton
                        }
                        if (contact.isBlank()) {
                            error = "请填写联系方式"
                            return@GradientButton
                        }
                        submitting = true
                        error = null
                        success = false
                        scope.launch {
                            val logs = if (includeLogs) {
                                withContext(Dispatchers.IO) { AppLog.collect() }
                            } else ""
                            val result = ServiceLocator.misc.submitFeedback(
                                content = content.trim(),
                                contact = contact.trim(),
                                version = BuildConfig.VERSION_NAME,
                                logs = logs
                            )
                            submitting = false
                            result.fold(
                                onSuccess = {
                                    success = true
                                    content = ""
                                    error = null
                                    loadMine()
                                },
                                onFailure = { error = it.message ?: "提交失败" }
                            )
                        }
                    },
                    enabled = !submitting,
                    loading = submitting,
                    modifier = Modifier.fillMaxWidth()
                )

                if (success) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "已收到反馈",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                error?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (mine.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = "我的反馈",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    mine.forEach { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = item.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 3
                            )
                            if (item.status.isNotBlank()) {
                                Text(
                                    text = "状态：${item.status}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extra.textFaint
                                )
                            }
                            if (item.reply.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "回复：${item.reply}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}
