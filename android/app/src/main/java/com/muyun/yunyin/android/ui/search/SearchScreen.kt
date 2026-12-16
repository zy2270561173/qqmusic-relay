package com.muyun.yunyin.android.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.api.MusicRepository
import com.muyun.yunyin.android.api.SearchSource
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.Album
import com.muyun.yunyin.android.model.Artist
import com.muyun.yunyin.android.model.Mv
import com.muyun.yunyin.android.remote.LanSong
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.model.Playlist
import com.muyun.yunyin.android.model.SearchType
import com.muyun.yunyin.android.model.Song
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.AlbumCard
import com.muyun.yunyin.android.ui.components.ArtistRow
import com.muyun.yunyin.android.ui.components.EmptyState
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.LanConnectedChip
import com.muyun.yunyin.android.ui.components.MvRow
import com.muyun.yunyin.android.ui.components.PlaylistCard
import com.muyun.yunyin.android.ui.components.SongRow
import com.muyun.yunyin.android.ui.components.rememberLoad
import android.widget.Toast
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class SearchBundle(
    val songs: List<Song> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val mvs: List<Mv> = emptyList()
)

/**
 * 搜索页：搜索框 + 类型 Tab（单曲/歌手/专辑/歌单/MV），
 * 空态展示热搜与历史，对应桌面端 views/search + SearchBar 的移动端形态。
 */
@Composable
fun SearchScreen(
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMv: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenQueue: () -> Unit = {}
) {
    var input by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(SearchType.SONG) }
    var source by remember { mutableStateOf(SearchSource.AGGREGATE) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var refreshKey by remember { mutableStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current

    val settings by ServiceLocator.settings.state.collectAsState()
    val history by ServiceLocator.musicStore.searchHistory.collectAsState()
    val lanState by ServiceLocator.lan.state.collectAsState()

    fun submit(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        input = trimmed
        submitted = trimmed
        suggestions = emptyList()
        ServiceLocator.musicStore.addSearchHistory(trimmed)
        keyboard?.hide()
    }

    // 联想词：输入防抖 250ms；失败/断网静默忽略
    LaunchedEffect(input, source, submitted) {
        if (input.isBlank() || input.trim() == submitted) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(250)
        ServiceLocator.repository.suggest(input.trim(), source, 8)
            .onSuccess { list ->
                if (input.isNotBlank() && input.trim() != submitted) suggestions = list
            }
            .onFailure { suggestions = emptyList() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        SearchInput(
            value = input,
            onValueChange = { input = it },
            onSearch = { submit(input) },
            onClear = { input = "" }
        )

        SourceSelector(
            selected = source,
            onSelect = { next ->
                source = next
                suggestions = emptyList()
                if (submitted.isNotBlank()) refreshKey++
            }
        )

        if (input.isNotBlank() && input.trim() != submitted && suggestions.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LocalYunExtra.current.glass)
            ) {
                suggestions.forEach { suggestion ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { submit(suggestion) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = LocalYunExtra.current.textFaint,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = suggestion,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 已连接设备：小胶囊直达「已点队列」
        val connectedDevice = (lanState as? LanState.Connected)?.host?.name
        if (!connectedDevice.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                LanConnectedChip(deviceName = connectedDevice, onClick = onOpenQueue)
            }
            Spacer(Modifier.height(6.dp))
        }

        SearchTypeTabs(
            selected = type,
            onSelect = {
                type = it
                if (submitted.isNotBlank()) refreshKey++
            }
        )

        if (!settings.isConfigured) {
            TokenHint(onOpenSettings = onOpenSettings)
        }

        if (submitted.isBlank()) {
            SearchIdle(
                history = history,
                onPick = { submit(it) },
                onClearHistory = { ServiceLocator.musicStore.clearSearchHistory() },
                lanConnected = lanState is LanState.Connected
            )
        } else {
            val state = rememberLoad(submitted + "|" + type.name + "|" + source.id + "|" + refreshKey) {
                loadSearch(type, submitted, source)
            }
            when (val current = state) {
                is LoadState.Loading -> LoadingState()
                is LoadState.Failure -> ErrorState(
                    message = current.message,
                    onRetry = { refreshKey++ }
                )
                is LoadState.Success -> SearchResultList(
                    type = type,
                    keyword = submitted,
                    source = source,
                    bundle = current.data,
                    onOpenArtist = onOpenArtist,
                    onOpenAlbum = onOpenAlbum,
                    onOpenPlaylist = onOpenPlaylist,
                    onOpenPlayer = onOpenPlayer,
                    onOpenMv = onOpenMv
                )
            }
        }
    }
}

private suspend fun loadSearch(
    type: SearchType,
    keyword: String,
    source: SearchSource = SearchSource.AGGREGATE
): Result<SearchBundle> {
    val repo: MusicRepository = ServiceLocator.repository
    return when (type) {
        SearchType.SONG -> repo.searchSongsBySource(keyword, source).map { SearchBundle(songs = it) }
        SearchType.SINGER -> repo.searchArtists(keyword).map { SearchBundle(artists = it) }
        SearchType.ALBUM -> repo.searchAlbums(keyword).map { SearchBundle(albums = it) }
        SearchType.SONGLIST -> repo.searchPlaylists(keyword).map { SearchBundle(playlists = it) }
        SearchType.MV -> repo.searchMvs(keyword).map { SearchBundle(mvs = it) }
    }
}

@Composable
private fun SearchInput(
    value: String,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit
) {
    val extra = LocalYunExtra.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (extra.isDark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.07f) else androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.05f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = extra.textFaint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = "搜索歌曲 / 歌手 / 专辑 / 歌单",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.textFaint
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            IconButton(onClick = onClear, modifier = Modifier.size(24.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "清空",
                    tint = extra.textFaint,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun SearchTypeTabs(selected: SearchType, onSelect: (SearchType) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SearchType.tabs.forEach { tab ->
            FilterChip(
                selected = selected == tab,
                onClick = { onSelect(tab) },
                label = {
                    Text(tab.label, style = MaterialTheme.typography.labelMedium)
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                    labelColor = LocalYunExtra.current.textFaint
                ),
                shape = RoundedCornerShape(999.dp),
                border = null
            )
        }
    }
}

@Composable
private fun TokenHint(onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
            .clickable(onClick = onOpenSettings)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "尚未配置 API Token，点此填写后才能搜索与播放",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun SearchIdle(
    history: List<String>,
    onPick: (String) -> Unit,
    onClearHistory: () -> Unit,
    lanConnected: Boolean
) {
    val hot = rememberLoad("hotkey") { ServiceLocator.repository.hotKeys() }

    LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
        if (history.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = LocalYunExtra.current.textFaint,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "搜索历史",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "清空",
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalYunExtra.current.textFaint,
                        modifier = Modifier.clickable(onClick = onClearHistory)
                    )
                }
            }
            item {
                FlowRowChips(items = history, onPick = onPick)
            }
        }

        item {
            Text(
                text = "热搜",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
            )
        }

        when (val hotState = hot) {
            is LoadState.Loading -> item {
                LoadingState(modifier = Modifier.height(120.dp))
            }
            is LoadState.Failure -> item {
                Text(
                    text = hotState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalYunExtra.current.textFaint
                )
            }
            is LoadState.Success -> item {
                if (hotState.data.isEmpty()) {
                    Text(
                        text = "暂无热搜数据",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalYunExtra.current.textFaint
                    )
                } else {
                    FlowRowChips(items = hotState.data, onPick = onPick)
                }
            }
        }

        item {
            Spacer(Modifier.height(18.dp))
            if (lanConnected) {
                LanRecommendSection()
            } else {
                Text(
                    text = "连接设备后可查看「设备推荐」并直接点歌",
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalYunExtra.current.textFaint
                )
            }
        }
    }
}

/** 搜索空态里的「设备推荐」：来自当前连接设备的 /api/recommend。 */
@Composable
private fun LanRecommendSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableStateOf(0) }
    val state = rememberLoad(refresh) { ServiceLocator.lan.recommend(20) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "设备推荐",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "来自当前连接的设备",
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint,
                modifier = Modifier.clickable { refresh++ }
            )
        }
        Spacer(Modifier.height(8.dp))
        when (val current = state) {
            is LoadState.Loading -> Text(
                text = "加载中…",
                style = MaterialTheme.typography.bodySmall,
                color = LocalYunExtra.current.textFaint
            )

            is LoadState.Failure -> Text(
                text = current.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )

            is LoadState.Success -> {
                if (current.data.isEmpty()) {
                    Text(
                        text = "设备没有返回推荐歌曲",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalYunExtra.current.textFaint
                    )
                } else {
                    current.data.take(8).forEach { song ->
                        LanRecommendRow(
                            song = song,
                            onRequest = {
                                scope.launch {
                                    val result = ServiceLocator.lan.requestLanSongs(listOf(song))
                                    Toast.makeText(
                                        context,
                                        result.fold(
                                            onSuccess = { "已点给设备：${song.name}" },
                                            onFailure = { it.message ?: "点歌失败" }
                                        ),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LanRecommendRow(song: LanSong, onRequest: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.muyun.yunyin.android.ui.components.CoverImage(
            url = song.picUrl,
            modifier = Modifier.size(44.dp),
            corner = 10.dp
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist.ifBlank { "未知歌手" },
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onRequest) { Text("点歌") }
    }
}

/** 简易流式标签（避免引入 experimental FlowRow API）。 */
@Composable
private fun FlowRowChips(items: List<String>, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(3).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { item ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(LocalYunExtra.current.glass)
                            .clickable { onPick(item) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = item,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SearchResultList(
    type: SearchType,
    keyword: String,
    source: SearchSource,
    bundle: SearchBundle,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenMv: (String) -> Unit
) {
    var songs by remember(bundle, keyword, type) { mutableStateOf(if (type == SearchType.SONG) bundle.songs else emptyList()) }
    var page by remember(bundle, keyword, type) { mutableIntStateOf(1) }
    var loadingMore by remember(bundle, keyword, type) { mutableStateOf(false) }
    var endReached by remember(bundle, keyword, type) { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // 接近底部自动加载下一页（仅单曲）
    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearBottom, type, keyword) {
        if (!nearBottom || type != SearchType.SONG || loadingMore || endReached || songs.isEmpty()) return@LaunchedEffect
        loadingMore = true
        ServiceLocator.repository.searchSongsBySource(keyword, source, page + 1)
            .onSuccess { more ->
                if (more.isEmpty() || more.size < 30) endReached = true
                if (more.isNotEmpty()) {
                    songs = songs + more.filter { item -> songs.none { it.mid == item.mid } }
                    page += 1
                }
            }
        loadingMore = false
    }

    if (type == SearchType.SONG && songs.isEmpty()) {
        EmptyState(text = "没有找到相关歌曲")
        return
    }
    if (type == SearchType.SINGER && bundle.artists.isEmpty()) {
        EmptyState(text = "没有找到相关歌手")
        return
    }
    if (type == SearchType.ALBUM && bundle.albums.isEmpty()) {
        EmptyState(text = "没有找到相关专辑")
        return
    }
    if (type == SearchType.SONGLIST && bundle.playlists.isEmpty()) {
        EmptyState(text = "没有找到相关歌单")
        return
    }
    if (type == SearchType.MV && bundle.mvs.isEmpty()) {
        EmptyState(text = "没有找到相关 MV")
        return
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    ) {
        when (type) {
            SearchType.SONG -> {
                items(songs.withIndex().toList(), key = { "${it.value.source}|${it.value.mid}|${it.index}" }) { indexed ->
                    SongRow(
                        song = indexed.value,
                        onClick = {
                            PlayerController.play(songs, indexed.index)
                            onOpenPlayer()
                        }
                    )
                }
                item(key = "load_more") {
                    Text(
                        text = when {
                            loadingMore -> "加载中…"
                            endReached -> "没有更多了"
                            else -> "上滑加载更多"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalYunExtra.current.textFaint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            SearchType.MV -> items(bundle.mvs, key = { it.vid }) { mv ->
                MvRow(mv = mv, onClick = { onOpenMv(mv.vid) })
            }

            SearchType.SINGER -> items(bundle.artists, key = { it.mid }) { artist ->
                ArtistRow(artist = artist, onClick = { onOpenArtist(artist.mid) })
            }

            SearchType.ALBUM -> items(bundle.albums.chunked(2)) { rowAlbums ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    rowAlbums.forEach { album ->
                        AlbumCard(
                            album = album,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenAlbum(album.mid) }
                        )
                    }
                    if (rowAlbums.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
            }

            SearchType.SONGLIST -> items(bundle.playlists.chunked(2)) { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    rowItems.forEach { playlist ->
                        PlaylistCard(
                            playlist = playlist,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenPlaylist(playlist.id) }
                        )
                    }
                    if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SourceSelector(
    selected: SearchSource,
    onSelect: (SearchSource) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "来源",
            style = MaterialTheme.typography.labelMedium,
            color = LocalYunExtra.current.textFaint
        )
        Spacer(Modifier.width(8.dp))
        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                    .clickable { expanded = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = selected.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                SearchSource.uiEntries.forEach { item ->
                    DropdownMenuItem(
                        text = { Text(item.label) },
                        onClick = {
                            expanded = false
                            onSelect(item)
                        }
                    )
                }
            }
        }
    }
}
