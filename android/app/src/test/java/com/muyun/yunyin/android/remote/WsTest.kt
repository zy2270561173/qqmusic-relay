package com.muyun.yunyin.android.remote

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WebSocket `state` 推送解析。 */
class WsTest {

    @Test
    fun `解析 state 推送的音量 均衡器 队列`() {
        val json = """
        {
          "isPlaying": true,
          "position": 12.5,
          "duration": 258.2,
          "builtinVolume": 80,
          "systemVolume": 45,
          "currentSong": {"name": "晴天", "ar": [{"name": "周杰伦"}]},
          "eq": {"enabled": true, "preset": "rock"},
          "queue": {
            "isPlaying": true,
            "priority": "next",
            "currentSong": {"id": 2, "name": "晴天", "current": true},
            "queue": [
              {"id": 1, "name": "夜曲", "artist": "周杰伦", "requester": "小V"},
              {"id": 2, "name": "晴天", "artist": "周杰伦", "requester": "admin", "current": true}
            ]
          }
        }
        """.trimIndent()
        val data = com.muyun.yunyin.android.api.QqJson.obj(json) as JsonObject
        val snapshot = parseWsSnapshot(data)

        assertNotNull(snapshot.status)
        assertEquals("晴天", snapshot.status!!.name)
        assertEquals("周杰伦", snapshot.status.artist)
        assertEquals(80, snapshot.builtinVolume)
        assertEquals(45, snapshot.systemVolume)
        assertTrue(snapshot.equalizer!!.enabled)
        assertEquals("rock", snapshot.equalizer!!.preset)

        val queue = snapshot.queue!!
        assertEquals(2, queue.items.size)
        assertEquals("夜曲", queue.items.first().name)
        assertEquals("admin", queue.items[1].requester)
        assertTrue(queue.items[1].current)
        assertEquals(12_500L, snapshot.status.positionMs)
        assertEquals(258_200L, snapshot.status.durationMs)
    }

    @Test
    fun `缺少可选字段时不崩`() {
        val data = com.muyun.yunyin.android.api.QqJson.obj(
            """{"isPlaying":false,"currentSong":{"name":"歌"}}"""
        ) as JsonObject
        val snapshot = parseWsSnapshot(data)
        assertEquals("歌", snapshot.status!!.name)
        assertNull(snapshot.builtinVolume)
        assertNull(snapshot.systemVolume)
        assertNull(snapshot.queue)
        assertNull(snapshot.equalizer)
    }
}
