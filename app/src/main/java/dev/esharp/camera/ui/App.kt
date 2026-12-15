package dev.esharp.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.esharp.camera.data.Settings
import dev.esharp.camera.stream.StreamService
import dev.esharp.camera.stream.StreamState
import dev.esharp.camera.stream.StreamStatus

/** 画面の切り替え。初めてなら初期設定、接続先がなければ設定、端末が未選択なら選択、選択済みなら運用の画面。 */
@Composable
fun App() {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var server by remember { mutableStateOf(settings.server) }
    var device by remember { mutableStateOf(settings.selected) }
    var editingServer by remember { mutableStateOf(false) }
    var setupDone by remember { mutableStateOf(settings.setupDone) }
    var reviewingSetup by remember { mutableStateOf(false) }
    var powerSave by rememberSaveable { mutableStateOf(false) }

    fun stopAndForget() {
        StreamService.stop(context)
        StreamState.status.value = StreamStatus()
        settings.selected = null
        device = null
        powerSave = false
    }

    Box(Modifier.fillMaxSize().background(Colors.Background).safeDrawingPadding()) {
        val currentServer = server
        val currentDevice = device
        when {
            !setupDone || reviewingSetup -> {
                BackHandler(enabled = reviewingSetup) { reviewingSetup = false }
                SetupScreen {
                    settings.setupDone = true
                    setupDone = true
                    reviewingSetup = false
                }
            }

            currentServer == null || editingServer -> {
                BackHandler(enabled = editingServer) { editingServer = false }
                ServerScreen(initial = currentServer) {
                    settings.server = it
                    server = it
                    editingServer = false
                }
            }

            currentDevice == null -> SelectDeviceScreen(
                server = currentServer,
                onSelected = {
                    settings.selected = it
                    device = it
                },
                onChangeServer = { editingServer = true },
            )

            else -> StatusScreen(
                server = currentServer,
                device = currentDevice,
                powerSave = powerSave,
                onPowerSave = { powerSave = true },
                onChangeDevice = ::stopAndForget,
                onOpenSetup = { reviewingSetup = true },
            )
        }
    }
    // 余白の外まで黒くするので、いちばん上に重ねる
    if (powerSave && device != null && !reviewingSetup) PowerSaveScreen { powerSave = false }
}
