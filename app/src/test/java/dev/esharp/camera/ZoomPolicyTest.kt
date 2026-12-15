package dev.esharp.camera

import dev.esharp.camera.stream.StreamPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomPolicyTest {
    @Test
    fun defaultsToOne() = assertEquals(1f, StreamPolicy.zoom(null, 0.67f, 8f))

    @Test
    fun neverGoesBelowOne() = assertEquals(1f, StreamPolicy.zoom(0.67f, 0.67f, 8f))

    @Test
    fun keepsLargerZoom() = assertEquals(2.5f, StreamPolicy.zoom(2.5f, 0.67f, 8f))

    @Test
    fun clampsToDeviceMax() = assertEquals(8f, StreamPolicy.zoom(20f, 0.67f, 8f))

    @Test
    fun deviceWithoutZoomStaysAtItsOnlyValue() = assertEquals(1f, StreamPolicy.zoom(1.5f, 1f, 1f))
}
