package dev.esharp.camera.stream

import dev.esharp.camera.data.Http
import dev.esharp.camera.data.Parser
import dev.esharp.camera.data.ServerState
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * サーバーとの接続（WebSocket 1 本）。切れたらつなぎ直す。間隔は 2 秒から倍々に延ばし、30 秒で止める
 * （サーバーが長く落ちていても、電池を食い続けないように）。つながったら 2 秒に戻す。
 * 4404（端末の登録がない）と 4410（同じ端末の別の接続が来た）ではつなぎ直さない。
 */
class ControlSocket(
    private val url: String,
    allowSelfSigned: Boolean,
    private val listener: Listener,
    private val retryDelayMs: Long = 2000,
    private val maxRetryDelayMs: Long = 30_000,
) {
    interface Listener {
        fun onOpen()
        fun onState(state: ServerState)

        /** code が -1 なら通信の失敗。 */
        fun onClosed(code: Int, reason: String)
    }

    private val client = Http.client(allowSelfSigned)
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val retry = Executors.newSingleThreadScheduledExecutor()

    private var socket: WebSocket? = null
    private var wanted = false
    private var nextDelayMs = retryDelayMs

    @Volatile
    var isOpen = false
        private set

    @Synchronized
    fun connect() {
        wanted = true
        open()
    }

    @Synchronized
    private fun open() {
        if (!wanted) return
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isCurrent(webSocket)) return
                synchronized(this@ControlSocket) { nextDelayMs = retryDelayMs }
                isOpen = true
                Diag.i("サーバーにつながりました")
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!isCurrent(webSocket)) return
                val state = runCatching { Parser.serverState(text) }
                    .onFailure { Diag.w("読めない指示を無視しました：${text.take(200)}", it) }
                    .getOrNull() ?: return
                Diag.d { "指示：$text" }
                listener.onState(state)
            }

            // サーバーから閉じられたときは、まずここに来る。こちらも閉じないと onClosed まで進まない
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL_CLOSURE, null)
                closed(webSocket, code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed(webSocket, code, reason)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // 登録がない端末は、ハンドシェイクの 404 で断られる（OpenAPI の定義）
                val code = if (response?.code == 404) CLOSE_NOT_REGISTERED else -1
                closed(webSocket, code, t.message ?: "接続できません")
            }
        })
    }

    @Synchronized
    private fun isCurrent(webSocket: WebSocket) = wanted && socket === webSocket

    private fun closed(webSocket: WebSocket, code: Int, reason: String) {
        synchronized(this) {
            if (!isCurrent(webSocket)) return // 同じ接続の 2 回目の通知
            socket = null
            isOpen = false
            if (code != CLOSE_NOT_REGISTERED && code != CLOSE_REPLACED) {
                Diag.i("切断されました（$code $reason）。${nextDelayMs / 1000.0} 秒後につなぎ直します")
                retry.schedule(::open, nextDelayMs, TimeUnit.MILLISECONDS)
                nextDelayMs = nextRetryDelay(nextDelayMs, maxRetryDelayMs)
            } else {
                Diag.i("切断されました（$code $reason）。つなぎ直しません")
            }
        }
        listener.onClosed(code, reason)
    }

    /** 映像を送る。送信待ちが溜まっているときは捨てる（false）。 */
    fun sendBinary(data: ByteArray): Boolean {
        val s = synchronized(this) { socket } ?: return false
        if (!isOpen || s.queueSize() > MAX_QUEUED_BYTES) return false
        return s.send(data.toByteString())
    }

    fun sendText(text: String) {
        val s = synchronized(this) { socket } ?: return
        if (isOpen) s.send(text)
    }

    @Synchronized
    fun close() {
        wanted = false
        isOpen = false
        retry.shutdownNow()
        socket?.close(NORMAL_CLOSURE, "bye")
        socket = null
    }

    companion object {
        const val CLOSE_NOT_REGISTERED = 4404
        const val CLOSE_REPLACED = 4410
        private const val NORMAL_CLOSURE = 1000
        private const val MAX_QUEUED_BYTES = 1_500_000L

        fun nextRetryDelay(currentMs: Long, maxMs: Long): Long = (currentMs * 2).coerceAtMost(maxMs)
    }
}
