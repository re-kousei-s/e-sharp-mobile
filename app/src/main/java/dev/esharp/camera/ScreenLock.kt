package dev.esharp.camera

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** 端末管理アプリとしての受け口。画面を消す（lockNow）ためだけに使う。 */
class ScreenLockAdmin : DeviceAdminReceiver()

/**
 * アプリから画面を消す。普通のアプリには画面を消す権限がないので、端末管理アプリとして一度有効にしてもらう。
 * 有効の間はそのままアンインストールできない（設定 → セキュリティ → 端末管理アプリ で無効にしてから）。
 */
object ScreenLock {
    /** 黒い画面になってから、または勝手についてから、画面を消すまで。 */
    const val DELAY_MS = 10_000L

    private fun admin(context: Context) = ComponentName(context, ScreenLockAdmin::class.java)

    fun isEnabled(context: Context): Boolean =
        context.getSystemService(DevicePolicyManager::class.java).isAdminActive(admin(context))

    /** 有効にする画面を開く Intent。 */
    fun enableIntent(context: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(context))
        .putExtra(
            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "映像を送っている間、黒い画面から自動で画面を消すために使います（電池の節約）。画面を消す以外の管理はしません。",
        )

    /** 有効なら画面を消す（電源ボタンを押したのと同じ）。無効なら何もしない。 */
    fun lock(context: Context): Boolean {
        if (!isEnabled(context)) return false
        context.getSystemService(DevicePolicyManager::class.java).lockNow()
        return true
    }
}
