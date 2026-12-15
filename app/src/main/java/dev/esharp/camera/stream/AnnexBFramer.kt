package dev.esharp.camera.stream

import android.media.MediaCodec

/**
 * 符号化の出力（H.264 Annex B）を、送る 1 フレームにまとめる。SPS/PPS（設定の出力）は覚えておき、
 * キーフレームに付いていなければ前に付ける（機種によっては付かないため）。
 */
class AnnexBFramer {
    private var config: ByteArray? = null

    fun reset() {
        config = null
    }

    /** 送るフレーム。設定の出力なら null。 */
    fun frame(data: ByteArray, flags: Int): ByteArray? {
        if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
            config = data
            return null
        }
        val key = flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        val head = config
        return if (key && head != null && !startsWithSps(data)) head + data else data
    }

    private fun startsWithSps(d: ByteArray): Boolean {
        val i = if (d.size > 4 && d[2].toInt() == 0 && d[3].toInt() == 1) 4 else 3
        return d.size > i && (d[i].toInt() and 0x1f) == 7
    }
}
