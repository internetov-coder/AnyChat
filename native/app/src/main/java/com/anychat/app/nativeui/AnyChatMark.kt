package com.anychat.app.nativeui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import com.anychat.app.nativeui.data.AssistantProfile

internal enum class ProfileBadgeShape(val label: Int) {
    DEFAULT(R.string.profile_shape_soft), ROUND(R.string.profile_shape_round), TILE(R.string.profile_shape_tile),
}

internal enum class ProfileBadgeTone(val label: Int) {
    DEFAULT(R.string.profile_tone_theme), SECONDARY(R.string.profile_tone_secondary), TERTIARY(R.string.profile_tone_tertiary),
}

// Vector redraw of the selected Pebble avatar. The single path stays sharp at chat-row sizes.
private const val PebbleOutline = "M7.6,20.2 C4.5,18.1 3.2,15 3.2,11.9 C3.2,6.6 7.7,2.4 12.6,2.4 C16,2.4 18.5,3.8 20.1,6.3 C21,7.7 22.1,8.1 23.6,7.6 C27.4,6.4 30.5,8.4 31.7,11.7 C33,15.2 31.2,18.5 28.7,21 C27.6,22.2 28.9,23 29,25.3 C29.3,28.5 26.6,30.9 23.6,30.4 C21,30 20.1,28.4 18.3,29.3 C15.6,30.7 14.3,31.5 11.5,31 C8,30.4 5.2,27.8 5.7,24.5 C6,22.5 8.5,21 7.6,20.2 Z"

@Composable
internal fun AnyChatMark(size: Dp, modifier: Modifier = Modifier, profile: AssistantProfile? = null, working: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val shape = ProfileBadgeShape.entries.firstOrNull { it.name == profile?.badgeShape } ?: ProfileBadgeShape.DEFAULT
    val tone = ProfileBadgeTone.entries.firstOrNull { it.name == profile?.badgeTone } ?: ProfileBadgeTone.DEFAULT
    val (fill, ink) = when (tone) {
        ProfileBadgeTone.DEFAULT -> colors.primary to colors.onPrimary
        ProfileBadgeTone.SECONDARY -> colors.secondaryContainer to colors.onSecondaryContainer
        ProfileBadgeTone.TERTIARY -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
    val silhouette = remember { PathParser().parsePathString(PebbleOutline).toPath() }
    val pulse = if (working) rememberInfiniteTransition(label = "Pebble")
        .animateFloat(.94f, 1f, infiniteRepeatable(tween(740), RepeatMode.Reverse), label = "Pebble breathing") else null
    Canvas(modifier.size(size)) {
        scale(this.size.width / 34f, pivot = Offset.Zero) {
            scale(pulse?.value ?: 1f, pivot = Offset(17f, 17f)) {
                when (shape) {
                    ProfileBadgeShape.DEFAULT -> drawPath(silhouette, fill)
                    ProfileBadgeShape.ROUND -> drawCircle(fill, radius = 15f, center = Offset(17f, 17f))
                    ProfileBadgeShape.TILE -> drawRoundRect(fill, Offset(2f, 2f), Size(30f, 30f), CornerRadius(7f))
                }
                drawRoundRect(ink, Offset(13.1f, 14.5f), Size(1.9f, 3.6f), CornerRadius(.95f))
                drawRoundRect(ink, Offset(20.3f, 15.8f), Size(1.9f, 3.5f), CornerRadius(.95f))
            }
        }
    }
}
