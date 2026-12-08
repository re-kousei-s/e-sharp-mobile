package dev.esharp.camera

import dev.esharp.camera.stream.PlaneCopier
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.nio.ByteBuffer

class PlaneCopierTest {
    private val copier = PlaneCopier()

    @Test
    fun dropsRowPadding() {
        val from = ByteBuffer.wrap(byteArrayOf(1, 2, 0, 0, 3, 4))
        val to = ByteBuffer.allocate(4)
        copier.copy(from, 4, 1, to, 2, 1, 2, 2)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), to.array())
    }

    @Test
    fun interleavesTwoPlanesWithoutOverwritingEachOther() {
        // U と V が別々の面 → 出力は UVUV の 1 つのメモリ
        val u = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4))
        val v = ByteBuffer.wrap(byteArrayOf(5, 6, 7, 8))
        val memory = ByteBuffer.allocate(8)
        val uOut = memory.duplicate().apply { limit(7) }.slice()
        val vOut = memory.duplicate().apply { position(1) }.slice()
        copier.copy(u, 2, 1, uOut, 4, 2, 2, 2)
        copier.copy(v, 2, 1, vOut, 4, 2, 2, 2)
        assertArrayEquals(byteArrayOf(1, 5, 2, 6, 3, 7, 4, 8), memory.array())
    }

    @Test
    fun readsInterleavedSource() {
        val from = ByteBuffer.wrap(byteArrayOf(1, 9, 2, 9, 3, 9, 4))
        val to = ByteBuffer.allocate(4)
        copier.copy(from, 4, 2, to, 2, 1, 2, 2)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), to.array())
    }
}
