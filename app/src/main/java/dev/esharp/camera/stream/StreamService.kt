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
import android.view.Surface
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

    // 符号化に直接書かせる送り方（Android 10 以降）。encoders はメインスレッドだけで触る
    @Volatile private var directMode = false
    @Volatile private var direct: SurfaceEncoder? = null
    private val encoders = HashMap<Surface, SurfaceEncoder>()

    // 解析スレッドだけで触る
    private val pacer = FramePacer()
    private val jpeg = YuvToJpeg()
    private var nextThumbnailAt = 0L
    private var bytes = 0L
    private var bytesSince = 0L
    private var lastError: String? = null

    private val stats = FrameStats()
    private var powerLog: PowerLog? = null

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
        if (powerLog == null) powerLog = PowerLog(this, stats).also { it.start() }
        Diag.i("送信を開始します（${server.type}・端末 ${device.id}）")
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
        Diag.i("送信を終了します")
        powerLog?.stop()
        powerLog = null
        socket?.close()
        socket = null
        sendFps = 0.0
        camera.release()
        encoder.stop()
        encoders.values.forEach { it.stop() }
        encoders.clear()
        direct = null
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
            requestKeyFrame()
            reportCaps()
            updateNotification()
        }

        override fun onState(state: ServerState) = onMain {
            if (state.idr || state.preview != preview) requestKeyFrame()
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

    /**
     * 送る間と、画面で見ている間だけカメラを動かす。
     * H.264 は、画面が見えていない間はカメラから符号化へ直接書かせる（CPU でコピーしない）。
     * 画面が見えている間（プレビューの画像が要る間）は、解析用の画像から符号化する。Pixel 6 では、
     * 符号化への直接の出力と解析用の出力を同時に開くと、カメラのシステム側（camera.provider）が
     * 「stride_y >= width」で落ち続けたため、2 つを同時には開かない。
     */
    private fun refreshCamera() {
        val previewWanted = StreamState.previewWanted.value
        val need = socket != null && (sendFps > 0 || previewWanted)
        val s = settings
        val sending = sendFps > 0
        val useDirect = sending && !previewWanted && !(s.jpeg && withHeader) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val analyze = previewWanted || (sending && !useDirect)
        directMode = useDirect
        if (!sending || useDirect) encoder.stop()
        if (!need) {
            if (boundKey != null) camera.unbind()
            boundKey = null
            return
        }
        val (w, h) = StreamPolicy.targetSize(s.width, s.height, preview)
        // 直接書かせるときは、fps を変えるのに符号化を作り直す（間引きを符号化の設定でしているため）
        val key = "$w x $h|${s.deviceId}|${s.zoom}|direct=$useDirect|${if (useDirect) sendFps else 0.0}|analyze=$analyze"
        if (key == boundKey) {
            direct?.let { it.setBitrate(StreamPolicy.bitrate(it.width, it.height, sendFps, s.bitrateKbps)) }
            return
        }
        boundKey = key
        camera.bind(w, h, s.deviceId, s.zoom, analyze, if (useDirect) surfaceTarget else null) { error ->
            if (error != null) {
                Diag.w("カメラを開けません：$error")
                boundKey = null
                StreamState.status.update { it.copy(problem = Problem.CAMERA, detail = error) }
            }
        }
    }

    /** 次に送るフレームをキーフレームにする。 */
    private fun requestKeyFrame() {
        idrWanted = true
        direct?.requestKeyFrame()
    }

    private fun updateSize(width: Int, height: Int) {
        val size = width to height
        if (size == actualSize) return
        actualSize = size
        StreamState.status.update { it.copy(width = width, height = height) }
        main.post { reportCaps() }
    }

    /** カメラが直接書く符号化。カメラが決めた大きさで作り、カメラが使い終わったら止める（メインスレッド）。 */
    private val surfaceTarget = object : CameraSource.SurfaceTarget {
        override fun open(width: Int, height: Int): Surface {
            val fps = sendFps
            val bps = StreamPolicy.bitrate(width, height, fps, settings.bitrateKbps)
            val created = SurfaceEncoder(
                realtimeClock = camera.realtimeTimestamps(settings.deviceId),
                onFrame = { data, capturedAtMs ->
                    stats.encodes.incrementAndGet()
                    send(data, capturedAtMs, jpeg = false)
                },
                onError = { e ->
                    Diag.w("符号化に失敗しました", e)
                    StreamState.status.update { it.copy(problem = Problem.ENCODER, detail = e.message.orEmpty()) }
                },
            )
            val surface = created.start(width, height, bps, fps)
            encoders[surface] = created
            direct = created
            updateSize(width, height)
            Diag.i("符号化を設定しました（カメラから直接）：$width×$height ${bps / 1000}kbps ${fps}fps")
            return surface
        }

        override fun closed(surface: Surface) {
            encoders.remove(surface)?.let {
                if (direct === it) direct = null
                it.stop()
            }
            surface.release()
        }
    }

    private fun reportCaps() {
        val s = socket ?: return
        runCatching { CameraCaps.report(this, settings, actualSize) }
            .onFailure { Diag.w("カメラの能力を報告できません", it) }
            .getOrNull()?.let(s::sendText)
    }

    // ---- フレームの処理（解析スレッド） ------------------------------------

    private fun onFrame(img: ImageProxy) {
        try {
            stats.captured.incrementAndGet()
            val now = SystemClock.elapsedRealtime()
            // 直接書かせているときは、送る映像の大きさは符号化の側で決まる
            if (!directMode) updateSize(img.width, img.height)
            if (StreamState.previewWanted.value && now >= nextThumbnailAt) {
                nextThumbnailAt = now + 1000
                val startedNs = System.nanoTime()
                StreamState.thumbnail.value = jpeg.convert(img, 55)
                stats.thumbnailNs.addAndGet(System.nanoTime() - startedNs)
                stats.thumbnails.incrementAndGet()
            }
            val fps = sendFps
            if (directMode || fps <= 0 || socket?.isOpen != true) return
            if (!pacer.shouldSend(now, fps)) {
                stats.skipped.incrementAndGet()
                encoder.poll() // 前に入れたフレームの符号化が終わっていれば、待たずに送る
                return
            }

            val capturedAt = System.currentTimeMillis()
            val s = settings
            if (s.jpeg && withHeader) {
                encoder.stop()
                send(jpeg.convert(img, s.jpegQuality), capturedAt, jpeg = true)
                return
            }
            val bps = StreamPolicy.bitrate(img.width, img.height, fps, s.bitrateKbps)
            if (encoder.prepare(img.width, img.height, bps, fps.toInt())) {
                idrWanted = true
                Diag.i("符号化を設定しました：${img.width}×${img.height} ${bps / 1000}kbps ${fps}fps")
            }
            // 低い fps では毎フレームをキーフレームにして、途中から見てもすぐ映るようにする
            val key = idrWanted || fps <= 2
            idrWanted = false
            val startedNs = System.nanoTime()
            val queued = encoder.encode(img, capturedAt * 1000, key)
            stats.encodeNs.addAndGet(System.nanoTime() - startedNs)
            stats.encodes.incrementAndGet()
            if (!queued) {
                stats.encoderDropped.incrementAndGet()
                if (key) idrWanted = true
            }
            lastError = null
        } catch (e: Exception) {
            // 毎フレーム同じ失敗が続くことがあるので、ログは内容が変わったときだけ
            val message = e.message ?: e.toString()
            if (message != lastError) Diag.w("フレームを処理できません", e)
            lastError = message
            StreamState.status.update { it.copy(problem = Problem.ENCODER, detail = e.message.orEmpty()) }
        } finally {
            img.close()
        }
    }

    /** 解析スレッドか、符号化のスレッド（直接書かせるとき）から呼ばれる。 */
    @Synchronized
    private fun send(frame: ByteArray, capturedAtMs: Long, jpeg: Boolean) {
        val data = if (withHeader) FrameHeader.wrap(frame, capturedAtMs, jpeg) else frame
        if (socket?.sendBinary(data) != true) {
            stats.sendDropped.incrementAndGet()
            requestKeyFrame() // 捨てたら、次はキーフレーム
            return
        }
        stats.sent.incrementAndGet()
        stats.sentBytes.addAndGet(data.size.toLong())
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
