package dev.esharp.camera.stream

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.Build

/**
 * 電池のために、カメラ側の画像処理を軽くする設定。人数を数える用途では、見栄えのための処理は要らない。
 * ノイズ除去・輪郭強調・色収差補正・歪み補正・顔検出・手ぶれ補正（三脚に固定するので不要）を、
 * 端末が対応している範囲で切る（OFF がなければ FAST）。対応していない設定は送らない。
 */
object CameraTuning {
    /** 送る設定（キーと値）。 */
    fun options(c: CameraCharacteristics): List<Pair<CaptureRequest.Key<Int>, Int>> = buildList {
        fun add(key: CaptureRequest.Key<Int>, available: IntArray?, vararg preferred: Int) {
            pick(available, *preferred)?.let { add(key to it) }
        }
        add(
            CaptureRequest.NOISE_REDUCTION_MODE,
            c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES),
            CameraMetadata.NOISE_REDUCTION_MODE_OFF, CameraMetadata.NOISE_REDUCTION_MODE_FAST,
        )
        add(
            CaptureRequest.EDGE_MODE,
            c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES),
            CameraMetadata.EDGE_MODE_OFF, CameraMetadata.EDGE_MODE_FAST,
        )
        add(
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
            c.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES),
            CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST,
        )
        add(
            CaptureRequest.STATISTICS_FACE_DETECT_MODE,
            c.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES),
            CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF,
        )
        add(
            CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
            c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION),
            CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF,
        )
        add(
            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
            c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES),
            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
        )
        add(
            CaptureRequest.TONEMAP_MODE,
            c.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES),
            CameraMetadata.TONEMAP_MODE_FAST,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            add(
                CaptureRequest.DISTORTION_CORRECTION_MODE,
                c.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES),
                CameraMetadata.DISTORTION_CORRECTION_MODE_OFF, CameraMetadata.DISTORTION_CORRECTION_MODE_FAST,
            )
        }
    }

    /** 対応している中から、先に挙げたものを選ぶ。 */
    fun pick(available: IntArray?, vararg preferred: Int): Int? {
        if (available == null) return null
        return preferred.firstOrNull { it in available }
    }
}
