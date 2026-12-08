package dev.esharp.camera.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * サーバーの種類。
 * OFFICIAL は e-sharp-docs の OpenAPI（/v1/…）、VERIFICATION は technical-verification の検証用サーバー（/api/…）。
 */
enum class ServerType { OFFICIAL, VERIFICATION }

data class ServerConfig(val baseUrl: String, val type: ServerType, val allowSelfSigned: Boolean) {
    private val root: String
        get() {
            val url = baseUrl.trim().trimEnd('/')
            return if (type == ServerType.OFFICIAL && !url.endsWith("/v1")) "$url/v1" else url
        }

    fun devicesUrl() = if (type == ServerType.OFFICIAL) "$root/camera/devices" else "$root/api/floors"

    fun deviceUrl(id: String) =
        if (type == ServerType.OFFICIAL) "$root/camera/devices/${encode(id)}" else "$root/api/cameras/${encode(id)}"

    /** OkHttp は http(s):// のままで WebSocket を開ける。 */
    fun socketUrl(id: String) =
        if (type == ServerType.OFFICIAL) "$root/ws/devices/${encode(id)}" else "$root/ws/${encode(id)}"

    private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

data class CameraDevice(val id: String, val name: String, val phoneOnline: Boolean)

data class Floor(val id: String, val name: String, val devices: List<CameraDevice>)

data class Event(val id: String, val name: String, val floors: List<Floor>)

/** 数える線。座標は映像に対する 0〜1 の割合。 */
data class CountLine(val name: String, val x1: Float, val y1: Float, val x2: Float, val y2: Float)

data class DeviceStatus(
    val name: String,
    val floorName: String,
    val inCount: Int,
    val outCount: Int,
    val floorCount: Int?,
    val lines: List<CountLine>,
)

/** 管理画面が決めるカメラの設定。指定がない項目はスマホの既定（4:3・ズーム最小）。 */
data class CameraSettings(
    val width: Int = 1280,
    val height: Int = 960,
    val zoom: Float? = null,
    val deviceId: String? = null,
    val bitrateKbps: Int? = null,
    val jpeg: Boolean = false,
    val jpegQuality: Int = 70,
)

/** サーバー → スマホの状態（CameraServerMessage）。毎回、全体が 1 通で届く。 */
data class ServerState(
    val recognize: Boolean,
    val sendFps: Double,
    val preview: Boolean,
    val idr: Boolean,
    val camera: CameraSettings,
    val lines: List<CountLine>,
)

object Parser {
    /** GET /camera/devices（フロアごと）を、イベントごとにまとめる。 */
    fun events(json: String): List<Event> {
        val rows = JSONArray(json).objects()
        return rows.groupBy { it.getString("eventId") }.map { (eventId, floors) ->
            Event(
                id = eventId,
                name = floors.first().getString("eventName"),
                floors = floors.map { f ->
                    Floor(f.getString("floorId"), f.getString("floorName"), devices(f.getJSONArray("devices"), "phoneOnline"))
                },
            )
        }
    }

    /** 検証用サーバーの GET /api/floors。イベントの概念がないので、1 つにまとめる。 */
    fun verificationEvents(json: String): List<Event> {
        val floors = JSONArray(json).objects().map { f ->
            val number = f.getInt("floor")
            Floor(number.toString(), "${number}階", devices(f.getJSONArray("devices"), "connected"))
        }
        return if (floors.isEmpty()) emptyList() else listOf(Event("verification", "技術検証", floors))
    }

    private fun devices(a: JSONArray, onlineKey: String) = a.objects().map {
        CameraDevice(it.getString("id"), it.text("name").ifEmpty { it.getString("id") }, it.optBoolean(onlineKey))
    }

    fun deviceStatus(json: String): DeviceStatus {
        val o = JSONObject(json)
        val estimate = o.optJSONObject("floorEstimate") ?: o.optJSONObject("floor_estimate")
        return DeviceStatus(
            name = o.text("name"),
            floorName = o.text("floorName").ifEmpty { if (o.has("floor")) "${o.getInt("floor")}階" else "" },
            inCount = o.optInt("in"),
            outCount = o.optInt("out"),
            floorCount = estimate?.takeIf { it.has("count") }?.getInt("count"),
            lines = lines(o.optJSONArray("lines")),
        )
    }

    fun serverState(json: String): ServerState {
        val o = JSONObject(json)
        require(o.has("send_fps")) { "状態メッセージではありません" }
        return ServerState(
            recognize = o.optBoolean("recognize"),
            sendFps = o.optDouble("send_fps", 0.0),
            preview = o.optBoolean("preview"),
            idr = o.optBoolean("idr"),
            camera = cameraSettings(o.optJSONObject("camera")),
            lines = lines(o.optJSONArray("lines")),
        )
    }

    private fun cameraSettings(c: JSONObject?): CameraSettings {
        val base = CameraSettings()
        if (c == null) return base
        val size = c.text("res").split("x").mapNotNull { it.toIntOrNull() }
        return CameraSettings(
            width = size.getOrNull(0) ?: base.width,
            height = size.getOrNull(1) ?: base.height,
            zoom = if (c.has("zoom")) c.optDouble("zoom").toFloat() else null,
            deviceId = c.text("device_id").ifEmpty { null },
            bitrateKbps = c.optInt("bitrate").takeIf { it > 0 },
            jpeg = c.optString("codec") == "jpeg",
            // 管理画面の値が 0〜1 でも 1〜100 でも受ける
            jpegQuality = c.optDouble("jpeg_quality", 70.0).let { if (it <= 1.0) it * 100 else it }.toInt().coerceIn(1, 100),
        )
    }

    fun lines(a: JSONArray?): List<CountLine> {
        if (a == null) return emptyList()
        return a.objects().mapNotNull { o ->
            val points = o.optJSONArray("line") ?: return@mapNotNull null
            if (points.length() != 2) return@mapNotNull null
            val p = points.getJSONArray(0)
            val q = points.getJSONArray(1)
            CountLine(
                o.text("name"),
                p.getDouble(0).toFloat(), p.getDouble(1).toFloat(),
                q.getDouble(0).toFloat(), q.getDouble(1).toFloat(),
            )
        }
    }

    // Android の optString は、JSON の null を "null" という文字列にする
    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
}
