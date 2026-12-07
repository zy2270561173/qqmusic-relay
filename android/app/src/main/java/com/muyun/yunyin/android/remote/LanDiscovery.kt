package com.muyun.yunyin.android.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * UDP 局域网发现。
 *
 * 协议：向 `255.255.255.255:31889` 发送 UTF-8 文本 `YUNYIN_DISCOVERY_V1`，
 * 桌面端回复 `{"service":"yunyin","name":"...","port":31888,...}`；
 * 桌面端每 3 秒也会广播同结构（带 `beacon:true`），所以这里在等待窗口内
 * 同时充当「主动探测」和「被动监听」。
 *
 * 注意：手机与电脑必须在同一网段；Windows 防火墙可能拦截 UDP 31889，
 * 因此扫描失败时 UI 需要提供手动 IP 兜底。
 */
class LanDiscovery {

    suspend fun discover(
        timeoutMs: Long = 2500,
        onHost: ((LanHost) -> Unit)? = null
    ): List<LanHost> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, LanHost>()
        var socket: DatagramSocket? = null
        try {
            // 优先绑定 31889：这样既能收到探测的单播回复，
            // 也能收到桌面端每 3 秒一次的广播 beacon；端口被占用则退回临时端口。
            socket = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(LanProtocol.DISCOVERY_PORT))
                }
            }.getOrElse { DatagramSocket() }
            socket.broadcast = true
            socket.soTimeout = 350

            val payload = LanProtocol.DISCOVERY_MESSAGE.toByteArray(Charsets.UTF_8)
            val broadcast = InetAddress.getByName("255.255.255.255")
            val started = System.currentTimeMillis()
            var lastProbe = 0L
            val buffer = ByteArray(4096)

            while (System.currentTimeMillis() - started < timeoutMs) {
                // 每 700ms 重发一次探测，提高丢包情况下的命中率
                val now = System.currentTimeMillis()
                if (now - lastProbe > 700) {
                    lastProbe = now
                    runCatching {
                        socket.send(
                            DatagramPacket(
                                payload,
                                payload.size,
                                broadcast,
                                LanProtocol.DISCOVERY_PORT
                            )
                        )
                    }
                }

                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }

                val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                if (!text.startsWith("{")) continue
                val host = LanHost.fromJsonOrNull(text, packet.address?.hostAddress) ?: continue
                if (found.putIfAbsent(host.key, host) == null) {
                    onHost?.invoke(host)
                }
            }
        } catch (_: Exception) {
            // 网络不可用 / 广播被拒：交给 UI 提示「改用手动 IP」
        } finally {
            runCatching { socket?.close() }
        }
        found.values.toList()
    }
}
