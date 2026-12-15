package dev.esharp.camera.stream

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import dev.esharp.camera.data.CameraSettings
import org.json.JSONArray
import org.json.JSONObject

/** カメラの能力の報告 {"caps": …}。管理画面の選択肢になる（形は検証の Web 版と同じ）。 */
object CameraCaps {
    private val RESOLUTIONS = listOf("1280x960", "960x720", "1280x720", "1920x1080", "640x480")

    fun defaultBackId(context: Context): String? {
        val manager = context.getSystemService(CameraManager::class.java)
        return manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull()
    }

    fun report(context: Context, settings: CameraSettings, actual: Pair<Int, Int>?): String {
        val manager = context.getSystemService(CameraManager::class.java)
        val current = settings.deviceId ?: defaultBackId(context)
        val devices = JSONArray()
        for (id in manager.cameraIdList) {
            val c = manager.getCameraCharacteristics(id)
            val front = c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val label = "${if (front) "前面" else "背面"} $id" + if (focal != null) "（焦点距離 %.1fmm）".format(focal) else ""
            devices.put(JSONObject().put("id", id).put("label", label))
        }
        val resolutions = JSONArray()
        RESOLUTIONS.forEach { resolutions.put(JSONObject().put("value", it).put("label", it.replace("x", "×"))) }
        val caps = JSONObject()
            .put("devices", devices)
            .put("device_id", current.orEmpty())
            .put("res", "${settings.width}x${settings.height}")
            .put("resolutions", resolutions)
        if (current != null) {
            val c = manager.getCameraCharacteristics(current)
            var min = 1f
            var max = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let {
                    min = it.lower
                    max = it.upper
                }
            }
            // 管理画面の選択肢も 1.0 から（超広角は使わない）
            min = min.coerceAtLeast(StreamPolicy.MIN_ZOOM)
            if (max > min) {
                val value = StreamPolicy.zoom(settings.zoom, min, max)
                caps.put(
                    "zoom",
                    JSONObject().put("min", min.toDouble()).put("max", max.toDouble()).put("step", 0.1).put("value", value.toDouble()),
                )
            }
        }
        if (actual != null) caps.put("actual", JSONArray().put(actual.first).put(actual.second))
        return JSONObject().put("caps", caps).toString()
    }
}
