package com.muyun.yunyin.android.ui.lyric

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.Lyric
import com.muyun.yunyin.android.model.LyricChar
import com.muyun.yunyin.android.model.LyricLine
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.rememberLoad

@Composable
fun rememberLyric(mid: String?): LoadState<Lyric> {
    return rememberLoad(mid) {
        if (mid.isNullOrBlank()) Result.success(Lyric.Empty)
        else ServiceLocator.repository.lyric(mid)
    }
}

/** 单个字的高亮进度 0..1。 */
private fun charProgress(char: LyricChar, positionMs: Long): Float {
    if (char.durationMs <= 0L) {
        return if (positionMs >= char.startMs) 1f else 0f
    }
    val elapsed = positionMs - char.startMs
    return when {
        elapsed <= 0L -> 0f
        elapsed >= char.durationMs -> 1f
        else -> (elapsed.toFloat() / char.durationMs).coerceIn(0f, 1f)
    }
}

private fun highlightColor(
    line: LyricLine,
    positionMs: Long,
    activeColor: Color,
    inactiveColor: Color,
    char: LyricChar
): Color {
    if (positionMs < line.startMs) return inactiveColor
    return lerp(inactiveColor, activeColor, charProgress(char, positionMs))
}

/**
 * 逐字高亮歌词行：桌面端 MusicFull.vue 里 `.word-by-word-lyric` 的 Compose 实现。
 * 没有逐字数据时退化为整行颜色切换。
 */
@Composable
fun LyricLineText(
    line: LyricLine,
    positionMs: Long,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = Color.White.copy(alpha = 0.62f),
    fontSize: TextUnit = 17.sp,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign = TextAlign.Center,
    maxLines: Int = Int.MAX_VALUE
) {
    val baseStyle = TextStyle(
        fontSize = fontSize,
        lineHeight = fontSize * 1.45f,
        fontWeight = fontWeight ?: if (isActive) FontWeight.SemiBold else FontWeight.Normal
    )

    if (!isActive || !line.hasWordByWord) {
        Text(
            text = line.text,
            modifier = modifier,
            style = baseStyle,
            color = if (isActive) activeColor else inactiveColor,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
        return
    }

    val annotated = buildAnnotatedString {
        line.chars.forEach { char ->
            withStyle(
                SpanStyle(
                    color = highlightColor(
                        line = line,
                        positionMs = positionMs,
                        activeColor = activeColor,
                        inactiveColor = inactiveColor,
                        char = char
                    )
                )
            ) {
                append(char.text)
            }
        }
    }

    Text(
        text = annotated,
        modifier = modifier,
        style = baseStyle,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}

/** 播放页里的 3 行歌词预览。 */
@Composable
fun LyricPreview(
    lyric: Lyric,
    positionMs: Long,
    modifier: Modifier = Modifier,
    showTranslation: Boolean = true,
    /** 小屏（低 dp 高度）只显示当前行，避免卡片超出可视区 */
    compact: Boolean = false
) {
    if (lyric.lines.isEmpty()) {
        Text(
            text = "纯音乐，请欣赏",
            modifier = modifier,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.6f)
        )
        return
    }

    val index = lyric.indexAt(positionMs)
    val safeIndex = index.coerceAtLeast(0)
    val current = lyric.lines.getOrNull(safeIndex)
    val previous = lyric.lines.getOrNull(safeIndex - 1)
    val next = lyric.lines.getOrNull(safeIndex + 1)

    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (!compact) previous?.let {
            Text(
                text = it.text,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.35f),
                maxLines = 1,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
        }
        current?.let {
            LyricLineText(
                line = it,
                positionMs = positionMs,
                isActive = true,
                fontSize = 16.sp,
                activeColor = Color(0xFF22C55E),
                inactiveColor = Color.White.copy(alpha = 0.88f),
                maxLines = 2
            )
            if (showTranslation && !it.translation.isNullOrBlank()) {
                Text(
                    text = it.translation,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.55f),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(8.dp))
        }
        if (!compact) next?.let {
            Text(
                text = it.text,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.35f),
                maxLines = 1,
                textAlign = TextAlign.Center
            )
        }
    }
}
