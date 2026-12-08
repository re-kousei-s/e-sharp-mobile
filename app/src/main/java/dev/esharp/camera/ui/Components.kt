package dev.esharp.camera.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.esharp.camera.R

private val CardShape = RoundedCornerShape(10.dp)

@Composable
fun AppCard(modifier: Modifier = Modifier, color: Color = Color.White, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(6.dp, CardShape, ambientColor = Color(0x337986A9), spotColor = Color(0x337986A9))
            .clip(CardShape)
            .background(color)
            .border(0.5.dp, Colors.Border, CardShape),
        content = content,
    )
}

@Composable
fun ScreenTitle(text: String) = Text(text, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Colors.Text)

@Composable
fun SectionTitle(text: String) = Text(text, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Colors.Text)

@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Colors.Primary,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Colors.Background),
        modifier = modifier.heightIn(min = 48.dp).widthIn(min = 120.dp),
    ) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** イベントの見出しカード（アイコン｜名前｜右側の内容）。 */
@Composable
fun EventCard(name: String, onClick: (() -> Unit)? = null, highlighted: Boolean = false, trailing: @Composable () -> Unit = {}) {
    val foreground = if (highlighted) Color.White else Colors.Text
    val accent = if (highlighted) Color.White else Colors.Primary
    AppCard(color = if (highlighted) Colors.Primary else Color.White) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .heightIn(min = 84.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Icon(painterResource(R.drawable.ic_event), contentDescription = null, tint = accent, modifier = Modifier.size(39.dp))
            Spacer(Modifier.width(9.dp))
            Box(Modifier.width(1.dp).height(44.dp).background(if (highlighted) Color.White else Color(0xFF9AA0A6)))
            Spacer(Modifier.width(14.dp))
            Text(
                name,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = foreground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** カードの右側の「選択」。 */
@Composable
fun SelectBadge(caption: String, highlighted: Boolean = false) {
    val color = if (highlighted) Color.White else Colors.Primary
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(caption, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = color)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.border(BorderStroke(1.dp, color), RoundedCornerShape(5.dp)).width(60.dp).height(31.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("選択", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = color)
        }
    }
}

/** Figma の確認ダイアログ。 */
@Composable
fun ConfirmDialog(title: String, warning: String, confirmText: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        AppCard(color = Colors.Background) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth().padding(20.dp),
            ) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text("⚠ $warning", fontSize = 13.sp, color = Colors.Danger)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppButton("キャンセル", onDismiss, color = Color(0xFF9AA0A6), modifier = Modifier.weight(1f))
                    AppButton(confirmText, onConfirm, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
