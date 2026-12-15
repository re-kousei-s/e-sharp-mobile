package dev.esharp.camera.stream

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 送信中の電池とフレームの記録。1 分ごとに CSV へ 1 行書き、logcat にもまとめを 1 行出す。どのビルドでも動く。
 * CSV は Android/data/dev.esharp.camera/files/power/ にでき、USB をつなぎ直して adb pull で取り出せる。
 * USB で給電している間の電池の値は、減り方の見積もりには使えない（充電中として扱う）。
 */
class PowerLog(private val context: Context, private val stats: FrameStats) {
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private val estimator = BatteryEstimator()
    private var writer: Writer? = null
    private var startedAt = 0L
    private var lastAt = 0L

    fun start() {
        executor.scheduleWithFixedDelay({ safely { sample(final = false) } }, 0, INTERVAL_MS, TimeUnit.MILLISECONDS)
    }

    /** 最後に 1 行書いて閉じる。 */
    fun stop() {
        executor.execute {
            safely { sample(final = true) }
            runCatching { writer?.close() }
            writer = null
        }
        executor.shutdown()
    }

    private fun safely(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Diag.w("電池の記録に失敗しました", e) // 次の回は続ける
        }
    }

    private fun sample(final: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (startedAt == 0L) startedAt = now
        val seconds = if (lastAt == 0L) 0.0 else (now - lastAt) / 1000.0
        lastAt = now

        val battery = readBattery(now) ?: return
        val frames = stats.take()
        val estimate = estimator.add(battery)
        if (!final) {
            StreamState.status.update { it.copy(battery = BatteryStatus(battery.levelPct, battery.plugged, estimate)) }
        }
        val status = StreamState.status.value
        val screenOn = context.getSystemService(PowerManager::class.java).isInteractive
        val kbps = if (seconds > 0) frames.sentBytes * 8 / seconds / 1000 else 0.0

        val row = listOf(
            TIME.format(Date()),
            fmt((now - startedAt) / 60_000.0, 1),
            fmt(battery.levelPct, 0),
            battery.chargeUah?.toString().orEmpty(),
            battery.currentUa?.toString().orEmpty(),
            battery.voltageMv.toString(),
            fmt(battery.temperatureC, 1),
            flag(battery.plugged),
            flag(screenOn),
            flag(status.connected),
            flag(status.recognize),
            fmt(status.sendFps, 1),
            "${status.width}x${status.height}",
            fmt(kbps, 0),
            frames.captured.toString(),
            frames.sent.toString(),
            frames.skipped.toString(),
            frames.encoderDropped.toString(),
            frames.sendDropped.toString(),
            fmt(frames.encodeMs, 2),
            fmt(frames.thumbnailMs, 2),
            estimate?.let { fmt(it.pctPerHour, 2) }.orEmpty(),
            estimate?.hoursLeft?.let { fmt(it, 1) }.orEmpty(),
            estimate?.averageMa?.let { fmt(it, 0) }.orEmpty(),
        )
        write(row.joinToString(","))

        Diag.i(
            buildString {
                append("power battery=").append(fmt(battery.levelPct, 0)).append('%')
                if (battery.plugged) append(" plugged")
                estimate?.let {
                    append(" rate=").append(fmt(it.pctPerHour, 2)).append("%/h")
                    it.hoursLeft?.let { h -> append(" left=").append(fmt(h, 1)).append('h') }
                    it.averageMa?.let { ma -> append(" avg=").append(fmt(ma, 0)).append("mA") }
                }
                append(" temp=").append(fmt(battery.temperatureC, 1)).append('C')
                append(" screen=").append(if (screenOn) "on" else "off")
                append(" | frames captured=").append(frames.captured)
                append(" sent=").append(frames.sent)
                append(" skipped=").append(frames.skipped)
                append(" encDrop=").append(frames.encoderDropped)
                append(" sendDrop=").append(frames.sendDropped)
                append(" encodeMs=").append(fmt(frames.encodeMs, 2))
                append(" thumbMs=").append(fmt(frames.thumbnailMs, 2))
                append(" kbps=").append(fmt(kbps, 0))
            },
        )
    }

    private fun write(line: String) {
        val w = writer ?: openWriter().also { writer = it }
        w.write(line)
        w.write("\n")
        w.flush()
    }

    private fun openWriter(): Writer {
        val dir = (context.getExternalFilesDir(DIR) ?: File(context.filesDir, DIR)).apply { mkdirs() }
        // 古い記録は 20 個まで残す
        dir.listFiles { f -> f.name.endsWith(".csv") }?.sortedBy { it.name }?.dropLast(KEEP_FILES - 1)?.forEach { it.delete() }
        val file = File(dir, "power-${FILE_TIME.format(Date())}.csv")
        Diag.i("電池の記録: ${file.absolutePath}")
        return file.bufferedWriter().apply { write(HEADER + "\n") }
    }

    private fun readBattery(atMs: Long): BatterySample? {
        // 電池の状態はシステムの sticky broadcast。受け取り手を登録しないので、解除も要らない
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        val manager = context.getSystemService(BatteryManager::class.java)
        return BatterySample(
            atMs = atMs,
            levelPct = level * 100.0 / scale,
            chargeUah = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }?.toLong(),
            currentUa = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                .takeIf { it != Int.MIN_VALUE && it != 0 }?.toLong(),
            voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
            temperatureC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0,
            plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
        )
    }

    private companion object {
        const val INTERVAL_MS = 60_000L
        const val DIR = "power"
        const val KEEP_FILES = 20
        const val HEADER = "time,elapsed_min,battery_pct,charge_uah,current_ua,voltage_mv,temp_c,plugged,screen_on," +
            "connected,recognize,send_fps,size,kbps,captured,sent,skipped,encoder_drop,send_drop,encode_ms,thumbnail_ms," +
            "est_pct_per_h,est_hours_left,est_avg_ma"
        val TIME = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val FILE_TIME = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

        fun fmt(value: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", value)
        fun flag(value: Boolean) = if (value) "1" else "0"
    }
}
