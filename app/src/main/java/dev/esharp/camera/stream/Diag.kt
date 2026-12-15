package dev.esharp.camera.stream

import android.util.Log
import dev.esharp.camera.BuildConfig

/**
 * ログ（logcat のタグは esharp）。i と w はどのビルドでも出すので、毎フレームではなく、状態が変わったときや
 * 1 分ごとのまとめだけに使う。d は開発用ビルドだけで、無効なときは文字列も作らない。
 */
object Diag {
    const val TAG = "esharp"

    inline fun d(message: () -> String) {
        if (BuildConfig.DEV_OPTIONS) Log.d(TAG, message())
    }

    fun i(message: String) {
        Log.i(TAG, message)
    }

    fun w(message: String, error: Throwable? = null) {
        Log.w(TAG, message, error)
    }
}
