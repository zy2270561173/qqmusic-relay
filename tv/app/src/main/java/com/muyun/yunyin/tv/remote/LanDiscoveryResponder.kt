package com.muyun.yunyin.tv.remote

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * UDP `31889` 发现服务。
 *
 * 与桌面端一致：
 *  - 手机发 `YUNYIN_DISCOVERY_V1` → 单播回复 JSON（带 `type:"tv"`）
 *  - 每 3 秒向 `255.255.255.255:31889` 广播 beacon，支持手机被动发现
 */
class LanDiscoveryResponder(
    private val nameProvider: () -> String,
    private val port: Int = LanProtocol.DISCOVERY_PORT
) {

    @Volatile
    private var socket: DatagramSocket? = null

    @Volatile
    private var running = false

    private var listenThread: Thread? = null
    private var beaconThread: Thread? = null

    @Volatile
    var lastError: String? = null
        private set

    fun start(): Boolean {
        if (running) return true
        return try {
            val s = DatagramSocket(null)
            s.reuseAddress = true
            s.broadcast = true
            s.bind(InetSocketAddress(port))
            s.soTimeout = 1000
            socket = s
            running = true

            listenThread = Thread({ listenLoop(s) }, "yunyin-tv-discovery").apply {
                isDaemon = true
                start()
            }
            beaconThread = Thread({ beaconLoop(s) }, "yunyin-tv-beacon").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            lastError = e.message ?: "UDP $port 绑定失败"
            running = false
            false
        }
    }

    private fun listenLoop(socket: DatagramSocket) {
        val buffer = ByteArray(4096)
        while (running) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                if (!TvProtocol.isDiscoveryProbe(text)) continue
                val reply = TvProtocol.discoveryReply(nameProvider()).toByteArray(Charsets.UTF_8)
                socket.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
            } catch (_: SocketTimeoutException) {
                // 正常：用于周期性检查 running
            } catch (_: Exception) {
                if (!running) break
            }
        }
    }

    private fun beaconLoop(socket: DatagramSocket) {
        val broadcast = runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()
            ?: return
        while (running) {
            runCatching {
                val payload = TvProtocol.discoveryBeacon(nameProvider()).toByteArray(Charsets.UTF_8)
                socket.send(DatagramPacket(payload, payload.size, broadcast, port))
            }
            try {
                Thread.sleep(3000)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        listenThread?.interrupt()
        beaconThread?.interrupt()
        listenThread = null
        beaconThread = null
    }
}
