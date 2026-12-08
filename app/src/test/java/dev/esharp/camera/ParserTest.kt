package dev.esharp.camera

import dev.esharp.camera.data.Parser
import dev.esharp.camera.data.ServerConfig
import dev.esharp.camera.data.ServerType
import dev.esharp.camera.stream.FrameHeader
import dev.esharp.camera.stream.FramePacer
import dev.esharp.camera.stream.StreamPolicy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParserTest {
    @Test
    fun groupsFloorsByEvent() {
        val events = Parser.events(
            """[
              {"eventId":"e1","eventName":"E展","floorId":"f1","floorName":"1階","devices":[{"id":"F1-A","name":"階段A","phoneOnline":true}]},
              {"eventId":"e1","eventName":"E展","floorId":"f2","floorName":"2階","devices":[]},
              {"eventId":"e2","eventName":"B","floorId":"f3","floorName":"1階","devices":[]}
            ]""",
        )
        assertEquals(listOf("E展", "B"), events.map { it.name })
        assertEquals(2, events[0].floors.size)
        assertEquals(true, events[0].floors[0].devices[0].phoneOnline)
    }

    @Test
    fun usesIdWhenVerificationDeviceNameIsNull() {
        val events = Parser.verificationEvents("""[{"floor":2,"devices":[{"id":"SAMPLE-2","name":null,"connected":false}]}]""")
        assertEquals("SAMPLE-2", events.single().floors.single().devices.single().name)
    }

    @Test
    fun parsesStateExampleFromOpenApi() {
        val state = Parser.serverState(
            """{"recognize":true,"send_fps":5,"preview":false,"idr":false,"camera":{},
               "lines":[{"id":"l1","name":"階段の入口","line":[[0.7,0.86],[0.98,0.79]]}]}""",
        )
        assertEquals(5.0, state.sendFps, 0.0)
        assertEquals(1280, state.camera.width)
        assertNull(state.camera.zoom)
        assertEquals(0.98f, state.lines.single().x2, 0.0001f)
    }

    @Test
    fun parsesCameraSettings() {
        val c = Parser.serverState(
            """{"send_fps":5,"camera":{"res":"1920x1080","zoom":2.0,"device_id":"2","bitrate":800,"codec":"jpeg","jpeg_quality":0.6}}""",
        ).camera
        assertEquals(1920 to 1080, c.width to c.height)
        assertEquals("2", c.deviceId)
        assertEquals(800, c.bitrateKbps)
        assertEquals(true, c.jpeg)
        assertEquals(60, c.jpegQuality)
    }

    @Test
    fun buildsUrlsForBothServers() {
        val official = ServerConfig("https://example.com/", ServerType.OFFICIAL, false)
        assertEquals("https://example.com/v1/camera/devices", official.devicesUrl())
        assertEquals("https://example.com/v1/ws/devices/F2-789E", official.socketUrl("F2-789E"))
        assertEquals(official.devicesUrl(), official.copy(baseUrl = "https://example.com/v1").devicesUrl())
        val verification = official.copy(type = ServerType.VERIFICATION)
        assertEquals("https://example.com/ws/F2-789E", verification.socketUrl("F2-789E"))
    }

    @Test
    fun lowersResolutionOnlyWhenNobodyWatches() {
        assertEquals(960 to 720, StreamPolicy.targetSize(1280, 960, preview = false))
        assertEquals(960 to 540, StreamPolicy.targetSize(1920, 1080, preview = false))
        assertEquals(1280 to 960, StreamPolicy.targetSize(1280, 960, preview = true))
        assertEquals(800_000, StreamPolicy.bitrate(960, 720, 5.0, requestedKbps = 800))
    }

    @Test
    fun followsRequestedFrameRateUpToFifteen() {
        assertEquals(15.0, StreamPolicy.sendFps(15.0), 0.0)
        assertEquals(5.0, StreamPolicy.sendFps(5.0), 0.0)
        assertEquals(15.0, StreamPolicy.sendFps(30.0), 0.0)
        val pacer = FramePacer()
        val sent = (0 until 150).count { pacer.shouldSend(10_000 + it * 1000L / 15 + if (it % 2 == 0) 8 else -8, 15.0) }
        assertEquals(150.0, sent.toDouble(), 2.0)
    }

    @Test
    fun pacerKeepsRequestedRateWithJitteryCapture() {
        val pacer = FramePacer()
        // 15fps で撮る時刻が ±8ms 揺れても、10 秒でほぼ 50 枚（5fps）になる
        val sent = (0 until 150).count { pacer.shouldSend(10_000 + it * 1000L / 15 + if (it % 2 == 0) 8 else -8, 5.0) }
        assertEquals(50.0, sent.toDouble(), 1.0)
    }

    @Test
    fun frameHeaderIsTwelveBytesBigEndian() {
        val data = FrameHeader.wrap(byteArrayOf(9), 0x0102030405060708, jpeg = false)
        assertArrayEquals(byteArrayOf(72, 68, 70, 49, 1, 2, 3, 4, 5, 6, 7, 8, 9), data)
    }
}
