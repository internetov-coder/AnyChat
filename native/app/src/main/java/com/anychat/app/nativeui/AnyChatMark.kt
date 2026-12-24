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
import androidx.compose.ui.graphics.drawscope.DrawScope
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
    OVAL(R.string.profile_shape_oval), PILL(R.string.profile_shape_pill), DIAMOND(R.string.profile_shape_diamond),
    HEXAGON(R.string.profile_shape_hexagon), OCTAGON(R.string.profile_shape_octagon), PENTAGON(R.string.profile_shape_pentagon),
    SHIELD(R.string.profile_shape_shield), LEAF(R.string.profile_shape_leaf), DROP(R.string.profile_shape_drop),
    STAR(R.string.profile_shape_star), BURST(R.string.profile_shape_burst), FLOWER(R.string.profile_shape_flower),
    CLOUD(R.string.profile_shape_cloud), ARCH(R.string.profile_shape_arch), CROSS(R.string.profile_shape_cross),
    BLOB(R.string.profile_shape_blob), GEM(R.string.profile_shape_gem), TULIP(R.string.profile_shape_tulip),
    TRIANGLE(R.string.profile_shape_triangle), SEMICIRCLE(R.string.profile_shape_semicircle), SUN(R.string.profile_shape_sun),
    COG(R.string.profile_shape_cog), HEART(R.string.profile_shape_heart), BOWTIE(R.string.profile_shape_bowtie),
    PEBBLE(R.string.profile_shape_pebble), SCALLOP(R.string.profile_shape_scallop), STAR4(R.string.profile_shape_star4),
    STAR6(R.string.profile_shape_star6), STAR8(R.string.profile_shape_star8), SOFT_HEX(R.string.profile_shape_soft_hex),
    ROUND_TRIANGLE(R.string.profile_shape_round_triangle), CRESCENT(R.string.profile_shape_crescent), WAVY(R.string.profile_shape_wavy),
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
                    ProfileBadgeShape.OVAL -> drawOval(fill, Offset(1f, 5f), Size(32f, 24f))
                    ProfileBadgeShape.PILL -> drawRoundRect(fill, Offset(1f, 8f), Size(32f, 18f), CornerRadius(9f))
                    ProfileBadgeShape.DIAMOND -> drawPath(badgePolygon(4, 15.5f, 0f, round = 2.5f), fill)
                    ProfileBadgeShape.HEXAGON -> drawPath(badgePolygon(6, 15.5f, 0f), fill)
                    ProfileBadgeShape.OCTAGON -> drawPath(badgePolygon(8, 15.5f, 22.5f), fill)
                    ProfileBadgeShape.PENTAGON -> drawPath(badgePolygon(5, 15.5f, -90f), fill)
                    ProfileBadgeShape.SHIELD -> drawPath(badgePath(Path().apply {
                        moveTo(5f, 4f); lineTo(17f, 1.5f); lineTo(29f, 4f); lineTo(28f, 17f)
                        cubicTo(27f, 24f, 22f, 29.5f, 17f, 32.5f); cubicTo(12f, 29.5f, 7f, 24f, 6f, 17f); close()
                    }), fill)
                    ProfileBadgeShape.LEAF -> drawPath(badgePath(Path().apply {
                        moveTo(4f, 29f); cubicTo(4f, 12f, 12f, 3f, 30f, 4f); cubicTo(30f, 20f, 22f, 29f, 4f, 29f); close()
                    }), fill)
                    ProfileBadgeShape.DROP -> drawPath(badgePath(Path().apply {
                        moveTo(17f, 1.5f); cubicTo(23f, 10f, 30f, 15f, 29f, 22f); cubicTo(28f, 28f, 23f, 32f, 17f, 32f)
                        cubicTo(11f, 32f, 6f, 28f, 5f, 22f); cubicTo(4f, 15f, 11f, 10f, 17f, 1.5f); close()
                    }), fill)
                    ProfileBadgeShape.STAR -> drawPath(badgeStar(5, 15.5f, 7.2f), fill)
                    ProfileBadgeShape.BURST -> drawPath(badgeStar(12, 15.5f, 10.2f), fill)
                    ProfileBadgeShape.FLOWER -> {
                        for (index in 0 until 6) {
                            val angle = Math.toRadians(index * 60.0)
                            drawCircle(fill, 7.3f, Offset(17f + 8.2f * cos(angle).toFloat(), 17f + 8.2f * sin(angle).toFloat()))
                        }
                        drawCircle(fill, 10.5f, Offset(17f, 17f))
                    }
                    ProfileBadgeShape.CLOUD -> {
                        drawCircle(fill, 8.5f, Offset(11f, 13.5f)); drawCircle(fill, 7.5f, Offset(21f, 11.5f))
                        drawCircle(fill, 8.5f, Offset(25.5f, 20f)); drawCircle(fill, 8f, Offset(14f, 23.5f))
                        drawRoundRect(fill, Offset(5f, 12f), Size(24f, 17f), CornerRadius(8.5f))
                    }
                    ProfileBadgeShape.ARCH -> drawPath(badgePath(Path().apply {
                        moveTo(3f, 31f); lineTo(3f, 16f); cubicTo(3f, 8f, 9f, 3f, 17f, 3f); cubicTo(25f, 3f, 31f, 8f, 31f, 16f)
                        lineTo(31f, 31f); close()
                    }), fill)
                    ProfileBadgeShape.CROSS -> {
                        drawRoundRect(fill, Offset(11.5f, 2f), Size(11f, 30f), CornerRadius(5f))
                        drawRoundRect(fill, Offset(2f, 11.5f), Size(30f, 11f), CornerRadius(5f))
                    }
                    ProfileBadgeShape.BLOB -> drawPath(badgeStarRounded(7, 15.5f, 9.2f), fill)
                    ProfileBadgeShape.GEM -> drawPath(badgePath(Path().apply {
                        moveTo(9f, 3f); lineTo(25f, 3f); lineTo(32f, 13f); lineTo(17f, 32f); lineTo(2f, 13f); close()
                    }), fill)
                    ProfileBadgeShape.TULIP -> {
                        drawRoundRect(fill, Offset(11f, 14f), Size(12f, 18f), CornerRadius(6f))
                        drawCircle(fill, 6f, Offset(11f, 10f)); drawCircle(fill, 6f, Offset(23f, 10f)); drawCircle(fill, 7f, Offset(17f, 8f))
                    }
                    ProfileBadgeShape.TRIANGLE -> drawPath(badgePolygon(3, 16f, -90f), fill)
                    ProfileBadgeShape.SEMICIRCLE -> drawPath(badgePath(Path().apply {
                        moveTo(2f, 27f); cubicTo(2f, 10f, 10f, 3f, 17f, 3f); cubicTo(24f, 3f, 32f, 10f, 32f, 27f); close()
                    }), fill)
                    ProfileBadgeShape.SUN -> {
                        drawCircle(fill, 9f, Offset(17f, 17f))
                        for (index in 0 until 8) {
                            val angle = Math.toRadians(index * 45.0)
                            drawCircle(fill, 2.8f, Offset(17f + 12.5f * cos(angle).toFloat(), 17f + 12.5f * sin(angle).toFloat()))
                        }
                    }
                    ProfileBadgeShape.COG -> drawPath(badgeStar(10, 16f, 11f), fill)
                    ProfileBadgeShape.HEART -> {
                        drawCircle(fill, 8f, Offset(11f, 12f)); drawCircle(fill, 8f, Offset(23f, 12f))
                        drawPath(badgePath(Path().apply { moveTo(3.5f, 15f); lineTo(30.5f, 15f); lineTo(17f, 31f); close() }), fill)
                    }
                    ProfileBadgeShape.BOWTIE -> {
                        drawPath(badgePath(Path().apply { moveTo(2f, 11f); lineTo(14f, 17f); lineTo(2f, 23f); close() }), fill)
                        drawPath(badgePath(Path().apply { moveTo(32f, 11f); lineTo(20f, 17f); lineTo(32f, 23f); close() }), fill)
                    }
                    ProfileBadgeShape.PEBBLE -> drawPath(badgeStarRounded(5, 15.5f, 11.4f), fill)
                    ProfileBadgeShape.SCALLOP -> drawPath(badgeStarRounded(10, 15.5f, 12.2f), fill)
                    ProfileBadgeShape.STAR4 -> drawPath(badgeStar(4, 16f, 5.2f), fill)
                    ProfileBadgeShape.STAR6 -> drawPath(badgeStar(6, 16f, 8f), fill)
                    ProfileBadgeShape.STAR8 -> drawPath(badgeStar(8, 16f, 10f), fill)
                    ProfileBadgeShape.SOFT_HEX -> drawPath(badgeStarRounded(6, 15f, 12.3f), fill)
                    ProfileBadgeShape.ROUND_TRIANGLE -> drawPath(badgeStarRounded(3, 15f, 10.8f), fill)
                    ProfileBadgeShape.CRESCENT -> drawPath(badgePath(Path().apply {
                        moveTo(20f, 2f); cubicTo(10f, 5f, 6f, 14f, 9f, 22f); cubicTo(12f, 29f, 22f, 32f, 30f, 26f)
                        cubicTo(22f, 26f, 16f, 21f, 15f, 14f); cubicTo(14f, 9f, 16f, 5f, 20f, 2f); close()
                    }), fill)
                    ProfileBadgeShape.WAVY -> drawPath(badgeStarRounded(8, 15f, 12.8f), fill)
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


private fun badgePath(path: Path) = path

private fun DrawScope.badgePolygon(sides: Int, radius: Float, startDegrees: Float, round: Float = 0f): Path {
    val path = Path()
    val points = List(sides) { index ->
        val angle = Math.toRadians(startDegrees + index * 360.0 / sides)
        Offset(17f + radius * cos(angle).toFloat(), 17f + radius * sin(angle).toFloat())
    }
    path.moveTo(points[0].x, points[0].y)
    points.drop(1).forEach { path.lineTo(it.x, it.y) }
    path.close()
    return path
}

private fun DrawScope.badgeStar(points: Int, outer: Float, inner: Float): Path {
    val path = Path()
    for (index in 0 until points * 2) {
        val radius = if (index % 2 == 0) outer else inner
        val angle = Math.toRadians(-90.0 + index * 180.0 / points)
        val x = 17f + radius * cos(angle).toFloat()
        val y = 17f + radius * sin(angle).toFloat()
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

private fun DrawScope.badgeStarRounded(lobes: Int, outer: Float, inner: Float): Path {
    val path = Path()
    val samples = lobes * 8
    for (index in 0 until samples) {
        val angle = Math.toRadians(index * 360.0 / samples)
        val wave = (cos(lobes * angle).toFloat() + 1f) / 2f
        val radius = inner + (outer - inner) * wave
        val x = 17f + radius * cos(angle).toFloat()
        val y = 17f + radius * sin(angle).toFloat()
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}
