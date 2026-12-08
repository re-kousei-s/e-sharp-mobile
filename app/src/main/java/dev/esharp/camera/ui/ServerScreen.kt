package dev.esharp.camera.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.esharp.camera.BuildConfig
import dev.esharp.camera.data.ServerConfig
import dev.esharp.camera.data.ServerType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 接続先の入力（Figma にない画面）。 */
@Composable
fun ServerScreen(initial: ServerConfig?, onSave: (ServerConfig) -> Unit) {
    var url by rememberSaveable { mutableStateOf(initial?.baseUrl ?: BuildConfig.DEFAULT_SERVER_URL) }
    var verification by rememberSaveable { mutableStateOf(initial?.let { it.type == ServerType.VERIFICATION } ?: BuildConfig.DEV_OPTIONS) }
    var selfSigned by rememberSaveable { mutableStateOf(initial?.allowSelfSigned ?: false) }
    val trimmed = url.trim().trimEnd('/')
    // http は debug ビルドだけ（マニフェストの設定と合わせる）
    val valid = trimmed.toHttpUrlOrNull() != null && (BuildConfig.DEBUG || trimmed.startsWith("https://"))

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(26.dp),
    ) {
        ScreenTitle("サーバー設定")
        Text("接続先のサーバーの URL を入力してください", fontSize = 14.sp, color = Colors.SubText)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("サーバーの URL") },
            placeholder = { Text("https://192.168.1.10:8080") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                hintLocales = LocaleList("en"), // 日本語キーボードだと URL が全角やかなになるため
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (BuildConfig.DEV_OPTIONS) {
            AppCard {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Option("技術検証用のサーバーにつなぐ", verification) { verification = it }
                    Option("自己署名の証明書を許可する", selfSigned) { selfSigned = it }
                }
            }
        }
        AppButton(
            "接続する",
            onClick = {
                val type = if (verification) ServerType.VERIFICATION else ServerType.OFFICIAL
                onSave(ServerConfig(trimmed, type, selfSigned))
            },
            enabled = valid,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Option(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, fontSize = 14.sp)
    }
}
