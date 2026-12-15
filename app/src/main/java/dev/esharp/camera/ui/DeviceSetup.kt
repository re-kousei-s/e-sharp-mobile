package dev.esharp.camera.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.core.content.ContextCompat
import dev.esharp.camera.ScreenLock

/*
 * 運用に要る端末の権限と設定。初期設定の画面と、状況の画面の警告の両方で使う。
 */

/** 送信に要る実行時の権限（カメラと、Android 13 からは通知）。 */
internal fun runtimePermissions(): List<String> = buildList {
    add(Manifest.permission.CAMERA)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}

internal fun isGranted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** 初期設定の各項目が済んでいるか。 */
internal data class DeviceReadiness(
    val camera: Boolean,
    /** Android 12 以前は許可が要らないので true。 */
    val notifications: Boolean,
    val batteryExempt: Boolean,
    val screenLock: Boolean,
    val screenWake: ScreenWake,
    /** 端末の省電力モード。任意なので allDone には含めない（効き目は未測定。電力の大半はカメラ）。 */
    val powerSaveMode: Boolean,
) {
    /** 画面の設定は、読める範囲で問題がなければ済みとする（「持ち上げて確認」が読めない機種では消灯時間だけ）。 */
    val screenWakeOk get() = screenWake.problem() == null

    val allDone get() = camera && notifications && batteryExempt && screenLock && screenWakeOk
}

internal fun readReadiness(context: Context) = DeviceReadiness(
    camera = isGranted(context, Manifest.permission.CAMERA),
    notifications = Build.VERSION.SDK_INT < 33 || isGranted(context, Manifest.permission.POST_NOTIFICATIONS),
    batteryExempt = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
    screenLock = ScreenLock.isEnabled(context),
    screenWake = readScreenWake(context),
    powerSaveMode = context.getSystemService(PowerManager::class.java).isPowerSaveMode,
)

/** 省電力モードの設定画面。アプリからは切り替えられない（システムの権限が要る）ので、人にオンにしてもらう。 */
internal fun openBatterySaverSettings(context: Context) {
    runCatching { context.startActivity(Intent(AndroidSettings.ACTION_BATTERY_SAVER_SETTINGS)) }
        .onFailure { context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS)) }
}

internal fun openAppSettings(context: Context) =
    context.startActivity(appSettingsIntent(context, AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS))

internal fun hasCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

internal fun appSettingsIntent(context: Context, action: String) = Intent(action, Uri.parse("package:${context.packageName}"))

/**
 * 画面が勝手につく・つきっぱなしになる端末の設定。点いている間は電池を大きく使う（実測で黒い画面でも約 600mA）。
 * liftToWake は「持ち上げてスマートフォンを確認」。公開されていない設定なので、読めない機種では null。
 */
internal data class ScreenWake(val liftToWake: Boolean? = null, val screenOffTimeoutMs: Int? = null) {
    fun problem(): String? {
        val reasons = buildList {
            if (liftToWake == true) add("「持ち上げてスマートフォンを確認」がオンで、動くと画面がつきます")
            if (screenOffTimeoutMs != null && screenOffTimeoutMs > MAX_SCREEN_OFF_TIMEOUT_MS) {
                add("画面消灯が ${formatTimeout(screenOffTimeoutMs)}で、ついた画面がなかなか消えません")
            }
        }
        if (reasons.isEmpty()) return null
        return reasons.joinToString("。") + "。電池を節約するため、設定を見直してください"
    }

    internal fun formatTimeout(ms: Int) = if (ms >= 60_000) "${ms / 60_000} 分" else "${ms / 1000} 秒"

    companion object {
        const val MAX_SCREEN_OFF_TIMEOUT_MS = 60_000
    }
}

internal fun readScreenWake(context: Context): ScreenWake {
    val resolver = context.contentResolver
    return ScreenWake(
        liftToWake = runCatching { AndroidSettings.Secure.getInt(resolver, "wake_gesture_enabled") == 1 }.getOrNull(),
        screenOffTimeoutMs = runCatching { AndroidSettings.System.getInt(resolver, AndroidSettings.System.SCREEN_OFF_TIMEOUT) }.getOrNull(),
    )
}

// 「持ち上げてスマートフォンを確認」と「画面消灯」は、どちらもディスプレイの設定の中にある（Pixel）
internal fun openDisplaySettings(context: Context) {
    runCatching { context.startActivity(Intent(AndroidSettings.ACTION_DISPLAY_SETTINGS)) }
        .onFailure { context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS)) }
}

// 画面ロック中も送り続けるのがこのアプリの目的なので、除外を直接お願いする
@SuppressLint("BatteryLife")
internal fun requestBatteryExemption(context: Context) {
    context.startActivity(appSettingsIntent(context, AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS))
}
