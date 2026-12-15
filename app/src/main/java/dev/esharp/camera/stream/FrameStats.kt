package dev.esharp.camera.stream

import java.util.concurrent.atomic.AtomicLong

/**
 * フレームの数え上げ。解析スレッドで足し、記録のスレッドが 1 分ごとにまとめて読み出す（読み出すと 0 に戻る）。
 * 送られなかったフレームは、理由ごとに分けて数える。
 */
class FrameStats {
    val captured = AtomicLong()
    val sent = AtomicLong()
    val sentBytes = AtomicLong()

    /** 指示の fps に合わせて間引いた。 */
    val skipped = AtomicLong()

    /** 符号化の入力に空きがなかった。 */
    val encoderDropped = AtomicLong()

    /** 送信待ちが溜まっていた、または切れていた。 */
    val sendDropped = AtomicLong()

    /** 1 フレームの符号化と送信にかかった時間。 */
    val encodeNs = AtomicLong()
    val encodes = AtomicLong()

    /** プレビュー用の JPEG を作る時間。 */
    val thumbnailNs = AtomicLong()
    val thumbnails = AtomicLong()

    fun take() = Snapshot(
        captured = captured.getAndSet(0),
        sent = sent.getAndSet(0),
        sentBytes = sentBytes.getAndSet(0),
        skipped = skipped.getAndSet(0),
        encoderDropped = encoderDropped.getAndSet(0),
        sendDropped = sendDropped.getAndSet(0),
        encodeMs = average(encodeNs.getAndSet(0), encodes.getAndSet(0)),
        thumbnailMs = average(thumbnailNs.getAndSet(0), thumbnails.getAndSet(0)),
    )

    private fun average(totalNs: Long, count: Long) = if (count == 0L) 0.0 else totalNs / count / 1e6

    data class Snapshot(
        val captured: Long,
        val sent: Long,
        val sentBytes: Long,
        val skipped: Long,
        val encoderDropped: Long,
        val sendDropped: Long,
        val encodeMs: Double,
        val thumbnailMs: Double,
    )
}
