package dev.esharp.camera.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.esharp.camera.data.CountLine

/** 狙い合わせの画面。開いている間だけ横画面にする（Figma の「カメラ編集」）。線は表示だけ。送信前はなめらかな生の映像を出す。 */
@Composable
fun LandscapeCamera(
    sending: Boolean,
    thumbnail: ByteArray?,
    lines: List<CountLine>,
    name: String,
    onStart: () -> Unit,
    onDim: () -> Unit,
    onClose: () -> Unit,
) {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
    }
    BackHandler(onBack = onClose)

    Box(
        contentAlignment = Alignment.Center,
        // 下の画面を触れないようにする
        modifier = Modifier.fillMaxSize().background(Color.Black).clickable(interactionSource = null, indication = null) {},
    ) {
        if (sending) CameraPreview(thumbnail, lines, "カメラの画像を待っています…") else LiveCamera(lines)
        Text("📷 $name", color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.TopStart).padding(16.dp))
        if (sending) {
            AppButton("確定", onClose, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp))
            AppButton("黒い画面にする", onDim, color = Colors.Main, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp))
        } else {
            AppButton("戻る", onClose, color = Colors.Main, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp))
            AppButton("送信を開始", onStart, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp))
        }
    }
}
