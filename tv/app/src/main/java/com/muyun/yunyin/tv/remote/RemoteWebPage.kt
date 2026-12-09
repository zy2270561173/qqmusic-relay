package com.muyun.yunyin.tv.remote

/**
 * 手机浏览器扫码点歌页（`GET /`）。
 *
 * 页面完全自包含（无外链 JS/CSS），与电视同一个源，因此直接 fetch `/api/…`。
 * 不修改手机 App；手机浏览器打开 `http://<tv-ip>:31890/` 即可搜索点歌。
 */
object RemoteWebPage {

    fun html(tvName: String): String =
        TEMPLATE.replace("{{TV_NAME}}", escapeHtml(tvName))

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private val TEMPLATE = """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
<title>沄音 TV · 点歌</title>
<style>
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  body { margin: 0; background: #0b0b12; color: #f2f2f7; font-family: -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; padding-bottom: 28px; }
  header { display: flex; align-items: center; gap: 12px; padding: 16px 16px 8px; }
  .logo { width: 42px; height: 42px; border-radius: 12px; background: linear-gradient(135deg, #ff3d7f, #7c4dff); display: flex; align-items: center; justify-content: center; font-weight: 800; font-size: 20px; color: #fff; }
  header h1 { font-size: 17px; margin: 0; }
  header p { margin: 2px 0 0; font-size: 12px; color: #9a9ab0; }
  .now { margin: 10px 16px; padding: 14px; border-radius: 18px; background: linear-gradient(160deg, #1c1426, #141420); display: flex; gap: 12px; align-items: center; border: 1px solid #2a2438; }
  .cover { width: 58px; height: 58px; border-radius: 12px; background: #2a2438 center/cover no-repeat; flex: 0 0 auto; }
  .now .meta { flex: 1; min-width: 0; }
  #nowname { font-size: 15px; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  #nowartist { font-size: 12px; color: #a9a9bc; margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .req { color: #ff9dc0; font-size: 11px; margin-top: 3px; }
  .controls { display: flex; gap: 6px; }
  .controls button { width: 34px; height: 34px; border-radius: 50%; border: 1px solid #3a3350; background: #191926; color: #fff; font-size: 13px; }
  .search { margin: 14px 16px; }
  .searchbar { display: flex; gap: 8px; }
  .searchbar input { flex: 1; height: 44px; border-radius: 12px; border: 1px solid #2f2a40; background: #14141e; color: #fff; padding: 0 14px; font-size: 14px; outline: none; }
  .searchbar button { height: 44px; padding: 0 18px; border-radius: 12px; border: none; background: linear-gradient(135deg, #ff3d7f, #ff6b9d); color: #fff; font-size: 14px; font-weight: 700; }
  .hint { min-height: 18px; font-size: 12px; color: #9a9ab0; margin: 8px 2px; }
  .song { display: flex; align-items: center; gap: 10px; padding: 10px 4px; border-bottom: 1px solid #1d1b28; }
  .song .txt { flex: 1; min-width: 0; }
  .song .name { font-size: 14px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .song .sub { font-size: 11px; color: #9a9ab0; margin-top: 2px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .song button { border: 1px solid #ff3d7f; color: #ff8fb5; background: rgba(255, 61, 127, 0.12); border-radius: 10px; padding: 7px 14px; font-size: 13px; font-weight: 600; }
  .song button:active { background: #ff3d7f; color: #fff; }
  .queue { margin: 18px 16px 0; }
  .queue h2 { font-size: 14px; margin: 0 0 8px; color: #cfcfe0; }
  .queue h2 span { color: #7f7f96; font-weight: 400; font-size: 12px; margin-left: 6px; }
  .qitem { display: flex; gap: 10px; padding: 9px 0; border-bottom: 1px solid #1b1a26; font-size: 13px; }
  .qitem .idx { width: 22px; color: #6f6f86; }
  .qitem .qn { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .qitem .qr { color: #ff9dc0; font-size: 11px; max-width: 32%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .qitem.playing .qn { color: #ff6b9d; font-weight: 700; }
  .empty { color: #6f6f86; font-size: 12px; padding: 10px 0; }
</style>
</head>
<body>
<header>
  <div class="logo">沄</div>
  <div>
    <h1>沄音 TV 点歌</h1>
    <p>{{TV_NAME}} · 手机连同一 Wi-Fi 即可点歌</p>
  </div>
</header>

<div class="now">
  <div class="cover" id="cover"></div>
  <div class="meta">
    <div id="nowname">暂无播放</div>
    <div id="nowartist">在下方搜索并点歌</div>
    <div class="req" id="nowreq"></div>
  </div>
  <div class="controls">
    <button onclick="control('prev')">⏮</button>
    <button id="playbtn" onclick="control('toggle-play')">▶</button>
    <button onclick="control('next')">⏭</button>
  </div>
</div>

<div class="search">
  <div class="searchbar">
    <input id="kw" placeholder="搜索歌曲 / 歌手" autocomplete="off">
    <button onclick="doSearch()">搜索</button>
  </div>
  <div class="hint" id="hint"></div>
  <div id="results"></div>
</div>

<div class="queue">
  <h2>已点队列 <span id="qcount"></span></h2>
  <div id="queue"></div>
</div>

<script>
var results = [];
function el(id) { return document.getElementById(id); }
function esc(s) {
  return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}
function api(path, options) {
  return fetch(path, options).then(function (r) { return r.json(); });
}
function setHint(text) { el('hint').textContent = text || ''; }

function renderNow(d) {
  var song = d.currentSong;
  if (song) {
    el('nowname').textContent = song.name || '未知歌曲';
    el('nowartist').textContent = song.artist || '';
    el('cover').style.backgroundImage = song.picUrl ? 'url(' + song.picUrl + ')' : '';
  } else {
    el('nowname').textContent = '暂无播放';
    el('nowartist').textContent = '在下方搜索并点歌';
    el('cover').style.backgroundImage = '';
  }
  el('playbtn').textContent = d.isPlaying ? '❚❚' : '▶';
}

function renderQueue(d) {
  var list = d.queue || [];
  el('qcount').textContent = list.length ? ('共 ' + list.length + ' 首') : '';
  if (!list.length) {
    el('queue').innerHTML = '<div class="empty">还没有人点歌，快当第一个吧</div>';
    return;
  }
  var html = '';
  for (var i = 0; i < list.length; i++) {
    var s = list[i];
    html += '<div class="qitem' + (s.current ? ' playing' : '') + '">';
    html += '<div class="idx">' + (i + 1) + '</div>';
    html += '<div class="qn">' + esc(s.name) + ' · ' + esc(s.artist) + '</div>';
    html += '<div class="qr">' + esc(s.requester || '匿名') + '</div>';
    html += '</div>';
  }
  el('queue').innerHTML = html;
}

function refresh() {
  api('/api/queue').then(function (d) {
    renderNow(d);
    renderQueue(d);
  }).catch(function () {});
}

function doSearch() {
  var k = el('kw').value.trim();
  if (!k) { setHint('请输入歌曲或歌手名'); return; }
  setHint('搜索中…');
  api('/api/search?keywords=' + encodeURIComponent(k) + '&limit=30').then(function (d) {
    results = d.songs || [];
    if (!results.length) {
      el('results').innerHTML = '';
      setHint(d.message || '没有找到相关歌曲');
      return;
    }
    setHint('找到 ' + results.length + ' 首，点「点歌」加入电视队列');
    var html = '';
    for (var i = 0; i < results.length; i++) {
      var s = results[i];
      html += '<div class="song"><div class="txt">';
      html += '<div class="name">' + esc(s.name) + '</div>';
      html += '<div class="sub">' + esc(s.artist) + (s.album ? ' · ' + esc(s.album) : '') + '</div>';
      html += '</div><button onclick="order(' + i + ')">点歌</button></div>';
    }
    el('results').innerHTML = html;
  }).catch(function () { setHint('搜索失败，请检查电视网络'); });
}

function order(index) {
  var song = results[index];
  if (!song) return;
  setHint('正在投送到电视…');
  api('/api/request', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ songs: [song], priority: 'next', requester: '手机网页' })
  }).then(function (d) {
    if (d.success) {
      setHint('已点：' + song.name);
      refresh();
    } else {
      setHint(d.message || '点歌失败');
    }
  }).catch(function () { setHint('投送失败，请检查网络'); });
}

function control(action) {
  api('/api/' + action, { method: 'POST' }).then(function () { refresh(); }).catch(function () {});
}

el('kw').addEventListener('keydown', function (e) {
  if (e.key === 'Enter') doSearch();
});

refresh();
setInterval(refresh, 3000);
</script>
</body>
</html>"""
}
