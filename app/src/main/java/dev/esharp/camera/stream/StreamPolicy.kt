package dev.esharp.camera.stream

import java.nio.ByteBuffer

/** 送る映像の決めごと（Android に依存しない計算だけ）。 */
object StreamPolicy {
    const val MAX_FPS = 15

    /**
     * ズームは 1.0（メインのカメラ）より下げない。Pixel などは 1 より小さいズームで超広角に切り替え、
     * 実測では電池の減りが大きかった（送信中 約 550mA）。指定がなければ 1.0。
     */
    const val MIN_ZOOM = 1f

    fun zoom(requested: Float?, deviceMin: Float, deviceMax: Float): Float =
        (requested ?: MIN_ZOOM).coerceAtLeast(MIN_ZOOM).coerceIn(minOf(deviceMin.coerceAtLeast(MIN_ZOOM), deviceMax), deviceMax)
    private const val RECOGNITION_WIDTH = 960

    /** fps は管理画面の指示どおり（観測中かどうかに関係なく 15 まで）。 */
    fun sendFps(requested: Double): Double = requested.coerceIn(0.0, MAX_FPS.toDouble())

    /** リアルタイム表示を見られていない間は、横 960px に落とす。 */
    fun targetSize(width: Int, height: Int, preview: Boolean): Pair<Int, Int> {
        if (preview || width <= RECOGNITION_WIDTH) return width to height
        return RECOGNITION_WIDTH to ((height * RECOGNITION_WIDTH / width) and 1.inv())
    }

    /** 指示があればそれに従い、なければ解像度と fps から決める（上限 4Mbps）。戻り値は bps。 */
    fun bitrate(width: Int, height: Int, fps: Double, requestedKbps: Int?): Int {
        if (requestedKbps != null) return (requestedKbps.toLong() * 1000).coerceIn(100_000, 8_000_000).toInt()
        val base = (1_000_000.0 * width * height / (1280 * 720)).coerceIn(600_000.0, 3_000_000.0)
        return (base * (1 + (fps - 5).coerceAtLeast(0.0) / 12.5)).coerceAtMost(4_000_000.0).toInt()
    }
}

/**
 * 撮ったフレームを、指示の fps に間引く。撮影の時刻は揺れるので、前回の実時刻ではなく予定の時刻を基準にして、
 * 平均が指示の fps になるようにする。
 */
class FramePacer {
    private var due = 0L

    fun shouldSend(nowMs: Long, fps: Double): Boolean {
        val interval = (1000.0 / fps).toLong()
        if (nowMs < due - TOLERANCE_MS) return false
        // 大きく遅れた（止まっていた）ときは、まとめて送らずに今から数え直す
        due = if (nowMs - due > interval) nowMs + interval else due + interval
        return true
    }

    private companion object {
        const val TOLERANCE_MS = 1000L / StreamPolicy.MAX_FPS / 2
    }
}

/** 各フレームの先頭に付ける 12 バイト：種類（HDF1 / HDJ1）＋撮影時刻（ミリ秒、ビッグエンディアン）。 */
object FrameHeader {
    fun wrap(frame: ByteArray, capturedAtMs: Long, jpeg: Boolean): ByteArray =
        ByteBuffer.allocate(12 + frame.size)
            .put((if (jpeg) "HDJ1" else "HDF1").toByteArray(Charsets.US_ASCII))
            .putLong(capturedAtMs)
            .put(frame)
            .array()
}
