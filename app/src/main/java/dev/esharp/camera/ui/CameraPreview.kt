package dev.esharp.camera.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.esharp.camera.data.CountLine
import kotlin.math.hypot

/**
 * 狙い合わせ用の画像と、数える線。枠を画像と同じ縦横比にして、4:3 でも 16:9 でも線がずれないようにする。
 * 画像は送る映像と同じ向き（横向きで固定して使う前提）。
 */
@Composable
fun CameraPreview(jpeg: ByteArray?, lines: List<CountLine>, placeholder: String, modifier: Modifier = Modifier) {
    val image = remember(jpeg) { jpeg?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    val ratio = image?.let { it.width.toFloat() / it.height } ?: (4f / 3f)

    Box(modifier.aspectRatio(ratio).background(Color.Black), contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(image, contentDescription = "カメラのプレビュー", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else {
            Text(placeholder, color = Color(0xB3FFFFFF))
        }
        CountLines(lines)
    }
}

/** 数える線と IN の向き。映像と同じ大きさの枠に重ねる。 */
@Composable
fun CountLines(lines: List<CountLine>) {
    Canvas(Modifier.fillMaxSize()) {
        lines.forEach { line ->
            val a = Offset(line.x1 * size.width, line.y1 * size.height)
            val b = Offset(line.x2 * size.width, line.y2 * size.height)
            drawLine(Color.White, a, b, strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
            // IN の向き（始点→終点に対して左側）
            val length = hypot(b.x - a.x, b.y - a.y).coerceAtLeast(1f)
            val normal = Offset((b.y - a.y) / length, -(b.x - a.x) / length)
            val middle = Offset((a.x + b.x) / 2, (a.y + b.y) / 2)
            val tip = middle + normal * 22.dp.toPx()
            drawLine(Colors.Primary, middle, tip, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Colors.Primary, radius = 6.dp.toPx(), center = tip)
        }
    }
}
