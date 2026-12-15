package dev.esharp.camera.stream

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface

/**
 * カメラの映像を、CPU でコピーせずに符号化する（カメラが符号化の入力 Surface に直接書く）。
 * カメラは 15fps より下げられない機種があるので、送る fps への間引きは符号化の側で行う（max-fps-to-encoder）。
 * 出力は専用のスレッドで受け取り、onFrame に渡す。1 つのカメラの接続ごとに作り、使い終わったら stop する。
 *
 * 送る fps への間引きに Android 10 の設定を使うので、それより前の端末では使わない（呼ぶ側で分ける）。
 *
 * @param realtimeClock カメラの時刻が elapsedRealtime 基準なら true、uptime（System.nanoTime）基準なら false
 */
class SurfaceEncoder(
    private val realtimeClock: Boolean,
    private val onFrame: (data: ByteArray, capturedAtMs: Long) -> Unit,
    private val onError: (Exception) -> Unit,
) {
    private val thread = HandlerThread("esharp-encoder").apply { start() }
    private val framer = AnnexBFramer()
    private var codec: MediaCodec? = null
    private var bitrate = 0

    val width get() = size.first
    val height get() = size.second
    private var size = 0 to 0

    /** 符号化を始め、カメラが書く Surface を返す。 */
    fun start(w: Int, h: Int, bps: Int, fps: Double): Surface {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "Android 10 以降だけ" }
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps.toInt().coerceAtLeast(1))
            // 低い fps では毎フレームをキーフレームにして、途中から見てもすぐ映るようにする
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (fps <= 2) 0 else 10)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            c.setCallback(callback, Handler(thread.looper))
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = c.createInputSurface()
            c.start()
            synchronized(this) {
                codec = c
                bitrate = bps
                size = w to h
            }
            return surface
        } catch (e: Exception) {
            c.release()
            thread.quitSafely()
            throw e
        }
    }

    @Synchronized
    fun requestKeyFrame() {
        runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    @Synchronized
    fun setBitrate(bps: Int) {
        val c = codec ?: return
        if (bps == bitrate) return
        runCatching { c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps) }) }
        bitrate = bps
    }

    /** カメラがこの Surface を使い終わってから呼ぶ。 */
    fun stop() {
        val c = synchronized(this) { codec.also { codec = null } } ?: return
        runCatching { c.stop() }
        c.release()
        thread.quitSafely()
    }

    /** カメラの撮影時刻（µs）を、壁時計のミリ秒にする。 */
    private fun wallClockMs(ptsUs: Long): Long {
        val nowUs = if (realtimeClock) SystemClock.elapsedRealtimeNanos() / 1000 else System.nanoTime() / 1000
        return System.currentTimeMillis() - (nowUs - ptsUs) / 1000
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit // 入力は Surface

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                val buffer = codec.getOutputBuffer(index)
                if (buffer != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    buffer.get(data)
                    framer.frame(data, info.flags)?.let { onFrame(it, wallClockMs(info.presentationTimeUs)) }
                }
                codec.releaseOutputBuffer(index, false)
            } catch (e: IllegalStateException) {
                // stop した後に届いた出力は捨てる
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) = onError(e)

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
    }
}
