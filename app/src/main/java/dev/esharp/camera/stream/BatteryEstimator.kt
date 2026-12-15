package dev.esharp.camera.stream

/** 電池の 1 回の読み取り。 */
data class BatterySample(
    /** SystemClock.elapsedRealtime()（ミリ秒）。 */
    val atMs: Long,
    val levelPct: Double,
    /** 残りの容量（µAh）。読めない機種では null。 */
    val chargeUah: Long?,
    /** 瞬間の電流（µA）。符号の向きは機種による。読めない機種では null。 */
    val currentUa: Long?,
    val voltageMv: Int,
    val temperatureC: Double,
    val plugged: Boolean,
)

/** 減り方の見積もり。 */
data class BatteryEstimate(
    val pctPerHour: Double,
    /** このペースで 0% になるまで。減っていなければ null。 */
    val hoursLeft: Double?,
    /** 平均の消費電流（mA）。容量が読めない機種では null。 */
    val averageMa: Double?,
    /** 見積もりに使った時間。 */
    val spanMs: Long,
)

/** 画面に出す電池の状態。 */
data class BatteryStatus(val levelPct: Double, val charging: Boolean, val estimate: BatteryEstimate?)

/**
 * 送信を始めてから（または充電をやめてから）の平均の減り方で、残り時間を見積もる。
 * % は 1 刻みでしか変わらないので、読めるなら容量（µAh）の差を使う。
 */
class BatteryEstimator(private val minSpanMs: Long = 10 * 60_000L) {
    private var first: BatterySample? = null

    fun add(sample: BatterySample): BatteryEstimate? {
        val start = first
        if (sample.plugged || start == null || start.plugged) {
            first = sample // 充電中は数えない。外したところから数え直す
            return null
        }
        val spanMs = sample.atMs - start.atMs
        if (spanMs < minSpanMs) return null
        val hours = spanMs / 3_600_000.0

        val startCharge = start.chargeUah
        val endCharge = sample.chargeUah
        val pctPerHour: Double
        val averageMa: Double?
        if (startCharge != null && endCharge != null && start.levelPct > 0) {
            val usedUah = (startCharge - endCharge).toDouble()
            val fullUah = startCharge * 100.0 / start.levelPct
            pctPerHour = usedUah / fullUah * 100 / hours
            averageMa = usedUah / 1000.0 / hours
        } else {
            pctPerHour = (start.levelPct - sample.levelPct) / hours
            averageMa = null
        }
        return BatteryEstimate(
            pctPerHour = pctPerHour,
            hoursLeft = if (pctPerHour > 0) sample.levelPct / pctPerHour else null,
            averageMa = averageMa,
            spanMs = spanMs,
        )
    }
}
