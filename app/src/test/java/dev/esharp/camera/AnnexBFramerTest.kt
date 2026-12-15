package dev.esharp.camera

import android.media.MediaCodec
import dev.esharp.camera.stream.AnnexBFramer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnnexBFramerTest {
    private val sps = byteArrayOf(0, 0, 0, 1, 0x67, 1, 2)
    private val idr = byteArrayOf(0, 0, 0, 1, 0x65, 9)
    private val p = byteArrayOf(0, 0, 0, 1, 0x41, 8)

    @Test
    fun keepsConfigAndPrependsItToKeyFrames() {
        val f = AnnexBFramer()
        assertNull(f.frame(sps, MediaCodec.BUFFER_FLAG_CODEC_CONFIG))
        assertArrayEquals(sps + idr, f.frame(idr, MediaCodec.BUFFER_FLAG_KEY_FRAME))
    }

    @Test
    fun leavesOtherFramesAlone() {
        val f = AnnexBFramer()
        f.frame(sps, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
        assertArrayEquals(p, f.frame(p, 0))
    }

    @Test
    fun doesNotDoublePrependWhenKeyFrameAlreadyHasSps() {
        val f = AnnexBFramer()
        f.frame(sps, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
        assertArrayEquals(sps + idr, f.frame(sps + idr, MediaCodec.BUFFER_FLAG_KEY_FRAME))
    }
}
