package com.anychat.app.nativeui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.Dp
import com.anychat.app.nativeui.data.AssistantProfile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class ProfileBadgeShape(val label: Int) {
    DEFAULT(R.string.profile_shape_soft), ROUND(R.string.profile_shape_round), TILE(R.string.profile_shape_tile),
}

internal enum class ProfileBadgeTone(val label: Int) {
    DEFAULT(R.string.profile_tone_theme), SECONDARY(R.string.profile_tone_secondary), TERTIARY(R.string.profile_tone_tertiary),
}

// Vector redraw of the selected Pebble avatar. The single path stays sharp at chat-row sizes.
internal const val PebbleOutline = "M7.6,20.2 C4.5,18.1 3.2,15 3.2,11.9 C3.2,6.6 7.7,2.4 12.6,2.4 C16,2.4 18.5,3.8 20.1,6.3 C21,7.7 22.1,8.1 23.6,7.6 C27.4,6.4 30.5,8.4 31.7,11.7 C33,15.2 31.2,18.5 28.7,21 C27.6,22.2 28.9,23 29,25.3 C29.3,28.5 26.6,30.9 23.6,30.4 C21,30 20.1,28.4 18.3,29.3 C15.6,30.7 14.3,31.5 11.5,31 C8,30.4 5.2,27.8 5.7,24.5 C6,22.5 8.5,21 7.6,20.2 Z"

@Composable
internal fun AnyChatMark(size: Dp, modifier: Modifier = Modifier, profile: AssistantProfile? = null, working: Boolean = false,
    lively: Boolean = false, typedCharacters: Int = 0, onPress: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val shape = ProfileBadgeShape.entries.firstOrNull { it.name == profile?.badgeShape } ?: ProfileBadgeShape.DEFAULT
    val tone = ProfileBadgeTone.entries.firstOrNull { it.name == profile?.badgeTone } ?: ProfileBadgeTone.DEFAULT
    val (fill, ink) = when (tone) {
        ProfileBadgeTone.DEFAULT -> colors.primary to colors.onPrimary
        ProfileBadgeTone.SECONDARY -> colors.secondaryContainer to colors.onSecondaryContainer
        ProfileBadgeTone.TERTIARY -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
    val silhouette = remember { PathParser().parsePathString(PebbleOutline).toPath() }
    val contour = remember(silhouette) {
        val measure = android.graphics.PathMeasure(silhouette.asAndroidPath(), true)
        val point = FloatArray(2)
        List(64) { index ->
            measure.getPosTan(measure.length * index / 64f, point, null)
            Offset(point[0], point[1])
        }
    }
    val workingOutline = remember { Path() }
    val pulse = if (working) rememberInfiniteTransition(label = "Pebble")
        .animateFloat(-1f, 1f, infiniteRepeatable(tween(560), RepeatMode.Reverse), label = "Pebble working") else null
    val wake by animateFloatAsState(if (working) 1f else 0f, spring(dampingRatio = .72f, stiffness = 240f), label = "Pebble settle")
    val blink = remember { Animatable(1f) }
    val bounce = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val pressed by rememberUpdatedState(onPress)
    val haptics = workspaceHaptic()
    val gaze by animateFloatAsState(if (typedCharacters == 0) 0f else ((typedCharacters % 11) - 5) * .17f,
        spring(dampingRatio = .76f, stiffness = 510f), label = "Pebble gaze")
    LaunchedEffect(lively) {
        if (lively) while (true) {
            delay(kotlin.random.Random.nextLong(2400, 5600))
            blink.animateTo(.14f, tween(75))
            blink.animateTo(1f, tween(125))
        } else blink.snapTo(1f)
    }
    val touch = if (lively) Modifier.pointerInput(haptics) {
        detectTapGestures(onTap = {
            haptics(HapticFeedbackType.VirtualKey)
            scope.launch { bounce.snapTo(.86f); bounce.animateTo(1f, spring(dampingRatio = .43f, stiffness = 405f)) }
            pressed?.invoke()
        })
    } else Modifier
    Canvas(modifier.size(size).then(touch)) {
        scale(this.size.width / 34f, pivot = Offset.Zero) {
            val swing = pulse?.value ?: 0f
            val center = Offset(17f, 17f)
            rotate(swing * 13f * wake, center) {
            scale(bounce.value * (1f + swing * .075f * wake), bounce.value * (1f - swing * .065f * wake), center) {
                when (shape) {
                    ProfileBadgeShape.DEFAULT -> {
                        if (wake < .01f) drawPath(silhouette, fill) else {
                            workingOutline.rewind()
                            val amount = wake.coerceIn(0f, 1f) * (.65f + swing * .31f)
                            contour.forEachIndexed { index, point ->
                                val dx = point.x - center.x
                                val dy = point.y - center.y
                                val angle = atan2(dy, dx)
                                val restingRadius = sqrt(dx * dx + dy * dy)
                                val workingRadius = 13.1f + 1.8f * cos(5 * angle + swing) + .5f * sin(3 * angle)
                                val radius = restingRadius + (workingRadius - restingRadius) * amount
                                val x = center.x + radius * cos(angle)
                                val y = center.y + radius * sin(angle)
                                if (index == 0) workingOutline.moveTo(x, y) else workingOutline.lineTo(x, y)
                            }
                            workingOutline.close()
                            drawPath(workingOutline, fill)
                        }
                    }
                    ProfileBadgeShape.ROUND -> drawCircle(fill, radius = 15f, center = Offset(17f, 17f))
                    ProfileBadgeShape.TILE -> drawRoundRect(fill, Offset(2f, 2f), Size(30f, 30f), CornerRadius(7f))
                }
                val eyes = blink.value
                val looking = gaze + swing * .9f * wake
                drawRoundRect(ink, Offset(13.1f + looking, 14.5f + 1.8f * (1f - eyes)), Size(1.9f, 3.6f * eyes), CornerRadius(.95f))
                drawRoundRect(ink, Offset(20.3f + looking, 15.8f + 1.75f * (1f - eyes)), Size(1.9f, 3.5f * eyes), CornerRadius(.95f))
            }
            }
        }
    }
}
