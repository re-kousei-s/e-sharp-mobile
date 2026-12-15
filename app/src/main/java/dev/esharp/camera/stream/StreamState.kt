package dev.esharp.camera.stream

import dev.esharp.camera.data.CountLine
import kotlinx.coroutines.flow.MutableStateFlow

enum class Problem { NONE, UNREACHABLE, NOT_REGISTERED, REPLACED, CAMERA, ENCODER }

data class StreamStatus(
    val running: Boolean = false,
    val connected: Boolean = false,
    val recognize: Boolean = false,
    val sendFps: Double = 0.0,
    val width: Int = 0,
    val height: Int = 0,
    val kbps: Int = 0,
    val problem: Problem = Problem.NONE,
    val detail: String = "",
    /** サーバーの指示で届いた線。まだ届いていなければ null。 */
    val lines: List<CountLine>? = null,
    /** 送信中の電池（1 分ごと）。まだ読んでいなければ null。 */
    val battery: BatteryStatus? = null,
)

/** サービスと画面の受け渡し（同じプロセス内）。 */
object StreamState {
    val status = MutableStateFlow(StreamStatus())

    /** 狙い合わせ用の画像（JPEG）。 */
    val thumbnail = MutableStateFlow<ByteArray?>(null)

    /** 画面がプレビューを必要としているか。 */
    val previewWanted = MutableStateFlow(false)
}
