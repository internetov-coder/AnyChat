package com.anychat.app.nativeui

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt
import kotlin.random.Random

@Composable
internal fun AboutAnyChat(onPlayground: () -> Unit) {
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }
    LaunchedEffect(lastTap) { if (lastTap != 0L) { kotlinx.coroutines.delay(2400); taps = 0 } }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        AnyChatMark(96.dp, lively = true, onPress = {
            lastTap = android.os.SystemClock.uptimeMillis()
            taps++
            if (taps == 7) { taps = 0; onPlayground() }
        })
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        Text(if (taps in 3..6) stringResource(R.string.pebble_playground_taps, 7 - taps) else version,
            Modifier.combinedClickable(onClick = {}, onLongClick = onPlayground).padding(14.dp),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private class Pebble(var x: Float, var y: Float, val radius: Float, val color: Int) {
    var vx = 0f
    var vy = 0f
    var angle = 0f
    var held = false
}

private class PebbleWorld(private val scale: Float) {
    val pieces = mutableListOf<Pebble>()
    var width = 0f
    var height = 0f
    var gravityX = 0f
    var gravityY = 920f

    fun populate() {
        pieces.clear()
        if (width <= 0f || height <= 0f) return
        val random = Random(System.nanoTime())
        repeat(13) { index ->
            val radius = minOf((19f + random.nextFloat() * 22f) * scale, width / 7f, height / 7f)
            pieces += Pebble(width * (.17f + .66f * random.nextFloat()), -radius - index * 36f * scale, radius, index % 4)
        }
    }

    fun step(dt: Float) {
        for (piece in pieces) {
            if (piece.held) continue
            piece.vx = (piece.vx + gravityX * scale * dt) * .996f
            piece.vy = (piece.vy + gravityY * scale * dt) * .996f
            piece.x += piece.vx * dt
            piece.y += piece.vy * dt
            piece.angle = (piece.angle + piece.vx / piece.radius * dt * 13f) % 360f
            val r = piece.radius
            if (piece.x < r) { piece.x = r; piece.vx = kotlin.math.abs(piece.vx) * .44f }
            if (piece.x > width - r) { piece.x = width - r; piece.vx = -kotlin.math.abs(piece.vx) * .44f }
            if (piece.y > height - r) { piece.y = height - r; piece.vy = -kotlin.math.abs(piece.vy) * .41f; piece.vx *= .94f }
            if (piece.y < r && piece.vy < 0f) { piece.y = r; piece.vy = -piece.vy * .42f }
        }
        for (i in pieces.indices) for (j in i + 1 until pieces.size) {
            val a = pieces[i]
            val b = pieces[j]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val distance = sqrt(dx * dx + dy * dy)
            val gap = a.radius + b.radius - distance
            if (gap <= 0f || distance < .001f || a.held && b.held) continue
            val nx = dx / distance
            val ny = dy / distance
            if (!a.held) { val push = if (b.held) gap else gap * .5f; a.x -= nx * push; a.y -= ny * push }
            if (!b.held) { val push = if (a.held) gap else gap * .5f; b.x += nx * push; b.y += ny * push }
            val approach = (a.vx - b.vx) * nx + (a.vy - b.vy) * ny
            if (approach > 0) {
                val impulse = approach * .68f
                if (!a.held) { a.vx -= nx * impulse; a.vy -= ny * impulse }
                if (!b.held) { b.vx += nx * impulse; b.vy += ny * impulse }
            }
        }
    }
}

@Composable
internal fun PebblePlayground() {
    val density = LocalDensity.current.density
    val world = remember(density) { PebbleWorld(density) }
    val contour = remember { PathParser().parsePathString(PebbleOutline).toPath() }
    val colors = MaterialTheme.colorScheme
    val palette = listOf(colors.primary to colors.onPrimary, colors.secondary to colors.onSecondary,
        colors.tertiary to colors.onTertiary, colors.primaryContainer to colors.onPrimaryContainer)
    val context = LocalContext.current
    val haptics = workspaceHaptic()
    var frame by remember { mutableIntStateOf(0) }
    DisposableEffect(context, world) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                world.gravityX = (world.gravityX * .84f - event.values[0] * 16f).coerceIn(-1350f, 1350f)
                world.gravityY = (world.gravityY * .84f + event.values[1] * 16f).coerceIn(450f, 1500f)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (sensor != null) sensors?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sensors?.unregisterListener(listener) }
    }
    LaunchedEffect(world) {
        var then = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val dt = ((now - then) / 1_000_000_000f).coerceIn(0f, .033f)
            then = now
            world.step(dt * .5f)
            world.step(dt * .5f)
            frame++
        }
    }
    Box(Modifier.fillMaxSize()) {
        Text(stringResource(R.string.pebble_playground_hint), Modifier.align(Alignment.TopCenter).padding(top = 52.dp, start = 16.dp, end = 16.dp),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium)
        Canvas(Modifier.fillMaxSize().onSizeChanged {
            world.width = it.width.toFloat(); world.height = it.height.toFloat(); world.populate()
        }.pointerInput(world, haptics) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                val piece = world.pieces.lastOrNull { (Offset(it.x, it.y) - down.position).getDistance() <= it.radius }
                    ?: return@awaitEachGesture
                down.consume()
                haptics(HapticFeedbackType.SegmentTick)
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                piece.held = true
                try {
                    while (true) {
                        val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        tracker.addPosition(point.uptimeMillis, point.position)
                        point.consume()
                        if (!point.pressed) break
                        piece.x = point.position.x.coerceIn(piece.radius, world.width - piece.radius)
                        piece.y = point.position.y.coerceIn(piece.radius, world.height - piece.radius)
                    }
                } finally {
                    val velocity = tracker.calculateVelocity()
                    piece.vx = velocity.x.coerceIn(-3800f, 3800f)
                    piece.vy = velocity.y.coerceIn(-3800f, 3800f)
                    piece.held = false
                }
            }
        }) {
            frame // Invalidate drawing only, never recomposition.
            for (piece in world.pieces) {
                val (body, ink) = palette[piece.color]
                translate(piece.x, piece.y) {
                    rotate(piece.angle, Offset.Zero) {
                        scale(piece.radius / 16f, pivot = Offset.Zero) {
                            translate(-17f, -17f) {
                                drawPath(contour, body)
                                drawRoundRect(ink, Offset(13.1f, 14.5f), Size(1.9f, 3.6f), CornerRadius(.95f))
                                drawRoundRect(ink, Offset(20.3f, 15.8f), Size(1.9f, 3.5f), CornerRadius(.95f))
                            }
                        }
                    }
                }
            }
        }
        TextButton({ world.populate() }, Modifier.align(Alignment.TopEnd)) { Text(stringResource(R.string.chat_badge_reset)) }
    }
}
