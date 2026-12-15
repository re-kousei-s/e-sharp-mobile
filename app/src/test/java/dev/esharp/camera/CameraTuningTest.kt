package dev.esharp.camera

import dev.esharp.camera.stream.CameraTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraTuningTest {
    @Test
    fun prefersFirstAvailable() = assertEquals(0, CameraTuning.pick(intArrayOf(0, 1, 2), 0, 1))

    @Test
    fun fallsBackToSecondChoice() = assertEquals(1, CameraTuning.pick(intArrayOf(1, 2), 0, 1))

    @Test
    fun nothingWhenUnsupported() = assertNull(CameraTuning.pick(intArrayOf(2, 3), 0, 1))

    @Test
    fun nothingWhenUnknown() = assertNull(CameraTuning.pick(null, 0))
}
