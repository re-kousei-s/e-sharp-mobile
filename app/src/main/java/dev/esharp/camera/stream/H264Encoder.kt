package dev.esharp.camera.stream

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import androidx.camera.core.ImageProxy

/**
 * カメラの 1 フレーム（YUV）を H.264（Annex B）にする。キーフレームには SPS/PPS を付ける。
 * 符号化はカメラの解析スレッド、停止はメインスレッドから呼ばれるので、すべて排他する。
 */
class H264Encoder(private val onFrame: (data: ByteArray, ptsUs: Long) -> Unit) {
    private var codec: MediaCodec? = null
    private var config: ByteArray? = null // SPS + PPS
    private val copier = PlaneCopier()

    private var width = 0
    private var height = 0
    private var bitrate = 0

    /** サイズが変わったら作り直す（true）。ビットレートだけならそのまま変える。 */
    @Synchronized
    fun prepare(w: Int, h: Int, bps: Int, fps: Int): Boolean {
        val current = codec
        if (current != null && w == width && h == height) {
            if (bps != bitrate) {
                current.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps) })
                bitrate = bps
            }
            return false
        }
        stop()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps.coerceAtLeast(1))
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        }
        val created = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            created.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            created.start()
        } catch (e: Exception) {
            created.release()
            throw e
        }
        codec = created
        width = w
        height = h
        bitrate = bps
        config = null
        return true
    }

    @Synchronized
    fun stop() {
        val c = codec ?: return
        codec = null
        runCatching { c.stop() }
        c.release()
    }

    /** 入力に空きがなければ捨てる（false）。 */
    @Synchronized
    fun encode(img: ImageProxy, ptsUs: Long, keyFrame: Boolean): Boolean {
        val c = codec ?: return false
        if (img.width != width || img.height != height) return false
        if (keyFrame) c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        val index = c.dequeueInputBuffer(0)
        if (index < 0) {
            drain(c)
            return false
        }
        val input = c.getInputImage(index)
        if (input == null) {
            c.queueInputBuffer(index, 0, 0, ptsUs, 0)
            return false
        }
        copyPlane(img.planes[0], input.planes[0], width, height)
        copyPlane(img.planes[1], input.planes[1], width / 2, height / 2)
        copyPlane(img.planes[2], input.planes[2], width / 2, height / 2)
        c.queueInputBuffer(index, 0, width * height * 3 / 2, ptsUs, 0)
        drain(c)
        return true
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = c.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (index < 0) continue
            val buffer = c.getOutputBuffer(index)
            if (buffer != null && info.size > 0) {
                val data = ByteArray(info.size)
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                buffer.get(data)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    config = data
                } else {
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    // 機種によってはキーフレームに SPS/PPS が付かないので、付けて渡す
                    val head = config
                    onFrame(if (key && head != null && !startsWithSps(data)) head + data else data, info.presentationTimeUs)
                }
            }
            c.releaseOutputBuffer(index, false)
        }
    }

    private fun startsWithSps(d: ByteArray): Boolean {
        val i = if (d.size > 4 && d[2].toInt() == 0 && d[3].toInt() == 1) 4 else 3
        return d.size > i && (d[i].toInt() and 0x1f) == 7
    }

    private fun copyPlane(src: ImageProxy.PlaneProxy, dst: Image.Plane, w: Int, h: Int) {
        copier.copy(src.buffer, src.rowStride, src.pixelStride, dst.buffer, dst.rowStride, dst.pixelStride, w, h)
    }
}
