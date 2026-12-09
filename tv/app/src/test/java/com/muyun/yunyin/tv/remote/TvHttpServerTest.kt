package com.muyun.yunyin.tv.remote

import com.muyun.yunyin.tv.model.Song
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream
import java.net.Socket

/**
 * 真实 TCP 集成测试：起一个临时端口的 HTTP 服务，用 Socket 发原始请求，
 * 验证请求解析 + 路由 + 响应头（不依赖 Android 运行时）。
 */
class TvHttpServerTest {

    private class Api : TvApi {
        override fun info() = TvInfoData("客厅电视", "192.168.1.8", "1.0.0")
        override fun queue() = TvQueueData(
            currentSong = Song(mid = "m1", name = "晴天"),
            isPlaying = true,
            entries = listOf(TvQueueEntry("q1", Song(mid = "m1", name = "晴天"), "小明", true))
        )

        override fun search(keywords: String, limit: Int) =
            listOf(LanSong(id = "1", mid = "m1", name = "晴天", artist = "周杰伦"))

        override fun playlist(id: String) = TvPlaylistData("歌单", emptyList())
        override fun requestSongs(songs: List<LanSong>, priority: String, requester: String) = songs.size
        override fun reorder(from: Int, to: Int) = true
        override fun control(action: String) = true
        override fun pageHtml() = "<html>点歌</html>"
    }

    private fun send(port: Int, raw: String): String {
        val socket = Socket("127.0.0.1", port)
        socket.soTimeout = 5000
        try {
            val out: OutputStream = socket.getOutputStream()
            out.write(raw.toByteArray(Charsets.UTF_8))
            out.flush()
            return socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        } finally {
            runCatching { socket.close() }
        }
    }

    @Test
    fun `GET 请求返回 info JSON`() {
        val server = TvHttpServer(TvApiRouter(Api()), 0)
        assertTrue(server.start())
        try {
            val response = send(
                server.boundPort,
                "GET /api/info HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
            )
            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertTrue(response.contains("application/json"))
            assertTrue(response.contains("\"type\":\"tv\""))
            assertTrue(response.contains("客厅电视"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun `POST 请求体被完整读取并处理`() {
        val server = TvHttpServer(TvApiRouter(Api()), 0)
        assertTrue(server.start())
        try {
            val body = """{"songs":[{"name":"晴天","mid":"m1","artist":"周杰伦"}],"priority":"next","requester":"小明"}"""
            val response = send(
                server.boundPort,
                "POST /api/request HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n" +
                    "Connection: close\r\n\r\n" + body
            )
            assertTrue(response.startsWith("HTTP/1.1 200"))
            assertTrue(response.contains("\"success\":true"))
            assertTrue(response.contains("\"count\":1"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun `未知路径返回 404 且连接正常关闭`() {
        val server = TvHttpServer(TvApiRouter(Api()), 0)
        assertTrue(server.start())
        try {
            val response = send(
                server.boundPort,
                "GET /api/missing HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
            )
            assertTrue(response.startsWith("HTTP/1.1 404"))
        } finally {
            server.stop()
        }
    }
}
