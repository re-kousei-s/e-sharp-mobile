package dev.esharp.camera.ui

import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.esharp.camera.ScreenLock
import dev.esharp.camera.data.DeviceStatus
import dev.esharp.camera.data.SelectedDevice
import dev.esharp.camera.data.ServerApi
import dev.esharp.camera.data.ServerConfig
import dev.esharp.camera.stream.BatteryStatus
import dev.esharp.camera.stream.Problem
import dev.esharp.camera.stream.StreamService
import dev.esharp.camera.stream.StreamState
import dev.esharp.camera.stream.StreamStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/** 運用の画面。送信はサービスが行うので、画面を閉じても画面ロックしても続く。 */
@Composable
fun StatusScreen(
    server: ServerConfig,
    device: SelectedDevice,
    powerSave: Boolean,
    onPowerSave: () -> Unit,
    onChangeDevice: () -> Unit,
    onOpenSetup: () -> Unit,
) {
    val context = LocalContext.current
    val api = remember(server) { ServerApi(server) }
    val status by StreamState.status.collectAsStateWithLifecycle()
    val thumbnail by StreamState.thumbnail.collectAsStateWithLifecycle()

    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    var info by remember { mutableStateOf<DeviceStatus?>(null) }
    var missing by remember { mutableStateOf(false) }
    var previewOn by rememberSaveable { mutableStateOf(true) }
    var cameraAllowed by remember { mutableStateOf(hasCamera(context)) }
    var batteryExempt by remember { mutableStateOf(true) }
    var screenWakes by remember { mutableStateOf(ScreenWake()) }
    var canLock by remember { mutableStateOf(true) }
    var blackedForObserving by rememberSaveable { mutableStateOf(false) }
    var confirmChange by remember { mutableStateOf(false) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        cameraAllowed = hasCamera(context)
        if (cameraAllowed) cameraOpen = true
    }

    LaunchedEffect(device.id) {
        val ungranted = runtimePermissions().filterNot { isGranted(context, it) }
        if (ungranted.isNotEmpty()) {
            permissions.launch(ungranted.toTypedArray())
        } else if (!StreamState.status.value.running) {
            // 送り始める前に、まず向きを合わせてもらう
            cameraOpen = true
        }
    }

    // 画面が見えている間だけ、プレビューを作らせる
    LifecycleResumeEffect(previewOn, powerSave) {
        StreamState.previewWanted.value = previewOn && !powerSave
        cameraAllowed = hasCamera(context)
        batteryExempt = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        screenWakes = readScreenWake(context)
        canLock = ScreenLock.isEnabled(context)
        onPauseOrDispose { StreamState.previewWanted.value = false }
    }

    // IN/OUT とフロアの概算は 2 秒ごとに読む
    // 画面を消している間や黒い画面の間は、通信しない
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(api, device.id, powerSave, lifecycle) {
        if (powerSave) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    val latest = api.deviceStatus(device.id)
                    missing = latest == null
                    if (latest != null) info = latest
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 接続の状態は WebSocket 側で表示する
                }
                delay(2000)
            }
        }
    }

    // 送信中に 30 秒触らなければ、黒い画面にする
    var touches by remember { mutableIntStateOf(0) }
    // 横画面の確認は、観測前は向きの調整に使うので閉じない
    val idleCanDim = status.running && status.connected && (!cameraOpen || status.recognize) && !confirmChange && !powerSave
    LaunchedEffect(touches, idleCanDim) {
        if (idleCanDim) {
            delay(30_000)
            cameraOpen = false
            onPowerSave()
        }
    }

    // 観測が始まったら黒い画面にする（タップで戻った後は、30 秒触らなければまた黒くなる）
    LaunchedEffect(status.connected, status.recognize, cameraOpen, confirmChange) {
        if (!status.recognize) {
            blackedForObserving = false
        } else if (status.connected && !blackedForObserving && !cameraOpen && !confirmChange) {
            blackedForObserving = true
            onPowerSave()
        }
    }

    val lines = status.lines ?: info?.lines.orEmpty()
    val placeholder = when {
        !previewOn -> "プレビューを一時停止中"
        !cameraAllowed -> "カメラの許可がありません"
        !status.running -> "送信を停止しています"
        else -> "カメラの画像を待っています…"
    }

    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // 触ったことを数えるだけで、操作は下の部品にそのまま渡す
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) touches++
                }
            }
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 16.dp),
        ) {
            EventCard(device.eventName)
            Column {
                SectionTitle(info?.floorName?.ifEmpty { null } ?: device.floorName)
                Text("${info?.name?.ifEmpty { null } ?: device.name}（${device.id}）", fontSize = 13.sp, color = Colors.SubText)
            }
            ConnectionRow(status)
            if (status.running) status.battery?.let { Text(batteryText(it), fontSize = 13.sp, color = Colors.SubText) }

            when {
                missing || status.problem == Problem.NOT_REGISTERED ->
                    Notice("この端末はサーバーに登録されていません。管理画面を確認して、端末を選び直してください", "選び直す", onChangeDevice)

                status.problem == Problem.REPLACED ->
                    Notice("同じ端末に別のスマホが接続したため、送信を止めました", "このスマホで再接続") { StreamService.start(context) }

                status.problem == Problem.CAMERA || status.problem == Problem.ENCODER ->
                    Notice("カメラの映像を処理できません：${status.detail}", "やり直す") { StreamService.start(context) }
            }
            if (!cameraAllowed) {
                Notice("映像を送るには、カメラの許可が必要です", "設定を開く") {
                    openAppSettings(context)
                }
            }
            if (!batteryExempt) {
                Notice("画面ロック中も止まらないように、電池の最適化を外してください", "外す") { requestBatteryExemption(context) }
            }
            if (!canLock) {
                Notice("黒い画面から自動で画面を消すには、このアプリを端末管理アプリとして有効にしてください", "有効にする") {
                    context.startActivity(ScreenLock.enableIntent(context))
                }
            }
            screenWakes.problem()?.let { problem ->
                Notice(problem, "ディスプレイの設定を開く") { openDisplaySettings(context) }
            }

            if (status.running) {
                AppButton("黒い画面にする（省電力）", onPowerSave, color = Colors.Main, modifier = Modifier.fillMaxWidth())
            }

            AppButton(
                "カメラを横画面で確認",
                onClick = {
                    previewOn = true
                    cameraOpen = true
                },
                enabled = cameraAllowed,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) { SectionTitle("現在のプレビュー") }
                TextButton(onClick = { previewOn = !previewOn }) { Text(if (previewOn) "一時停止" else "再開") }
            }
            AppCard {
                CameraPreview(
                    jpeg = if (previewOn) thumbnail else null,
                    lines = lines,
                    placeholder = placeholder,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }

            AppCard {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                    Count("IN", info?.inCount?.toString() ?: "–", Modifier.weight(1f))
                    Count("OUT", info?.outCount?.toString() ?: "–", Modifier.weight(1f))
                    Count("このフロア", info?.floorCount?.let { "約${it}人" } ?: "–", Modifier.weight(1f))
                }
            }

            Text(
                "観測の開始・終了と、出入りラインの設定は管理画面で行います。いちばん電池が持つのは、送信を開始してから電源ボタンで画面を消すことです。",
                fontSize = 12.sp,
                color = Colors.SubText,
            )

            TextButton(onClick = onOpenSetup) {
                Text("初期設定を開く（権限・電池・画面の設定）", fontSize = 13.sp)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (status.running) {
                    AppButton("送信を停止", { StreamService.stop(context) }, color = Colors.Danger, modifier = Modifier.weight(1f))
                } else {
                    AppButton("送信を開始", { StreamService.start(context) }, enabled = cameraAllowed, modifier = Modifier.weight(1f))
                }
                AppButton("端末変更", { confirmChange = true }, modifier = Modifier.weight(1f))
            }
        }

        if (cameraOpen) {
            LandscapeCamera(
                sending = status.running,
                thumbnail = thumbnail,
                lines = lines,
                name = info?.name?.ifEmpty { null } ?: device.name,
                onStart = {
                    // 先に生の映像を閉じて、カメラをサービスに渡す
                    cameraOpen = false
                    StreamService.start(context)
                },
                onDim = {
                    // 縦画面に戻してから暗くする
                    cameraOpen = false
                    onPowerSave()
                },
                onClose = { cameraOpen = false },
            )
        }
    }

    if (confirmChange) {
        ConfirmDialog(
            title = "端末を変更しますか？",
            warning = "このスマホからの映像の送信が止まります",
            confirmText = "端末を変更",
            onConfirm = {
                confirmChange = false
                onChangeDevice()
            },
            onDismiss = { confirmChange = false },
        )
    }
}

@Composable
private fun ConnectionRow(status: StreamStatus) {
    val label = when {
        !status.running -> "停止中"
        status.problem == Problem.NOT_REGISTERED || status.problem == Problem.REPLACED -> "切断されました"
        !status.connected -> "サーバーに接続しています…"
        status.sendFps > 0 -> {
            val mode = if (status.recognize) "混雑観測中" else "プレビュー配信中"
            "$mode　${status.sendFps.toInt()}fps　${status.width}×${status.height}　${status.kbps}kbps"
        }
        else -> "接続済み（待機中）"
    }
    val color = when {
        status.connected -> Color(0xFF3E9C62)
        status.running -> Color(0xFFD9963A)
        else -> Color(0xFF9AA0A6)
    }
    Text("● $label", fontSize = 14.sp, color = color, fontWeight = FontWeight.Medium)
}

/** 例：「電池 82%　−6.1%/時　このペースで残り約 13.4 時間」 */
private fun batteryText(b: BatteryStatus): String {
    val head = "電池 ${b.levelPct.roundToInt()}%"
    val e = b.estimate
    return when {
        b.charging -> "$head（充電中は減り方を測りません）"
        e == null -> "$head（減り方は 10 分ほどで出ます）"
        e.hoursLeft == null -> "$head　減っていません"
        else -> "$head　−${"%.1f".format(Locale.US, e.pctPerHour)}%/時　このペースで残り約 ${"%.1f".format(Locale.US, e.hoursLeft)} 時間"
    }
}

@Composable
private fun Notice(text: String, action: String, onClick: () -> Unit) {
    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("⚠ $text", fontSize = 14.sp, color = Colors.Danger)
            AppButton(action, onClick, modifier = Modifier.align(Alignment.End))
        }
    }
}

@Composable
private fun Count(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 12.sp, color = Colors.SubText)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Colors.Main)
    }
}
