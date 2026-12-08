package dev.esharp.camera.stream

import java.nio.ByteBuffer

/**
 * YUV の 1 面を写す。行の幅（rowStride）と画素の間隔（pixelStride）の違いを吸収する。
 * ByteBuffer を 1 バイトずつ読み書きすると CPU を食うので、行ごとに配列へまとめて読み書きする。
 */
class PlaneCopier {
    private var source = ByteArray(0)
    private var target = ByteArray(0)

    fun copy(
        from: ByteBuffer, fromRowStride: Int, fromPixelStride: Int,
        to: ByteBuffer, toRowStride: Int, toPixelStride: Int,
        width: Int, height: Int,
    ) {
        val fromLength = (width - 1) * fromPixelStride + 1
        val toLength = (width - 1) * toPixelStride + 1
        if (source.size < fromLength) source = ByteArray(fromLength)
        if (target.size < toLength) target = ByteArray(toLength)
        val input = from.duplicate()
        val output = to.duplicate()
        for (row in 0 until height) {
            input.position(row * fromRowStride)
            input.get(source, 0, fromLength)
            output.position(row * toRowStride)
            if (toPixelStride == 1 && fromPixelStride == 1) {
                output.put(source, 0, fromLength)
                continue
            }
            if (toPixelStride > 1) {
                // U と V が交互に並ぶ面は、もう一方の値を残す
                output.get(target, 0, toLength)
                output.position(row * toRowStride)
            }
            for (col in 0 until width) target[col * toPixelStride] = source[col * fromPixelStride]
            output.put(target, 0, toLength)
        }
    }
}
