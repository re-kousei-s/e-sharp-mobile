package dev.esharp.camera.stream

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors

/** カメラ（CameraX）。画面には結び付けず、解析用の画像だけを受け取るので、画面ロック中も映像が来る。 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraSource(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val onFrame: (ImageProxy) -> Unit,
) {
    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var generation = 0

    /** メインスレッドから呼ぶ。結果もメインスレッドで返る。 */
    fun bind(width: Int, height: Int, deviceId: String?, zoom: Float?, done: (error: String?) -> Unit) {
        val requested = ++generation
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (requested != generation) return@addListener // 待っている間に、止めるか別の指示が来た
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                val camera: Camera = try {
                    p.bindToLifecycle(owner, selectorFor(deviceId), analysis(width, height, deviceId))
                } catch (e: Exception) {
                    if (deviceId == null) throw e
                    p.unbindAll() // 指定のカメラがない：背面カメラで開き直す
                    p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis(width, height, null))
                }
                val minZoom = camera.cameraInfo.zoomState.value?.minZoomRatio ?: 1f
                camera.cameraControl.setZoomRatio(zoom ?: minZoom)
                done(null)
            } catch (e: Exception) {
                done(e.message ?: e.toString())
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun unbind() {
        generation++
        provider?.unbindAll()
    }

    fun release() {
        unbind()
        executor.shutdown()
    }

    /** 撮る fps も 15 までにする（30fps のままだと電池と熱を食う）。 */
    private fun fpsRange(deviceId: String?): Range<Int>? = runCatching {
        val manager = context.getSystemService(CameraManager::class.java)
        val id = deviceId ?: CameraCaps.defaultBackId(context) ?: return null
        manager.getCameraCharacteristics(id)
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper <= StreamPolicy.MAX_FPS }
            ?.maxWithOrNull(compareBy<Range<Int>>({ it.upper }, { it.lower }))
    }.getOrNull()

    private fun analysis(w: Int, h: Int, deviceId: String?): ImageAnalysis {
        val ratio = if (w * 9 == h * 16) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3
        val builder = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy(ratio, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        fpsRange(deviceId)?.let {
            Camera2Interop.Extender(builder).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it)
        }
        return builder.build().also { it.setAnalyzer(executor, onFrame) }
    }

    private fun selectorFor(id: String?): CameraSelector {
        if (id == null) return CameraSelector.DEFAULT_BACK_CAMERA
        return CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == id } }
            .build()
    }
}
