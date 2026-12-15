package dev.esharp.camera

import dev.esharp.camera.stream.BatteryEstimator
import dev.esharp.camera.stream.BatterySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryEstimatorTest {
    private val minute = 60_000L

    private fun sample(min: Long, pct: Double, uah: Long? = null, plugged: Boolean = false) =
        BatterySample(min * minute, pct, uah, null, 4000, 30.0, plugged)

    @Test
    fun waitsUntilEnoughTimeHasPassed() {
        val e = BatteryEstimator(minSpanMs = 10 * minute)
        assertNull(e.add(sample(0, 100.0)))
        assertNull(e.add(sample(9, 99.0)))
    }

    @Test
    fun usesChargeCounterWhenAvailable() {
        // 満充電 4,000,000µAh の端末で、1 時間に 400,000µAh 使った → 10%/時、平均 400mA、残り 9 時間
        val e = BatteryEstimator()
        e.add(sample(0, 100.0, 4_000_000))
        val estimate = e.add(sample(60, 90.0, 3_600_000))!!
        assertEquals(10.0, estimate.pctPerHour, 0.01)
        assertEquals(400.0, estimate.averageMa!!, 0.01)
        assertEquals(9.0, estimate.hoursLeft!!, 0.01)
    }

    @Test
    fun fallsBackToPercent() {
        val e = BatteryEstimator()
        e.add(sample(0, 80.0))
        val estimate = e.add(sample(120, 70.0))!!
        assertEquals(5.0, estimate.pctPerHour, 0.01)
        assertEquals(14.0, estimate.hoursLeft!!, 0.01)
        assertNull(estimate.averageMa)
    }

    @Test
    fun restartsAfterCharging() {
        val e = BatteryEstimator()
        e.add(sample(0, 100.0))
        assertNull(e.add(sample(30, 100.0, plugged = true)))
        assertNull(e.add(sample(40, 100.0))) // 外した時点から数え直す
        assertEquals(6.0, e.add(sample(100, 94.0))!!.pctPerHour, 0.01)
    }

    @Test
    fun noRemainingTimeWhenNotDraining() {
        val e = BatteryEstimator()
        e.add(sample(0, 50.0))
        assertNull(e.add(sample(30, 50.0))!!.hoursLeft)
    }
}
