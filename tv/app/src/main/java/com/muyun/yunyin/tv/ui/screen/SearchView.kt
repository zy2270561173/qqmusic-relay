package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.model.Album
import com.muyun.yunyin.tv.model.Artist
import com.muyun.yunyin.tv.model.Mv
import com.muyun.yunyin.tv.model.Playlist
import com.muyun.yunyin.tv.model.SearchType
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.model.formatCount
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.TvFrame
import com.muyun.yunyin.tv.ui.DetailTarget
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.SearchBucket
import com.muyun.yunyin.tv.ui.TvContent
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.button
import com.muyun.yunyin.tv.ui.card
import com.muyun.yunyin.tv.ui.chip
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.loadCover
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.setSingleLineEllipsis
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical
import com.muyun.yunyin.tv.ui.weightParams

/**
 * 搜索页：歌曲 / 歌手 / 歌单 / 专辑 / MV 五类，单曲一键点歌、歌单整单点歌。
 */
class SearchView(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator
) : TvFrame(context), TvContent {

    private lateinit var input: EditText
    private val tabRow = horizontal()
    private val resultHost = FrameLayout(context)
    private val tabViews = LinkedHashMap<SearchType, TextView>()
    private val cache = HashMap<SearchType, SearchBucket>()
    private var type = SearchType.SONG
    private var query = ""
    private var hotRequested = false

    init {
        build()
        refreshTabs()
        renderHot(controller.hotKeys)
        loadHotKeys()
    }

    private fun build() {
        val root = vertical().apply { setPadding(dp(26), dp(16), dp(26), dp(10)) }
        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        root.addView(tvText("搜索", 34f, color(R.color.tv_text), true))
        root.addView(
            tvText("歌曲 / 歌手 / 歌单 / 专辑 / MV，选中直接点歌", 13f, color(R.color.tv_text_faint))
                .apply { setPadding(0, dp(4), 0, 0) }
        )

        val searchRow = horizontal().apply { setPadding(0, dp(14), 0, dp(8)) }
        input = EditText(context).apply {
            hint = "输入歌曲或歌手名"
            setTextSize(17f)
            setTextColor(color(R.color.tv_text))
            setHintTextColor(color(R.color.tv_text_faint))
            setBackgroundResource(R.drawable.bg_search_field)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            isFocusable = true
            isFocusableInTouchMode = true
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    doSearch()
                    true
                } else {
                    false
                }
            }
            TvFocus.attach(this, 1.0f)
            setOnClickListener { showIme() }
        }
        searchRow.addView(input, weightParams(1f, dp(52)))
        searchRow.addView(button("搜索", true) { doSearch() }, hParams(dp(120), dp(52)).margins(dp(12), 0, 0, 0))
        root.addView(searchRow, vParams())

        tabRow.setPadding(0, dp(4), 0, dp(8))
        root.addView(tabRow, vParams())

        root.addView(resultHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
    }

    override fun firstFocusTarget(): View = input

    /** KTV 首页/内置键盘调用：切到指定分类并执行搜索。 */
    fun submitExternal(query: String, type: SearchType) {
        this.type = type
        refreshTabs()
        this.query = query.trim()
        input.setText(query)
        input.setSelection(input.text.length)
        if (this.query.isEmpty()) {
            showHint("输入关键词后搜索")
        } else {
            doSearch()
        }
    }

    /** 只切换分类（歌星点歌/分类点歌），等待用户输入。 */
    fun selectTypeExternal(type: SearchType) {
        this.type = type
        refreshTabs()
        if (query.isNotBlank()) doSearch() else showHint("输入关键词后搜索")
        input.requestFocus()
    }

    fun focusInput() {
        input.post { input.requestFocus() }
    }

    private fun showIme() {
        input.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun refreshTabs() {
        tabRow.removeAllViews()
        SearchType.tabs.forEach { searchType ->
            val view = chip(searchType.label, searchType == type) {
                type = searchType
                refreshTabs()
                val cached = cache[searchType]
                if (cached != null) render(cached) else if (query.isNotBlank()) doSearch() else showHint("输入关键词后搜索")
            }
            tabViews[searchType] = view
            tabRow.addView(view, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .margins(0, 0, dp(8), 0))
        }
    }

    private fun doSearch() {
        val keyword = input.text.toString().trim()
        if (keyword.isEmpty()) {
            controller.postMessage("请输入歌曲或歌手名")
            input.requestFocus()
            return
        }
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
        query = keyword
        cache.remove(type)
        val requestedType = type
        showHint("搜索中…")
        controller.search(keyword, requestedType) { result ->
            if (this.type != requestedType) return@search
            result.onSuccess {
                cache[requestedType] = it
                if (it.isEmpty()) showHint("没有找到「$keyword」相关的${requestedType.label}") else render(it)
            }.onFailure {
                showHint(it.message ?: "搜索失败")
            }
        }
    }

    private fun SearchBucket.isEmpty(): Boolean = when (type) {
        SearchType.SONG -> songs.isEmpty()
        SearchType.SONGLIST -> playlists.isEmpty()
        SearchType.SINGER -> artists.isEmpty()
        SearchType.ALBUM -> albums.isEmpty()
        SearchType.MV -> mvs.isEmpty()
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    private fun showHint(text: String) {
        resultHost.removeAllViews()
        val box = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(70), 0, 0)
        }
        box.addView(tvText(text, 15f, color(R.color.tv_text_secondary)).apply { gravity = Gravity.CENTER })
        resultHost.addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun renderHot(hotKeys: List<String>) {
        if (hotKeys.isEmpty() || query.isNotBlank() || resultHost.childCount > 0) return
        resultHost.removeAllViews()
        val box = vertical()
        box.addView(tvText("热搜", 18f, color(R.color.tv_text), true).apply {
            setPadding(0, dp(14), 0, dp(10))
        })
        hotKeys.chunked(5).forEach { rowKeys ->
            val row = horizontal().apply { setPadding(0, 0, 0, dp(8)) }
            rowKeys.forEach { keyword ->
                val chipView = chip(keyword, false) {
                    input.setText(keyword)
                    doSearch()
                }
                row.addView(chipView, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .margins(0, 0, dp(8), 0))
            }
            box.addView(row)
        }
        resultHost.addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun loadHotKeys() {
        if (hotRequested) return
        hotRequested = true
        controller.loadHotKeys { renderHot(it) }
    }

    private fun render(bucket: SearchBucket) {
        resultHost.removeAllViews()
        val scroll = ScrollView(context).apply {
            isFocusable = false
            clipChildren = true
            clipToPadding = false
        }
        val list = vertical()
        scroll.addView(list, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        resultHost.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        when (bucket.type) {
            SearchType.SONG -> bucket.songs.forEachIndexed { index, song ->
                list.addView(songRow(song, index))
            }

            SearchType.SONGLIST -> bucket.playlists.forEach { list.addView(playlistRow(it)) }
            SearchType.SINGER -> bucket.artists.forEach { list.addView(artistRow(it)) }
            SearchType.ALBUM -> bucket.albums.forEach { list.addView(albumRow(it)) }
            SearchType.MV -> bucket.mvs.forEach { list.addView(mvRow(it)) }
        }
        if (list.childCount == 0) showHint("没有结果")
    }

    private fun songRow(song: Song, index: Int): View {
        val card = card(10)
        card.layoutParams = vParams(dp(72)).margins(0, 0, 0, dp(4))
        val row = horizontal()
        row.addView(tvText("%02d".format(index + 1), 12f, color(R.color.tv_text_faint)), hParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT))
        val cover = ImageView(context)
        cover.loadCover(song.coverUrl(150))
        row.addView(cover, hParams(dp(50), dp(50)))
        val info = vertical().apply { setPadding(dp(14), 0, dp(8), 0) }
        info.addView(tvText(song.name, 16f, color(R.color.tv_text), true).apply { setSingleLineEllipsis() })
        info.addView(tvText(song.artistText, 11f, color(R.color.tv_text_faint)).apply { setSingleLineEllipsis() })
        row.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        if (song.vip) {
            row.addView(tvText("VIP", 10f, color(R.color.tv_gold), true).apply { setPadding(0, 0, dp(10), 0) })
        }
        row.addView(tvText(song.durationText, 11f, color(R.color.tv_text_faint))
            .apply { setPadding(0, 0, dp(16), 0) })
        row.addView(tvText("点歌", 13f, color(R.color.tv_primary), true))
        card.addView(row, vParams())
        card.setOnClickListener { controller.addSongs(listOf(song)) }
        TvFocus.attach(card, 1.01f)
        return card
    }

    private fun playlistRow(playlist: Playlist): View {
        val card = card(10)
        card.layoutParams = vParams(dp(78)).margins(0, 0, 0, dp(4))
        val row = horizontal()
        val cover = ImageView(context)
        cover.loadCover(playlist.coverUrl)
        row.addView(cover, hParams(dp(56), dp(56)))
        val info = vertical().apply { setPadding(dp(14), 0, dp(8), 0) }
        info.addView(tvText(playlist.name, 16f, color(R.color.tv_text), true).apply { setSingleLineEllipsis() })
        info.addView(
            tvText(
                listOfNotNull(
                    playlist.creator.takeIf { it.isNotBlank() },
                    if (playlist.songCount > 0) "${playlist.songCount} 首" else null,
                    formatCount(playlist.playCount).takeIf { it.isNotBlank() }
                ).joinToString(" · "),
                11f,
                color(R.color.tv_text_faint)
            ).apply { setSingleLineEllipsis() }
        )
        row.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(tvText("查看歌单", 13f, color(R.color.tv_primary), true))
        card.addView(row, vParams())
        card.setOnClickListener {
            navigator.openDetail(DetailTarget.Playlist(playlist.id, playlist.name))
        }
        TvFocus.attach(card, 1.01f)
        return card
    }

    private fun artistRow(artist: Artist): View = simpleRow(
        artist.name,
        "歌手 · ${formatCount(artist.fansCount)} 粉丝".trim(),
        artist.coverUrl(300),
        "查看"
    ) { navigator.openDetail(DetailTarget.ArtistTarget(artist.mid)) }

    private fun albumRow(album: Album): View = simpleRow(
        album.name,
        listOfNotNull(album.singerName.takeIf { it.isNotBlank() }, album.publishDate.takeIf { it.isNotBlank() })
            .joinToString(" · "),
        album.coverUrl(300),
        "查看"
    ) { navigator.openDetail(DetailTarget.AlbumTarget(album.mid)) }

    private fun mvRow(mv: Mv): View = simpleRow(
        mv.name,
        listOfNotNull(mv.artist.takeIf { it.isNotBlank() }, com.muyun.yunyin.tv.model.formatDuration(mv.durationSeconds).takeIf { it != "00:00" })
            .joinToString(" · ").ifBlank { "MV" },
        mv.coverUrl,
        "播放 MV"
    ) { navigator.openMv(mv.vid, mv.name, mv.artist) }

    private fun simpleRow(title: String, subtitle: String, coverUrl: String, action: String, onClick: () -> Unit): View {
        val card = card(10)
        card.layoutParams = vParams(dp(78)).margins(0, 0, 0, dp(4))
        val row = horizontal()
        val cover = ImageView(context)
        cover.loadCover(coverUrl)
        row.addView(cover, hParams(dp(56), dp(56)))
        val info = vertical().apply { setPadding(dp(14), 0, dp(8), 0) }
        info.addView(tvText(title, 16f, color(R.color.tv_text), true).apply { setSingleLineEllipsis() })
        info.addView(tvText(subtitle, 11f, color(R.color.tv_text_faint)).apply { setSingleLineEllipsis() })
        row.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(tvText(action, 13f, color(R.color.tv_primary), true))
        card.addView(row, vParams())
        card.setOnClickListener { onClick() }
        TvFocus.attach(card, 1.01f)
        return card
    }
}
