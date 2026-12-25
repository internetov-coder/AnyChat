package com.anychat.app.nativeui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun decodeScaledBitmap(path: String, maxDimension: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

internal fun imageMime(path: String): String = when (File(path).extension.lowercase(java.util.Locale.ROOT)) {
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    else -> "image/png"
}

internal fun videoMime(path: String): String =
    if (File(path).extension.equals("webm", ignoreCase = true)) "video/webm" else "video/mp4"

internal fun videoAspectRatio(path: String): Float {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rotation == 90 || rotation == 270) {
            val swapped = width
            width = height
            height = swapped
        }
        if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f
    } catch (_: Exception) {
        16f / 9f
    } finally {
        runCatching { retriever.release() }
    }
}

@Composable
internal fun FullscreenImageDialog(path: String, onDismiss: () -> Unit, onShare: (() -> Unit)? = null, onSave: (() -> Unit)? = null) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { decodeScaledBitmap(path, 2560) }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            val image = bitmap
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (image == null) {
                    CircularProgressIndicator(color = Color.White)
                } else {
                    var zoom by remember(image) { mutableFloatStateOf(1f) }
                    var pan by remember(image) { mutableStateOf(Offset.Zero) }
                    var viewport by remember { mutableStateOf(IntSize.Zero) }
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxSize().clipToBounds().onSizeChanged { viewport = it }.pointerInput(image) {
                            detectTransformGestures { centroid, motion, scale, _ ->
                                if (viewport.width <= 0 || viewport.height <= 0 || !scale.isFinite()) return@detectTransformGestures
                                val previous = zoom
                                zoom = (zoom * scale).coerceIn(1f, 8f)
                                val center = Offset(viewport.width / 2f, viewport.height / 2f)
                                val proposed = (pan - (centroid - center)) * (zoom / previous) + (centroid - center) + motion
                                val fit = minOf(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
                                val maxX = ((image.width * fit * zoom - viewport.width) / 2f).coerceAtLeast(0f)
                                val maxY = ((image.height * fit * zoom - viewport.height) / 2f).coerceAtLeast(0f)
                                pan = Offset(proposed.x.coerceIn(-maxX, maxX), proposed.y.coerceIn(-maxY, maxY))
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            image.asImageBitmap(),
                            stringResource(R.string.image_result),
                            Modifier.fillMaxSize().graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = pan.x
                                translationY = pan.y
                                clip = true
                            },
                            contentScale = ContentScale.Fit,
                        )
                    }
                }
                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.45f), CircleShape),
                    ) {
                        Icon(Icons.Default.Close, stringResource(R.string.close), tint = Color.White)
                    }
                    Text(File(path).name, Modifier.weight(1f), color = Color.White,
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (onShare != null) IconButton(
                        onClick = onShare,
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.45f), CircleShape),
                    ) { Icon(Icons.Default.Share, stringResource(R.string.share_message), tint = Color.White) }
                    if (onSave != null) TextButton(onClick = onSave) { Text(stringResource(R.string.save_image), color = Color.White) }
                }
            }
        }
    }
}

@Composable
internal fun FullscreenVideoDialog(path: String, onDismiss: () -> Unit) {
    var playing by remember(path) { mutableStateOf(false) }
    var player by remember(path) { mutableStateOf<VideoView?>(null) }
    DisposableEffect(path) {
        onDispose {
            player?.stopPlayback()
            player = null
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AndroidView(factory = { ctx ->
                    VideoView(ctx).apply {
                        setVideoPath(path)
                        setOnPreparedListener { media ->
                            media.isLooping = true
                            media.setVolume(1f, 1f)
                            start()
                            playing = true
                        }
                        setOnErrorListener { _, _, _ ->
                            playing = false
                            true
                        }
                        setOnCompletionListener { playing = false }
                        player = this
                    }
                }, modifier = Modifier.fillMaxSize())
                FilledIconButton(
                    onClick = {
                        val view = player ?: return@FilledIconButton
                        if (view.isPlaying) {
                            view.pause()
                            playing = false
                        } else {
                            view.start()
                            playing = true
                        }
                    },
                    modifier = Modifier.size(64.dp),
                ) {
                    if (playing) Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.pause_video), Modifier.size(28.dp))
                    else Icon(Icons.Default.PlayArrow, stringResource(R.string.play_video), Modifier.size(28.dp))
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().navigationBarsPadding().padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                ) {
                    Icon(Icons.Default.Close, stringResource(R.string.close), tint = Color.White)
                }
            }
        }
    }
}
