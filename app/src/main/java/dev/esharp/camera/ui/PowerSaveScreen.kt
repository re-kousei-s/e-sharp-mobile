package dev.esharp.camera.ui

import android.app.KeyguardManager
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.esharp.camera.ScreenLock
import dev.esharp.camera.stream.Problem
import dev.esharp.camera.stream.StreamState
import kotlinx.coroutines.delay

/**
 * 運用中の黒い画面（有機 EL はほぼ電力を使わない）。プレビューは作らず、今の状態だけを出す。送信は続く。
 * 画面の自動消灯は止めないので、電源ボタンや時間切れで端末がロックされても構わない。
 *
 * 端末管理アプリが有効なら、この画面が見えてから 10 秒で画面を消す。持ち上げ・タップ・電源ボタンで画面が
 * ついたときも、ロック画面の上にこの画面を出し、ダブルタップがなければ 10 秒でまた消す。
 * つまり、起きたままにできるのはダブルタップだけ。戻るときに画面ロック（PIN など）があれば解除を求める。
 */
@Composable
fun PowerSaveScreen(onWake: () -> Unit) {
    val status by StreamState.status.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    // 横向きに固定する。文字が正しく読める向きが、映像の上下と同じになるので、設置の向きが分かる
    DisposableEffect(activity) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
    }
    val window = activity?.window
    DisposableEffect(window) {
        if (window == null) return@DisposableEffect onDispose {}
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val context = LocalContext.current
    val canLock = remember { ScreenLock.isEnabled(context) }
    // ロック画面の上にも出す（この画面の間だけ。戻ったら、ロックの解除が要る）
    DisposableEffect(activity) {
        showWhenLocked(activity, true)
        onDispose { showWhenLocked(activity, false) }
    }
    // 見えている間（画面がついている間）だけ数える。消えると止まり、またつくと 0 から数え直す
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, canLock) {
        if (!canLock) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(ScreenLock.DELAY_MS)
            ScreenLock.lock(context)
        }
    }

    // 誤って触っても戻らないように、戻るのはダブルタップだけ（戻る操作も無視する）
    BackHandler {}
    val wake by rememberUpdatedState {
        // 画面ロックがあれば、解除を求めてから戻る
        activity?.let { context.getSystemService(KeyguardManager::class.java).requestDismissKeyguard(it, null) }
        onWake()
    }

    val message = when {
        !status.running -> "送信を停止しています"
        status.problem == Problem.NOT_REGISTERED || status.problem == Problem.REPLACED -> "切断されました"
        !status.connected -> "サーバーに接続しています…"
        status.recognize -> "認識中です"
        else -> "観測の開始を待っています"
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures(onDoubleTap = { wake() }) },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(message, color = Color(0xFFBBBBBB), fontSize = 24.sp)
            Text(
                if (canLock) "まもなく画面が消えます　ダブルタップで戻る" else "ダブルタップで戻る",
                color = Color(0xFF666666),
                fontSize = 13.sp,
            )
        }
    }
}

@Suppress("DEPRECATION")
private fun showWhenLocked(activity: android.app.Activity?, show: Boolean) {
    if (activity == null) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        activity.setShowWhenLocked(show)
    } else if (show) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
    } else {
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
    }
}
