package dev.esharp.camera.stream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.esharp.camera.MainActivity
import dev.esharp.camera.R
import dev.esharp.camera.data.CameraSettings
import dev.esharp.camera.data.ServerState
import dev.esharp.camera.data.ServerType
import dev.esharp.camera.data.Settings
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 映像を送る前面サービス。サーバーの指示（状態）に従って、カメラ → 符号化 → WebSocket と流す。
 * 送るかどうか・fps・解像度は、すべて管理画面が決める。
 */
class StreamService : LifecycleService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var camera: CameraSource
    private val encoder = H264Encoder { data, ptsUs -> send(data, ptsUs / 1000, jpeg = false) }

    @Volatile private var socket: ControlSocket? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    // サーバーが決めた状態
    @Volatile private var sendFps = 0.0
    @Volatile private var preview = false
    @Volatile private var settings = CameraSettings()
    @Volatile private var idrWanted = false
    @Volatile private var withHeader = false

    private var boundKey: String? = null // メインスレッドだけで触る
    @Volatile private var actualSize: Pair<Int, Int>? = null

    // 解析スレッドだけで触る
    private val pacer = FramePacer()
    private var nextThumbnailAt = 0L
    private var bytes = 0L
    private var bytesSince = 0L

    private var notificationText = ""

    override fun onCreate() {
        super.onCreate()
        camera = CameraSource(this, this, ::onFrame)
        lifecycleScope.launch { StreamState.previewWanted.collect { refreshCamera() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val store = Settings(this)
        val server = store.server
        val device = store.selected
        if (intent?.action == ACTION_STOP || server == null || device == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForegroundNow()
        } catch (e: Exception) {
            // アプリの画面が見えていないと、camera の前面サービスは始められない
            StreamState.status.value = StreamStatus(problem = Problem.CAMERA, detail = e.message.orEmpty())
            stopSelf()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        // 時刻ヘッダーと JPEG は、検証用サーバーだけが対応している（OpenAPI は H.264 の生の 1 フレーム）
        withHeader = server.type == ServerType.VERIFICATION
        socket?.close()
        sendFps = 0.0
        StreamState.status.value = StreamStatus(running = true)
        socket = ControlSocket(server.socketUrl(device.id), server.allowSelfSigned, listener).also { it.connect() }
        refreshCamera()
        updateNotification()
        // システムに止められた後の自動再開はしない（画面が見えていないとカメラを使えないため）
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        socket?.close()
        socket = null
        sendFps = 0.0
        camera.release()
        encoder.stop()
        releaseWakeLock()
        holdWifi(false)
        StreamState.status.update { StreamStatus(problem = it.problem, detail = it.detail) }
        StreamState.thumbnail.value = null
        super.onDestroy()
    }

    // ---- サーバーからの指示 ------------------------------------------------

    private val listener = object : ControlSocket.Listener {
        override fun onOpen() = onMain {
            StreamState.status.update { it.copy(connected = true, problem = Problem.NONE, detail = "") }
            idrWanted = true
            reportCaps()
            updateNotification()
        }

        override fun onState(state: ServerState) = onMain {
            if (state.idr || state.preview != preview) idrWanted = true
            val cameraChanged = state.camera != settings
            sendFps = StreamPolicy.sendFps(state.sendFps)
            preview = state.preview
            settings = state.camera
            StreamState.status.update { it.copy(recognize = state.recognize, sendFps = sendFps, lines = state.lines) }
            holdWifi(sendFps > 0)
            refreshCamera()
            if (cameraChanged) reportCaps()
            updateNotification()
        }

        override fun onClosed(code: Int, reason: String) = onMain {
            sendFps = 0.0
            val problem = when (code) {
                ControlSocket.CLOSE_NOT_REGISTERED -> Problem.NOT_REGISTERED
                ControlSocket.CLOSE_REPLACED -> Problem.REPLACED
                else -> Problem.UNREACHABLE
            }
            StreamState.status.update {
                it.copy(connected = false, recognize = false, sendFps = 0.0, kbps = 0, problem = problem, detail = reason)
            }
            holdWifi(false)
            // つなぎ直さない切断では、CPU を起こしておく必要がない
            if (problem == Problem.NOT_REGISTERED || problem == Problem.REPLACED) releaseWakeLock()
            refreshCamera()
            updateNotification()
        }
    }

    /** 通信スレッドの通知を、メインスレッドにそろえる。サービス終了後のものは捨てる。 */
    private fun onMain(block: () -> Unit) {
        main.post { if (socket != null) block() }
    }

    // ---- カメラの入り切り（メインスレッド） --------------------------------

    /** 送る間と、画面で見ている間だけカメラを動かす。 */
    private fun refreshCamera() {
        val need = socket != null && (sendFps > 0 || StreamState.previewWanted.value)
        if (sendFps <= 0) encoder.stop()
        if (!need) {
            if (boundKey != null) camera.unbind()
            boundKey = null
            return
        }
        val s = settings
        val (w, h) = StreamPolicy.targetSize(s.width, s.height, preview)
        val key = "$w x $h|${s.deviceId}|${s.zoom}"
        if (key == boundKey) return
        boundKey = key
        camera.bind(w, h, s.deviceId, s.zoom) { error ->
            if (error != null) {
                boundKey = null
                StreamState.status.update { it.copy(problem = Problem.CAMERA, detail = error) }
            }
        }
    }

    private fun reportCaps() {
        val s = socket ?: return
        runCatching { CameraCaps.report(this, settings, actualSize) }.getOrNull()?.let(s::sendText)
    }

    // ---- フレームの処理（解析スレッド） ------------------------------------

    private fun onFrame(img: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            val size = img.width to img.height
            if (size != actualSize) {
                actualSize = size
                StreamState.status.update { it.copy(width = size.first, height = size.second) }
                main.post { reportCaps() }
            }
            if (StreamState.previewWanted.value && now >= nextThumbnailAt) {
                nextThumbnailAt = now + 1000
                StreamState.thumbnail.value = YuvUtil.toJpeg(img, 55)
            }
            val fps = sendFps
            if (fps <= 0 || socket?.isOpen != true || !pacer.shouldSend(now, fps)) return

            val capturedAt = System.currentTimeMillis()
            val s = settings
            if (s.jpeg && withHeader) {
                encoder.stop()
                send(YuvUtil.toJpeg(img, s.jpegQuality), capturedAt, jpeg = true)
                return
            }
            val bps = StreamPolicy.bitrate(img.width, img.height, fps, s.bitrateKbps)
            if (encoder.prepare(img.width, img.height, bps, fps.toInt())) idrWanted = true
            // 低い fps では毎フレームをキーフレームにして、途中から見てもすぐ映るようにする
            val key = idrWanted || fps <= 2
            idrWanted = false
            if (!encoder.encode(img, capturedAt * 1000, key) && key) idrWanted = true
        } catch (e: Exception) {
            StreamState.status.update { it.copy(problem = Problem.ENCODER, detail = e.message.orEmpty()) }
        } finally {
            img.close()
        }
    }

    private fun send(frame: ByteArray, capturedAtMs: Long, jpeg: Boolean) {
        val data = if (withHeader) FrameHeader.wrap(frame, capturedAtMs, jpeg) else frame
        if (socket?.sendBinary(data) != true) {
            idrWanted = true // 捨てたら、次はキーフレーム
            return
        }
        bytes += data.size
        val now = SystemClock.elapsedRealtime()
        if (now - bytesSince >= 1000) {
            val kbps = (bytes * 8 / (now - bytesSince)).toInt()
            bytes = 0
            bytesSince = now
            StreamState.status.update { it.copy(kbps = kbps) }
        }
    }

    // ---- 通知とロック ------------------------------------------------------

    private fun startForegroundNow() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "映像の送信", NotificationManager.IMPORTANCE_LOW))
        notificationText = "起動しています…"
        val notification = notification(notificationText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        val status = StreamState.status.value
        val text = when {
            status.problem == Problem.NOT_REGISTERED -> "端末の登録がありません"
            status.problem == Problem.REPLACED -> "別のスマホに切り替わりました"
            !status.connected -> "サーバーに接続中…"
            sendFps > 0 -> "${if (status.recognize) "混雑観測中" else "プレビュー配信中"} ${sendFps.toInt()}fps"
            else -> "待機中"
        }
        if (text == notificationText) return
        notificationText = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, StreamService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build())
            .build()
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "esharp:stream").also { wakeLock = it }
        if (!lock.isHeld) lock.acquire()
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    /** Wi-Fi の省電力を止めるのは、映像を送っている間だけ。 */
    @Suppress("DEPRECATION")
    private fun holdWifi(hold: Boolean) {
        val lock = wifiLock ?: applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "esharp:stream")
            .also {
                it.setReferenceCounted(false)
                wifiLock = it
            }
        if (hold) lock.acquire() else if (lock.isHeld) lock.release()
    }

    companion object {
        private const val ACTION_STOP = "dev.esharp.camera.STOP"
        private const val CHANNEL = "stream"
        private const val NOTIFICATION_ID = 1

        /** アプリの画面が見えている間に呼ぶこと。 */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, StreamService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, StreamService::class.java))
        }
    }
}
