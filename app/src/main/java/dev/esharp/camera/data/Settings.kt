package dev.esharp.camera.data

import android.content.Context
import dev.esharp.camera.BuildConfig

/** この端末に覚えておく設定（初期設定を済ませたか、接続先、選んだ端末）。 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("esharp_camera", Context.MODE_PRIVATE)

    /** 初期設定の画面を一度通ったか。 */
    var setupDone: Boolean
        get() = prefs.getBoolean("setupDone", false)
        set(value) = prefs.edit().putBoolean("setupDone", value).apply()

    var server: ServerConfig?
        get() {
            val url = prefs.getString("url", null) ?: return null
            val type = ServerType.entries.firstOrNull { it.name == prefs.getString("type", null) } ?: ServerType.OFFICIAL
            return ServerConfig(url, type, BuildConfig.DEV_OPTIONS && prefs.getBoolean("selfSigned", false))
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) {
                    remove("url")
                } else {
                    putString("url", value.baseUrl)
                    putString("type", value.type.name)
                    putBoolean("selfSigned", value.allowSelfSigned)
                }
            }.apply()
        }

    var selected: SelectedDevice?
        get() {
            val id = prefs.getString("deviceId", null) ?: return null
            return SelectedDevice(
                id,
                prefs.getString("deviceName", "").orEmpty(),
                prefs.getString("floorName", "").orEmpty(),
                prefs.getString("eventName", "").orEmpty(),
            )
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) {
                    remove("deviceId")
                } else {
                    putString("deviceId", value.id)
                    putString("deviceName", value.name)
                    putString("floorName", value.floorName)
                    putString("eventName", value.eventName)
                }
            }.apply()
        }
}

data class SelectedDevice(val id: String, val name: String, val floorName: String, val eventName: String)
