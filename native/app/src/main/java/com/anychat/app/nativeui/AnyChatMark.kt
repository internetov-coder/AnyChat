package com.anychat.app.nativeui

import androidx.compose.animation.core.animateDpAsState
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
import com.anychat.app.nativeui.data.AssistantProfile

internal enum class ProfileBadgeShape(val label: Int, val rounding: Float) {
    DEFAULT(R.string.profile_shape_soft, 0.30f), ROUND(R.string.profile_shape_round, 0.5f), TILE(R.string.profile_shape_tile, 0.16f),
}

internal enum class ProfileBadgeTone(val label: Int) {
    DEFAULT(R.string.profile_tone_theme), SECONDARY(R.string.profile_tone_secondary), TERTIARY(R.string.profile_tone_tertiary),
}

/** The original AnyChat assistant mark, drawn at the current theme colors. */
@Composable
internal fun AnyChatMark(size: Dp, modifier: Modifier = Modifier, profile: AssistantProfile? = null, working: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val shape = ProfileBadgeShape.entries.firstOrNull { it.name == profile?.badgeShape } ?: ProfileBadgeShape.DEFAULT
    val tone = ProfileBadgeTone.entries.firstOrNull { it.name == profile?.badgeTone } ?: ProfileBadgeTone.DEFAULT
    val corner = animateDpAsState(size * if (working) (shape.rounding + 0.14f).coerceAtMost(0.5f) else shape.rounding, label = "AnyChat badge shape")
    val (start, end, ink) = when (tone) {
        ProfileBadgeTone.DEFAULT -> Triple(colors.primary, colors.tertiary, colors.onPrimary)
        ProfileBadgeTone.SECONDARY -> Triple(colors.secondaryContainer, colors.secondaryContainer, colors.onSecondaryContainer)
        ProfileBadgeTone.TERTIARY -> Triple(colors.tertiaryContainer, colors.tertiaryContainer, colors.onTertiaryContainer)
    }
    Canvas(
        modifier.size(size).background(
            brush = Brush.linearGradient(listOf(start, end)),
            shape = RoundedCornerShape(corner.value),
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
            color = ink,
            style = line,
        )
        drawLine(ink, Offset(15f * scale, 25f * scale), Offset(25f * scale, 25f * scale), line.width, StrokeCap.Round)
        drawCircle(ink, 1.65f * scale, Offset(24f * scale, 10f * scale))
    }
}
