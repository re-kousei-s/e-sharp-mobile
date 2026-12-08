package dev.esharp.camera.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Figma「カメラ用モバイル」の色
object Colors {
    val Primary = Color(0xFF648DB3)
    val Main = Color(0xFF48688A)
    val Background = Color(0xFFFEFEFB)
    val Text = Color(0xFF0B0F14)
    val SubText = Color(0xFF4B4B4B)
    val Border = Color(0xFFC4D4FF)
    val Danger = Color(0xFFB96666)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Colors.Primary,
            onPrimary = Colors.Background,
            background = Colors.Background,
            onBackground = Colors.Text,
            surface = Colors.Background,
            onSurface = Colors.Text,
            error = Colors.Danger,
        ),
        content = content,
    )
}
