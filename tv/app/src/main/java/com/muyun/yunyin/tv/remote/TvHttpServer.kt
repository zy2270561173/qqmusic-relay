package com.muyun.yunyin.tv.remote

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * 极简 HTTP/1.1 请求解析（只支持本项目需要的 GET/POST/OPTIONS）。
 * 手写而不是引入 NanoHTTPD，是为了少一个依赖、并且方便单元测试。
 */
object HttpRequestParser {

    data class Parsed(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: String
    )

    fun parse(input: InputStream): Parsed? {
        val headerBytes = readHeaderBlock(input) ?: return null
        val text = String(headerBytes, Charsets.ISO_8859_1)
        val lines = text.split("\r\n").filter { it.isNotBlank() }
        val requestLine = lines.firstOrNull()?.trim() ?: return null
        val parts = requestLine.split(" ")
        if (parts.size < 2) return null

        val method = parts[0].uppercase()
        val target = parts[1]

        val headers = HashMap<String, String>()
        for (index in 1 until lines.size) {
            val line = lines[index]
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            headers[line.substring(0, colon).trim().lowercase()] =
                line.substring(colon + 1).trim()
        }

        val contentLength = headers["content-length"]
            ?.toIntOrNull()
            ?.coerceIn(0, 1024 * 1024)
            ?: 0
        val bodyBytes = readExactly(input, contentLength)

        val rawPath = target.substringBefore('?')
        val queryString = target.substringAfter('?', "")

        return Parsed(
            method = method,
            path = rawPath.ifBlank { "/" },
            query = parseQuery(queryString),
            body = String(bodyBytes, Charsets.UTF_8)
        )
    }

    fun parseQuery(queryString: String): Map<String, String> {
        if (queryString.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        queryString.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val key = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('=', ""))
            if (key.isNotEmpty()) map[key] = value
        }
        return map
    }

    private fun decode(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    /** 逐字节读到 `\r\n\r\n`，不会多读（body 仍留在流里）。 */
    private fun readHeaderBlock(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream(1024)
        var previous = 0
        var matched = 0
        val pattern = byteArrayOf(13, 10, 13, 10)
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toByteArray()
            out.write(b)
            matched = if (b == pattern[matched].toInt()) matched + 1 else if (b == 13) 1 else 0
            if (matched == 4) return out.toByteArray()
            if (out.size() > 32768) return null
            previous = b
        }
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        val out = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(out, read, count - read)
            if (n <= 0) break
            read += n
        }
        return if (read == count) out else out.copyOf(read)
    }
}

/**
 * 电视局域网 HTTP 服务：`0.0.0.0:31890`。
 */
class TvHttpServer(
    private val router: TvApiRouter,
    private val port: Int = LanProtocol.TV_HTTP_PORT
) {

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    var isRunning: Boolean = false
        private set

    /** 实际绑定端口（测试时传 0 可让系统分配）。 */
    @Volatile
    var boundPort: Int = port
        private set

    @Volatile
    var lastError: String? = null
        private set

    private var acceptThread: Thread? = null
    private var pool = Executors.newCachedThreadPool()

    fun start(): Boolean {
        if (isRunning) return true
        return try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("0.0.0.0", port))
            serverSocket = socket
            boundPort = socket.localPort
            pool = Executors.newCachedThreadPool()
            isRunning = true
            acceptThread = Thread({ acceptLoop(socket) }, "yunyin-tv-http").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            lastError = e.message ?: "端口 $port 绑定失败"
            isRunning = false
            false
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (isRunning) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                break
            }
            runCatching { pool.execute { handle(client) } }
        }
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 8000
            val parsed = HttpRequestParser.parse(client.getInputStream()) ?: return
            val response = router.route(parsed.method, parsed.path, parsed.query, parsed.body)

            val header = buildString {
                append("HTTP/1.1 ${response.status} ${statusText(response.status)}\r\n")
                append("Content-Type: ${response.contentType}\r\n")
                append("Content-Length: ${response.body.size}\r\n")
                append("Connection: close\r\n")
                append("Cache-Control: no-store\r\n")
                response.headers.forEach { (key, value) ->
                    append("$key: $value\r\n")
                }
                append("\r\n")
            }

            val out = client.getOutputStream()
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            out.write(response.body)
            out.flush()
        } catch (_: Exception) {
            // 单连接异常不影响服务
        } finally {
            runCatching { client.close() }
        }
    }

    fun stop() {
        isRunning = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { pool.shutdownNow() }
        acceptThread?.interrupt()
        acceptThread = null
    }

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        500 -> "Internal Server Error"
        else -> "OK"
    }
}
