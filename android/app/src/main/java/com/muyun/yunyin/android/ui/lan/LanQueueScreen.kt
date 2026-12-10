package com.muyun.yunyin.android.ui.lan

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.remote.LanQueue
import com.muyun.yunyin.android.remote.LanQueueItem
import com.muyun.yunyin.android.remote.LanPlaylist
import com.muyun.yunyin.android.remote.LanStatus
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.ui.components.CoverImage
import com.muyun.yunyin.android.ui.components.EmptyState
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.rememberLoad
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import android.widget.Toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class QueueRow(
    val item: LanQueueItem,
    val originalIndex: Int,
    val uid: Long
)

/**
 * 「已点队列」：拉取当前连接设备的 `/api/queue`，
 * 支持上移/下移（兜底）与长按拖拽排序（队列较短时），松手后调用 `/api/queue/reorder`。
 */
@Composable
fun LanQueueScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lanState by ServiceLocator.lan.state.collectAsState()
    val connected = lanState as? LanState.Connected
    var refresh by remember { mutableIntStateOf(0) }
    var reordering by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<QueueRow?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var localRows by remember { mutableStateOf<List<QueueRow>?>(null) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val rowHeightPx = with(density) { 72.dp.toPx() }

    val state = rememberLoad(connected?.host?.key to refresh) {
        ServiceLocator.lan.queue()
    }
    var status by remember { mutableStateOf<LanStatus?>(null) }
    val ws by ServiceLocator.lan.wsSnapshot.collectAsState()
    val wsConnected by ServiceLocator.lan.wsConnected.collectAsState()

    // WebSocket 推送到新队列时刷新本地列表
    LaunchedEffect(ws?.queue) {
        if (ws?.queue != null) refresh++
    }

    LaunchedEffect(connected?.host?.key) {
        if (connected == null) return@LaunchedEffect
        while (true) {
            ServiceLocator.lan.status().onSuccess { status = it }
            delay(1500)
        }
    }

    var playlists by remember { mutableStateOf<List<LanPlaylist>>(emptyList()) }
    LaunchedEffect(connected?.host?.key) {
        if (connected == null) return@LaunchedEffect
        ServiceLocator.lan.libraryPlaylists().onSuccess { playlists = it }
    }

    // 服务器数据刷新后同步本地拖拽副本
    LaunchedEffect(state) {
        val loaded = (state as? LoadState.Success)?.data
        if (loaded != null && draggingId == null) {
            localRows = loaded.items.mapIndexed { index, item ->
                QueueRow(item, index, index.toLong())
            }
        }
    }

    fun submitReorder(from: Int, to: Int) {
        if (reordering || from == to || from < 0 || to < 0) return
        reordering = true
        scope.launch {
            ServiceLocator.lan.reorder(from, to)
            reordering = false
            refresh++
        }
    }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun performDelete(index: Int) {
        if (deleting) return
        deleting = true
        actionError = null
        scope.launch {
            val result = ServiceLocator.lan.deleteQueueItem(index)
            deleting = false
            result.fold(
                onSuccess = { toast("已删除") },
                onFailure = {
                    actionError = it.message ?: "删除失败"
                    toast(actionError ?: "删除失败")
                }
            )
            refresh++
        }
    }

    fun performClear() {
        if (deleting) return
        deleting = true
        actionError = null
        scope.launch {
            val result = ServiceLocator.lan.clearQueue()
            deleting = false
            result.fold(
                onSuccess = { toast("队列已清空") },
                onFailure = {
                    actionError = it.message ?: "清空失败"
                    toast(actionError ?: "清空失败")
                }
            )
            refresh++
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        val canClear = (state as? LoadState.Success)?.data?.items?.isNotEmpty() == true
        DetailTopBar(
            onBack = onBack,
            title = "已点队列",
            actions = {
                if (canClear) {
                    TextButton(
                        enabled = !deleting,
                        onClick = { showClearConfirm = true }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "清空",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                IconButton(onClick = { refresh++ }) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新队列",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        if (connected == null) {
            EmptyState(text = "请先在「连接电脑」里连接设备")
            return@Column
        }

        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(current.message, onRetry = { refresh++ })
            is LoadState.Success -> {
                val queue = current.data
                val rows = localRows ?: queue.items.mapIndexed { index, item ->
                    QueueRow(item, index, index.toLong())
                }
                if (rows.isEmpty()) {
                    EmptyState(text = "队列是空的，去点一首歌吧")
                    return@Column
                }

                CurrentDeviceHeader(
                    deviceName = connected.host.name,
                    deviceLabel = connected.info?.deviceLabel ?: "电脑",
                    queue = queue,
                    realtime = wsConnected
                )

                QueueTransportBar(
                    status = status,
                    onTogglePlay = {
                        scope.launch {
                            ServiceLocator.lan.togglePlay()
                            delay(250)
                            ServiceLocator.lan.status().onSuccess { status = it }
                            refresh++
                        }
                    },
                    onPrevious = {
                        scope.launch {
                            ServiceLocator.lan.previous()
                            delay(250)
                            ServiceLocator.lan.status().onSuccess { status = it }
                            refresh++
                        }
                    },
                    onNext = {
                        scope.launch {
                            ServiceLocator.lan.next()
                            delay(250)
                            ServiceLocator.lan.status().onSuccess { status = it }
                            refresh++
                        }
                    }
                )

                if (playlists.isNotEmpty()) {
                    LibraryPlaylistSection(playlists)
                }

                actionError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                }

                if (rows.size <= 60) {
                    // 短队列：支持长按拖拽
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        rows.forEachIndexed { index, row ->
                            key(row.uid) {
                                QueueRowView(
                                    position = index,
                                    item = row.item,
                                    canDrag = true,
                                    dragging = draggingId == row.uid,
                                    enabled = !reordering,
                                    onMoveUp = {
                                        submitReorder(row.originalIndex, row.originalIndex - 1)
                                    },
                                    onMoveDown = {
                                        submitReorder(row.originalIndex, row.originalIndex + 1)
                                    },
                                    onDelete = {
                                        if (row.item.current) pendingDelete = row
                                        else performDelete(row.originalIndex)
                                    },
                                    deleting = deleting,
                                    modifier = Modifier
                                        .zIndex(if (draggingId == row.uid) 1f else 0f)
                                        .graphicsLayer {
                                            translationY = if (draggingId == row.uid) dragOffset else 0f
                                        }
                                        .pointerInput(row.uid) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    draggingId = row.uid
                                                    dragOffset = 0f
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    dragOffset += amount.y
                                                    val current = localRows ?: return@detectDragGesturesAfterLongPress
                                                    val from = current.indexOfFirst { it.uid == row.uid }
                                                    if (from < 0) return@detectDragGesturesAfterLongPress
                                                    when {
                                                        dragOffset > rowHeightPx / 2 && from < current.lastIndex -> {
                                                            val next = current.toMutableList()
                                                            next.add(from + 1, next.removeAt(from))
                                                            localRows = next
                                                            dragOffset -= rowHeightPx
                                                        }

                                                        dragOffset < -rowHeightPx / 2 && from > 0 -> {
                                                            val next = current.toMutableList()
                                                            next.add(from - 1, next.removeAt(from))
                                                            localRows = next
                                                            dragOffset += rowHeightPx
                                                        }
                                                    }
                                                },
                                                onDragEnd = {
                                                    val current = localRows
                                                    val finalIndex = current
                                                        ?.indexOfFirst { it.uid == row.uid } ?: -1
                                                    draggingId = null
                                                    dragOffset = 0f
                                                    if (finalIndex >= 0) {
                                                        submitReorder(row.originalIndex, finalIndex)
                                                    }
                                                },
                                                onDragCancel = {
                                                    draggingId = null
                                                    dragOffset = 0f
                                                    refresh++
                                                }
                                            )
                                        }
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                } else {
                    // 长队列用 LazyColumn，仅提供上移/下移
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        itemsIndexed(rows, key = { _, row -> row.uid }) { index, row ->
                            QueueRowView(
                                position = index,
                                item = row.item,
                                canDrag = false,
                                dragging = false,
                                enabled = !reordering,
                                onMoveUp = {
                                    submitReorder(row.originalIndex, row.originalIndex - 1)
                                },
                                onMoveDown = {
                                    submitReorder(row.originalIndex, row.originalIndex + 1)
                                },
                                onDelete = {
                                    if (row.item.current) pendingDelete = row
                                    else performDelete(row.originalIndex)
                                },
                                deleting = deleting
                            )
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }

    pendingDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { if (!deleting) pendingDelete = null },
            title = { Text("删除当前播放的歌曲？") },
            text = {
                Text("将删除《${row.item.name}》，桌面端会自动切到下一首。")
            },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        val index = row.originalIndex
                        pendingDelete = null
                        performDelete(index)
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { pendingDelete = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { if (!deleting) showClearConfirm = false },
            title = { Text("清空队列（保留当前播放）？") },
            text = { Text("将删除队列中除当前播放外的所有歌曲，桌面端正在播放的歌曲不受影响。") },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        showClearConfirm = false
                        performClear()
                    }
                ) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { showClearConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun CurrentDeviceHeader(
    deviceName: String,
    deviceLabel: String,
    queue: LanQueue,
    realtime: Boolean = false
) {
    val extra = LocalYunExtra.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(extra.glass)
            .padding(12.dp)
    ) {
        Text(
            text = "$deviceName · $deviceLabel" + if (realtime) " · 实时" else "",
            style = MaterialTheme.typography.labelMedium,
            color = if (realtime) MaterialTheme.colorScheme.primary
            else LocalYunExtra.current.textFaint
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = queue.currentSong?.let { "正在播放：${it.name}" }
                ?: if (queue.isPlaying) "设备正在播放" else "设备未在播放",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "共 ${queue.items.size} 首 · 长按拖动或点箭头调整顺序",
            style = MaterialTheme.typography.labelSmall,
            color = extra.textFaint
        )
    }
}

@Composable
private fun QueueRowView(
    position: Int,
    item: LanQueueItem,
    canDrag: Boolean,
    dragging: Boolean,
    enabled: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    deleting: Boolean,
    modifier: Modifier = Modifier
) {
    val extra = LocalYunExtra.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    dragging -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                    item.current -> MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                    else -> androidx.compose.ui.graphics.Color.Transparent
                }
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.width(28.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = (position + 1).toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (item.current) MaterialTheme.colorScheme.primary else extra.textFaint
            )
        }
        CoverImage(
            url = item.picUrl,
            modifier = Modifier.size(44.dp),
            corner = 10.dp
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (item.current) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (item.current) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (item.current) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "播放中",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                text = buildString {
                    append(item.artist)
                    if (item.requester.isNotBlank()) append(" · 点歌：${item.requester}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = extra.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onMoveUp,
            enabled = enabled && position > 0,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ArrowUpward,
                contentDescription = "上移",
                tint = if (enabled && position > 0) MaterialTheme.colorScheme.onSurfaceVariant
                else extra.textFaint.copy(alpha = 0.35f),
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onMoveDown,
            enabled = enabled,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ArrowDownward,
                contentDescription = "下移",
                tint = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
                else extra.textFaint.copy(alpha = 0.35f),
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onDelete,
            enabled = enabled && !deleting,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "删除",
                tint = if (enabled && !deleting) MaterialTheme.colorScheme.error
                else extra.textFaint.copy(alpha = 0.35f),
                modifier = Modifier.size(18.dp)
            )
        }
        if (canDrag) {
            Text(
                text = "⋮⋮",
                style = MaterialTheme.typography.labelSmall,
                color = extra.textFaint,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }
}

/** 队列页顶部的迷你遥控条：播放/暂停、上一首、下一首与进度。 */
@Composable
private fun QueueTransportBar(
    status: LanStatus?,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    val extra = LocalYunExtra.current
    val duration = status?.durationMs ?: 0L
    val position = status?.positionMs ?: 0L
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(extra.glass)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrevious, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "上一首",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(onClick = onTogglePlay, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = if (status?.isPlaying == true) Icons.Rounded.Pause
                    else Icons.Rounded.PlayArrow,
                    contentDescription = if (status?.isPlaying == true) "暂停" else "播放",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "下一首",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = status?.name?.ifBlank { "未在播放" } ?: "读取状态…",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${formatRemoteTime(position)} / ${formatRemoteTime(duration)}",
                style = MaterialTheme.typography.labelSmall,
                color = extra.textFaint
            )
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
        )
    }
}

private fun formatRemoteTime(millis: Long): String {
    if (millis <= 0) return "00:00"
    val total = millis / 1000
    return "%02d:%02d".format(total / 60, total % 60)
}

/** 成员歌单：桌面端 DELETE 接口尚未提供时只展示，删除按钮隐藏并提示。 */
@Composable
private fun LibraryPlaylistSection(playlists: List<LanPlaylist>) {
    val extra = LocalYunExtra.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(extra.glass)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = "成员歌单",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold
        )
        playlists.take(5).forEach { playlist ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CoverImage(
                    url = playlist.coverUrl,
                    modifier = Modifier.size(32.dp),
                    corner = 8.dp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${playlist.songCount} 首",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.textFaint
                )
            }
        }
        Text(
            text = "歌单删除需桌面端更新后支持（当前版本暂无接口）",
            style = MaterialTheme.typography.labelSmall,
            color = extra.textFaint
        )
    }
}
