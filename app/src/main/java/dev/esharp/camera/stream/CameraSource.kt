package dev.esharp.camera.stream

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors

/**
 * カメラ（CameraX）。画面には結び付けないので、画面ロック中も映像が来る。
 * 送る映像は、符号化の Surface に直接書かせる（encoder）。解析用の画像（onFrame）は、プレビューの画像や
 * JPEG の送信、直接書けない古い端末のときだけ受け取る（analyze）。
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraSource(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val onFrame: (ImageProxy) -> Unit,
) {
    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var generation = 0

    /** カメラが書く先（符号化の入力）。open はカメラが決めた大きさで呼ばれ、closed は使い終わったときに呼ばれる。 */
    interface SurfaceTarget {
        fun open(width: Int, height: Int): Surface
        fun closed(surface: Surface)
    }

    /** メインスレッドから呼ぶ。結果もメインスレッドで返る。 */
    fun bind(
        width: Int,
        height: Int,
        deviceId: String?,
        zoom: Float?,
        analyze: Boolean,
        encoder: SurfaceTarget?,
        done: (error: String?) -> Unit,
    ) {
        val requested = ++generation
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (requested != generation) return@addListener // 待っている間に、止めるか別の指示が来た
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                fun useCases(id: String?): Array<UseCase> = listOfNotNull(
                    if (analyze) analysis(width, height, id) else null,
                    encoder?.let { preview(width, height, id, it) },
                ).toTypedArray()
                val camera: Camera = try {
                    p.bindToLifecycle(owner, selectorFor(deviceId), *useCases(deviceId))
                } catch (e: Exception) {
                    if (deviceId == null) throw e
                    p.unbindAll() // 指定のカメラがない：背面カメラで開き直す
                    p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, *useCases(null))
                }
                val state = camera.cameraInfo.zoomState.value
                camera.cameraControl.setZoomRatio(StreamPolicy.zoom(zoom, state?.minZoomRatio ?: 1f, state?.maxZoomRatio ?: 1f))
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
    }.onFailure { Diag.w("撮影の fps を絞れません（機種の既定のまま）", it) }.getOrNull()

    /** カメラ側の画像処理を軽くする設定（CameraTuning）。読めなければ何もしない。 */
    private fun tuning(deviceId: String?): List<Pair<CaptureRequest.Key<Int>, Int>> = runCatching {
        val manager = context.getSystemService(CameraManager::class.java)
        val id = deviceId ?: CameraCaps.defaultBackId(context) ?: return emptyList()
        CameraTuning.options(manager.getCameraCharacteristics(id)).also { options ->
            Diag.i("カメラの処理を軽くします：" + options.joinToString { "${it.first.name.substringAfterLast('.')}=${it.second}" })
        }
    }.onFailure { Diag.w("カメラの処理を軽くする設定を読めません", it) }.getOrDefault(emptyList())

    private fun resolution(w: Int, h: Int): ResolutionSelector {
        val ratio = if (w * 9 == h * 16) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy(ratio, AspectRatioStrategy.FALLBACK_RULE_AUTO))
            .setResolutionStrategy(ResolutionStrategy(Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build()
    }

    /** 撮影の設定（fps と、画像処理を軽くする設定）。どの出力にも同じものを付ける。 */
    private fun applyRequestOptions(extender: Camera2Interop.Extender<*>, deviceId: String?) {
        fpsRange(deviceId)?.let { extender.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        tuning(deviceId).forEach { (key, value) -> extender.setCaptureRequestOption(key, value) }
    }

    private fun analysis(w: Int, h: Int, deviceId: String?): ImageAnalysis {
        val builder = ImageAnalysis.Builder()
            .setResolutionSelector(resolution(w, h))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        applyRequestOptions(Camera2Interop.Extender(builder), deviceId)
        return builder.build().also { it.setAnalyzer(executor, onFrame) }
    }

    /** 符号化の Surface に直接書く出力。大きさはカメラが決め、それに合わせて符号化を作る。 */
    private fun preview(w: Int, h: Int, deviceId: String?, target: SurfaceTarget): Preview {
        val builder = Preview.Builder().setResolutionSelector(resolution(w, h))
        applyRequestOptions(Camera2Interop.Extender(builder), deviceId)
        val main = ContextCompat.getMainExecutor(context)
        return builder.build().also { preview ->
            preview.setSurfaceProvider(main) { request ->
                val surface = try {
                    target.open(request.resolution.width, request.resolution.height)
                } catch (e: Exception) {
                    Diag.w("符号化を始められません", e)
                    request.willNotProvideSurface()
                    return@setSurfaceProvider
                }
                request.provideSurface(surface, main) { target.closed(surface) }
            }
        }
    }

    /** カメラの時刻が elapsedRealtime 基準か（そうでなければ uptime 基準）。 */
    fun realtimeTimestamps(deviceId: String?): Boolean = runCatching {
        val manager = context.getSystemService(CameraManager::class.java)
        val id = deviceId ?: CameraCaps.defaultBackId(context) ?: return false
        manager.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
            CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    }.getOrDefault(false)

    private fun selectorFor(id: String?): CameraSelector {
        if (id == null) return CameraSelector.DEFAULT_BACK_CAMERA
        return CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == id } }
            .build()
    }
}
