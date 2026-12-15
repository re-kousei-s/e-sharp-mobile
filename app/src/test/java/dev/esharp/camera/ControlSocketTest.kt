package dev.esharp.camera

import dev.esharp.camera.data.ServerState
import dev.esharp.camera.stream.ControlSocket
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class ControlSocketTest {
    private val server = MockWebServer()
    private val closes = LinkedBlockingQueue<Int>()
    private var socket: ControlSocket? = null

    private val listener = object : ControlSocket.Listener {
        override fun onOpen() {}
        override fun onState(state: ServerState) {}
        override fun onClosed(code: Int, reason: String) {
            closes.add(code)
        }
    }

    @After
    fun tearDown() {
        socket?.close()
        runCatching { server.shutdown() }
    }

    /** 接続を受けたら、指定のコードですぐ閉じる。 */
    private fun closingWith(code: Int) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
            webSocket.close(code, "test")
        }
    })

    private fun connect() {
        socket = ControlSocket(server.url("/ws").toString(), false, listener, retryDelayMs = 50).also { it.connect() }
    }

    private fun nextClose() = closes.poll(5, TimeUnit.SECONDS)

    @Test
    fun doesNotReconnectWhenDeviceIsNotRegistered() = assertNoRetry(4404)

    @Test
    fun doesNotReconnectWhenReplaced() = assertNoRetry(4410)

    private fun assertNoRetry(code: Int) {
        server.enqueue(closingWith(code))
        connect()
        assertEquals(code, nextClose())
        Thread.sleep(300)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun reconnectsAfterOtherCloses() {
        server.enqueue(closingWith(1011))
        server.enqueue(closingWith(4404))
        connect()
        assertEquals(1011, nextClose())
        assertEquals(4404, nextClose())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun retryDelayDoublesUpToTheLimit() {
        assertEquals(4000, ControlSocket.nextRetryDelay(2000, 30_000))
        assertEquals(30_000, ControlSocket.nextRetryDelay(16_000, 30_000))
        assertEquals(30_000, ControlSocket.nextRetryDelay(30_000, 30_000))
    }

    @Test
    fun treatsHandshake404AsNotRegistered() {
        server.enqueue(MockResponse().setResponseCode(404))
        connect()
        assertEquals(4404, nextClose())
    }
}
