package dev.esharp.camera.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.esharp.camera.data.CountLine

/**
 * 送信を始める前の、設置用の映像。カメラの映像をそのまま画面に出すのでなめらか（符号化も通信もしない）。
 * 送信中はサービスがカメラを使うので、ここは使わない。
 */
@Composable
fun LiveCamera(lines: List<CountLine>) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }

    DisposableEffect(owner) {
        // 送る映像の初期設定と同じ 4:3 にして、写る範囲と線の位置をそろえる
        val preview = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build(),
            )
            .build()
        val future = ProcessCameraProvider.getInstance(context)
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            runCatching {
                preview.surfaceProvider = view.surfaceProvider
                val camera = future.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                camera.cameraInfo.zoomState.value?.let { camera.cameraControl.setZoomRatio(it.minZoomRatio) }
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            if (future.isDone) runCatching { future.get().unbind(preview) }
        }
    }

    Box(Modifier.aspectRatio(4f / 3f)) {
        AndroidView({ view }, Modifier.fillMaxSize())
        CountLines(lines)
    }
}
