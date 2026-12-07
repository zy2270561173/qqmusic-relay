package com.muyun.yunyin.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.muyun.yunyin.android.api.AuthUser

/**
 * 成员头像：优先显示中转后台个人中心上传的头像，未上传时用昵称首字 + 品牌渐变兜底。
 *
 * 头像 URL 已是带 `?v=版本号` 的绝对地址，版本变化时 Coil 会当作新 key 重新请求，
 * 因此更换头像后能自动刷新。
 */
@Composable
fun UserAvatar(
    user: AuthUser?,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    onClick: (() -> Unit)? = null
) {
    val shaped = modifier
        .size(size)
        .clip(CircleShape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)

    Box(
        modifier = shaped.background(
            Brush.linearGradient(listOf(Color(0xFF22C55E), Color(0xFF0EA5E9)))
        ),
        contentAlignment = Alignment.Center
    ) {
        val avatar = user?.avatarUrl.orEmpty()
        if (avatar.isNotBlank()) {
            AsyncImage(
                model = avatar,
                contentDescription = "头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        } else {
            Text(
                text = user?.avatarFallback ?: "沄",
                style = TextStyle(
                    fontSize = (size.value * 0.42f).sp,
                    fontWeight = FontWeight.Black
                ),
                color = Color.Black
            )
        }
    }
}

/** 小尺寸 VIP 角标。 */
@Composable
fun VipBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(Color(0xFFF5B301).copy(alpha = 0.18f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "VIP",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = Color(0xFFF5B301),
            fontWeight = FontWeight.Bold
        )
    }
}
