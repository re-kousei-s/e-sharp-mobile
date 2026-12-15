package dev.esharp.camera.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.esharp.camera.ScreenLock

/**
 * 初めて開いたときの設定。出入口に置いたまま画面を消して長時間送るのに要る権限と端末の設定を、上から順に済ませてもらう。
 * カメラだけは必須。ほかは後回しにでき、状況の画面の警告や「初期設定を開く」からいつでも戻れる。
 */
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(readReadiness(context)) }
    // 一度断られた権限は、もうダイアログが出ないことがあるので、2 回目からはアプリの設定を開く
    var askedCamera by rememberSaveable { mutableStateOf(false) }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }

    // 設定の画面から戻ってきたときに読み直す
    LifecycleResumeEffect(Unit) {
        state = readReadiness(context)
        onPauseOrDispose {}
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        state = readReadiness(context)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 16.dp),
    ) {
        ScreenTitle("初期設定")
        Text(
            "出入口に置いたまま、画面を消して長い時間映像を送り続けるための設定です。上から順に済ませてください。",
            fontSize = 13.sp,
            color = Colors.SubText,
        )

        SetupItem(
            title = "カメラ（必須）",
            description = "映像を撮るために使います。",
            done = state.camera,
            action = if (askedCamera) "設定を開く" else "許可する",
        ) {
            if (askedCamera) {
                openAppSettings(context)
            } else {
                askedCamera = true
                request.launch(Manifest.permission.CAMERA)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            SetupItem(
                title = "通知",
                description = "送信中であることを通知に出し、通知から送信を止められるようにします。",
                done = state.notifications,
                action = if (askedNotifications) "設定を開く" else "許可する",
            ) {
                if (askedNotifications) {
                    openAppSettings(context)
                } else {
                    askedNotifications = true
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
        SetupItem(
            title = "電池の最適化を外す",
            description = "画面を消している間に、システムに送信を止められないようにします。",
            done = state.batteryExempt,
            action = "外す",
        ) { requestBatteryExemption(context) }
        SetupItem(
            title = "画面を自動で消す",
            description = "端末管理アプリとして有効にすると、黒い画面から 10 秒で画面を消し、勝手についてもまた消します。画面を消す以外の管理はしません。",
            done = state.screenLock,
            action = "有効にする",
        ) { context.startActivity(ScreenLock.enableIntent(context)) }
        SetupItem(
            title = "画面が勝手につかないように",
            description = screenWakeDescription(state.screenWake),
            done = state.screenWakeOk,
            action = "設定を開く",
        ) { openDisplaySettings(context) }

        SetupItem(
            title = "省電力モード（任意）",
            description = "端末の省電力モードをオンにします。「スーパー バッテリー セーバー」はアプリを止めることがあるので使わないでください。",
            done = state.powerSaveMode,
            action = "設定を開く",
        ) { openBatterySaverSettings(context) }

        Spacer(Modifier.padding(top = 4.dp))
        AppButton("はじめる", onDone, enabled = state.camera, modifier = Modifier.fillMaxWidth())
        Text(
            when {
                !state.camera -> "カメラを許可すると始められます。"
                !state.allDone -> "残りは、あとで状況の画面の「初期設定を開く」からも設定できます。"
                else -> "すべて済みました。"
            },
            fontSize = 12.sp,
            color = Colors.SubText,
        )
    }
}

private fun screenWakeDescription(wake: ScreenWake): String {
    val base = "「持ち上げてスマートフォンを確認」をオフにし、画面消灯を 1 分以下にします（どちらもディスプレイの設定にあります）。"
    // 読めない機種では、オフになっているかを確かめられない
    return if (wake.liftToWake == null) "$base「持ち上げて確認」はこのアプリから確かめられないので、設定で見てください。" else base
}

@Composable
private fun SetupItem(title: String, description: String, done: Boolean, action: String, onClick: () -> Unit) {
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    (if (done) "✓ " else "") + title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (done) Done else Colors.Text,
                )
                Text(description, fontSize = 12.sp, color = Colors.SubText)
            }
            Spacer(Modifier.width(12.dp))
            if (done) {
                Text("済み", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Done)
            } else {
                AppButton(action, onClick)
            }
        }
    }
}

private val Done = Color(0xFF3E9C62)
