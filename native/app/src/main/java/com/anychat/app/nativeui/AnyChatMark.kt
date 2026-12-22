package com.anychat.app.nativeui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp

/** The original AnyChat assistant mark, drawn at the current theme colors. */
@Composable
internal fun AnyChatMark(size: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier.size(size).background(
            brush = Brush.linearGradient(listOf(colors.primary, colors.tertiary)),
            shape = RoundedCornerShape(size * 0.30f),
        ),
    ) {
        val scale = this.size.width / 32f
        val line = Stroke(width = scale * 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(
            path = Path().apply {
                moveTo(8f * scale, 21f * scale)
                lineTo(15f * scale, 10f * scale)
                lineTo(22f * scale, 21f * scale)
                lineTo(11f * scale, 21f * scale)
            },
            color = colors.onPrimary,
            style = line,
        )
        drawLine(colors.onPrimary, Offset(15f * scale, 25f * scale), Offset(25f * scale, 25f * scale), line.width, StrokeCap.Round)
        drawCircle(colors.onPrimary, 1.65f * scale, Offset(24f * scale, 10f * scale))
    }
}
