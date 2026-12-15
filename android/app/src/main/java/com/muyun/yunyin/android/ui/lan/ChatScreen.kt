package com.muyun.yunyin.android.ui.lan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.muyun.yunyin.android.api.AuthState
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.remote.ChatEmoji
import com.muyun.yunyin.android.remote.ChatMessage
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 局域网聊天室：连接桌面端 `ws://desktop/ws/chat`，支持文本/表情、历史记录、
 * 断线自动重连（3 秒）与本地发送限频。
 */
@Composable
fun ChatScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = LocalYunExtra.current
    val scope = rememberCoroutineScope()
    val lanState by ServiceLocator.lan.state.collectAsState()
    val connected = lanState as? LanState.Connected
    val auth by ServiceLocator.auth.state.collectAsState()
    val mine = (auth as? AuthState.LoggedIn)?.user
    val myName = mine?.displayName?.ifBlank { "手机用户" } ?: "手机用户"
    val myAvatar = mine?.avatarUrl.orEmpty()
    val chat = ServiceLocator.lan.chat
    val messages by chat.messages.collectAsState()
    val wsConnected by chat.connected.collectAsState()
    val error by chat.error.collectAsState()

    var input by remember { mutableStateOf("") }
    var emojis by remember { mutableStateOf<List<ChatEmoji>>(emptyList()) }
    var showEmojiPanel by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(connected?.host?.key) {
        if (connected == null) return@LaunchedEffect
        ServiceLocator.lan.chatEmojis().onSuccess { emojis = it }
        // 断线重连：每 3 秒检查一次
        while (isActive) {
            if (!chat.connected.value) {
                chat.connect(connected.host, myName, myAvatar)
            }
            delay(3_000)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(
            onBack = onBack,
            title = "聊天室",
            actions = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (wsConnected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error
                            )
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (wsConnected) "已连接" else "重连中…",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.textFaint
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
        )

        if (connected == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "请先在「连接电脑」里连接设备",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.textFaint
                )
            }
            return@Column
        }

        if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (wsConnected) "还没有消息，打个招呼吧" else "正在连接聊天室…",
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.textFaint
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 16.dp, vertical = 8.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages.size, key = { messages[it].id + "_" + messages[it].time }) { index ->
                    ChatBubble(
                        message = messages[index],
                        mine = messages[index].name == myName,
                        emoji = emojis.firstOrNull { it.code == messages[index].emoji }
                    )
                }
            }
        }

        error?.let { message ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { chat.clearError() }) { Text("知道了") }
            }
        }

        if (showEmojiPanel) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(emojis.size) { index ->
                    val emoji = emojis[index]
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                chat.send(text = emoji.label.ifBlank { emoji.code }, emoji = emoji.code)
                                showEmojiPanel = false
                            }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (emoji.url.isNotBlank()) {
                            AsyncImage(
                                model = emoji.url,
                                contentDescription = emoji.label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(40.dp)
                            )
                        } else {
                            Text(text = emoji.code, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            text = emoji.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.textFaint,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { showEmojiPanel = !showEmojiPanel },
                enabled = emojis.isNotEmpty()
            ) {
                Icon(
                    imageVector = Icons.Rounded.EmojiEmotions,
                    contentDescription = "表情",
                    tint = if (showEmojiPanel) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("说点什么…") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    if (input.isNotBlank() && chat.send(input.trim())) {
                        input = ""
                    }
                },
                enabled = input.isNotBlank()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Send,
                    contentDescription = "发送",
                    tint = if (input.isNotBlank()) MaterialTheme.colorScheme.primary
                    else extra.textFaint
                )
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    mine: Boolean,
    emoji: ChatEmoji?
) {
    val extra = LocalYunExtra.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (!mine) {
            ChatAvatar(message.avatar, message.name)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            modifier = Modifier.fillMaxWidth(0.78f)
        ) {
            Text(
                text = "${if (mine) "我" else message.name} · ${formatChatTime(message.time)}",
                style = MaterialTheme.typography.labelSmall,
                color = extra.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                        else extra.glass
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                if (emoji != null && emoji.url.isNotBlank()) {
                    AsyncImage(
                        model = emoji.url,
                        contentDescription = emoji.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(64.dp)
                    )
                } else if (message.emoji.isNotBlank()) {
                    Text(
                        text = "[${emoji?.label ?: message.emoji}]",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (message.text.isNotBlank() && message.text != message.emoji) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (mine) FontWeight.Medium else FontWeight.Normal
                    )
                }
            }
        }
        if (mine) {
            Spacer(Modifier.width(8.dp))
            ChatAvatar(message.avatar.ifBlank { "" }, message.name)
        }
    }
}

@Composable
private fun ChatAvatar(url: String, name: String) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = name.take(1).uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

private fun formatChatTime(time: Long): String {
    if (time <= 0) return ""
    val millis = if (time < 10_000_000_000L) time * 1000 else time
    val sdf = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(millis))
}
