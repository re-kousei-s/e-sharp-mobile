package dev.esharp.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.esharp.camera.data.CameraDevice
import dev.esharp.camera.data.Event
import dev.esharp.camera.data.Floor
import dev.esharp.camera.data.SelectedDevice
import dev.esharp.camera.data.ServerApi
import dev.esharp.camera.data.ServerConfig
import kotlinx.coroutines.CancellationException

/** イベント一覧 → フロアと端末の選択。端末の追加は管理画面だけで、ここでは選ぶだけ。 */
@Composable
fun SelectDeviceScreen(server: ServerConfig, onSelected: (SelectedDevice) -> Unit, onChangeServer: () -> Unit) {
    val api = remember(server) { ServerApi(server) }
    var reload by remember { mutableIntStateOf(0) }
    var events by remember { mutableStateOf<List<Event>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var eventId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(api, reload) {
        events = null
        error = null
        try {
            events = api.events()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "サーバーにつながりません"
        }
    }

    val event = events?.firstOrNull { it.id == eventId }
    BackHandler(enabled = event != null) { eventId = null }

    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f)) { ScreenTitle(if (event == null) "イベント一覧" else "端末を選択") }
            TextButton(onClick = { reload++ }) { Text("再読み込み") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp)) {
            val list = events
            when {
                error != null -> Message("サーバーにつながりません", "$error\n${server.baseUrl}")
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> Message("端末がありません", "管理画面で端末を追加してから、再読み込みしてください")
                event == null -> EventList(list) { eventId = it }
                else -> DeviceList(event, onSelected)
            }
        }
        AppButton(
            if (event == null) "サーバー変更" else "イベント変更",
            onClick = { if (event == null) onChangeServer() else eventId = null },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

@Composable
private fun Message(title: String, body: String) {
    AppCard {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(title)
            Text(body, fontSize = 14.sp, color = Colors.SubText)
        }
    }
}

@Composable
private fun EventList(events: List<Event>, onSelect: (String) -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(15.dp)) {
        items(events, key = { it.id }) { event ->
            EventCard(event.name, onClick = { onSelect(event.id) }) {
                SelectBadge("端末 ${event.floors.sumOf { it.devices.size }}台")
            }
        }
    }
}

@Composable
private fun DeviceList(event: Event, onSelected: (SelectedDevice) -> Unit) {
    var floorId by rememberSaveable(event.id) { mutableStateOf(event.floors.first().id) }
    var expanded by remember { mutableStateOf(false) }
    var takeOver by remember { mutableStateOf<CameraDevice?>(null) }
    val floor: Floor = event.floors.firstOrNull { it.id == floorId } ?: event.floors.first()

    fun choose(device: CameraDevice) = onSelected(SelectedDevice(device.id, device.name, floor.name, event.name))

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { EventCard(event.name) }
        item { SectionTitle("選択中フロア") }
        item {
            AppCard {
                FloorRow("${if (expanded) "︿" else "﹀"}　${floor.name}") { expanded = !expanded }
                if (expanded) {
                    event.floors.filter { it.id != floor.id }.forEach { other ->
                        FloorRow("　　${other.name}") {
                            floorId = other.id
                            expanded = false
                        }
                    }
                }
            }
        }
        item { SectionTitle("このスマホの端末") }
        if (floor.devices.isEmpty()) {
            item { Message("端末がありません", "このフロアには端末が追加されていません") }
        }
        items(floor.devices, key = { it.id }) { device ->
            AppCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable { if (device.phoneOnline) takeOver = device else choose(device) }
                        .padding(16.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(device.name, fontSize = 18.sp)
                        Text(device.id, fontSize = 12.sp, color = Colors.SubText)
                    }
                    SelectBadge(if (device.phoneOnline) "接続中" else "未接続")
                }
            }
        }
    }

    takeOver?.let { device ->
        ConfirmDialog(
            title = "この端末に切り替えますか？",
            warning = "「${device.name}」には別のスマホが接続しています。切り替えると、そのスマホの送信は止まります",
            confirmText = "切り替える",
            onConfirm = {
                takeOver = null
                choose(device)
            },
            onDismiss = { takeOver = null },
        )
    }
}

@Composable
private fun FloorRow(text: String, onClick: () -> Unit) {
    Text(text, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp))
}
