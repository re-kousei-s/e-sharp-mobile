package dev.esharp.camera.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException

/** スマホが使う HTTP の API（どれも認証なし）。 */
class ServerApi(private val config: ServerConfig) {
    private val client = Http.client(config.allowSelfSigned).build()

    suspend fun events(): List<Event> {
        val body = get(config.devicesUrl()) ?: throw IOException("端末の一覧が見つかりません（URL とサーバーの種類を確認してください）")
        return if (config.type == ServerType.OFFICIAL) Parser.events(body) else Parser.verificationEvents(body)
    }

    /** 登録がなければ null。 */
    suspend fun deviceStatus(id: String): DeviceStatus? = get(config.deviceUrl(id))?.let(Parser::deviceStatus)

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { res ->
            when {
                res.code == 404 -> null
                !res.isSuccessful -> throw IOException("通信に失敗しました（${res.code}）")
                else -> res.body!!.string()
            }
        }
    }
}
