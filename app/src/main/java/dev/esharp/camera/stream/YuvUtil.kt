package dev.esharp.camera.stream

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * カメラの YUV 画像を JPEG にする（画面のプレビューと、JPEG 送信に使う）。
 * 1 画素ずつ ByteBuffer を読むと CPU を食うので、PlaneCopier で行ごとに写し、作業用の配列は使い回す。
 * 解析スレッドだけで使うこと。
 */
class YuvToJpeg {
    private val copier = PlaneCopier()
    private var nv21 = ByteArray(0)
    private val out = ByteArrayOutputStream()

    fun convert(img: ImageProxy, quality: Int): ByteArray {
        val w = img.width
        val h = img.height
        val size = w * h * 3 / 2
        if (nv21.size != size) nv21 = ByteArray(size)
        val whole = ByteBuffer.wrap(nv21)
        copy(img.planes[0], at(whole, 0), w, 1, w, h)
        // NV21 は V が先で、V と U が交互に並ぶ
        copy(img.planes[2], at(whole, w * h), w, 2, w / 2, h / 2)
        copy(img.planes[1], at(whole, w * h + 1), w, 2, w / 2, h / 2)
        out.reset()
        YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), quality, out)
        return out.toByteArray()
    }

    private fun at(buffer: ByteBuffer, offset: Int): ByteBuffer = buffer.duplicate().apply { position(offset) }.slice()

    private fun copy(src: ImageProxy.PlaneProxy, dst: ByteBuffer, dstRowStride: Int, dstPixelStride: Int, w: Int, h: Int) {
        copier.copy(src.buffer, src.rowStride, src.pixelStride, dst, dstRowStride, dstPixelStride, w, h)
    }
}
