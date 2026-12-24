package com.anychat.app.nativeui

import androidx.compose.foundation.combinedClickable

import android.content.Intent
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.anychat.app.nativeui.data.StoredAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat

@Composable
internal fun AttachmentStrip(files: List<StoredAttachment>, onRemove: ((String) -> Unit)? = null) {
    if (files.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        files.forEach { file -> key(file.id) { AttachmentCard(file, onRemove) } }
    }
}

@Composable
internal fun AttachmentCard(file: StoredAttachment, onRemove: ((String) -> Unit)? = null,
     modifier: Modifier = Modifier.widthIn(min = 126.dp, max = 224.dp), onLongClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val failed = stringResource(R.string.open_file_failed)
    val bitmap by produceState<android.graphics.Bitmap?>(null, file.path, file.kind) {
        value = if (file.kind != "image") null else withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 160) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    val open = {
            runCatching {
                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", File(file.path))
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, file.mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, null))
            }.onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
            Unit
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier,
    ) {
        Row(Modifier.combinedClickable(onClick = open, onLongClick = onLongClick,
            onLongClickLabel = if (onLongClick != null) stringResource(R.string.history_select) else null).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val image = bitmap
            if (image != null) Image(image.asImageBitmap(), null, Modifier.size(36.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
            else Icon(Icons.Default.List, stringResource(R.string.file_reference), Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(file.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatBytes(file.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onRemove != null) IconButton(onClick = { onRemove(file.id) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.remove_attachment), Modifier.size(18.dp))
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    return when {
        bytes >= 1024 * 1024 -> format.format(bytes / (1024.0 * 1024.0)) + " MB"
        bytes >= 1024 -> format.format(bytes / 1024.0) + " KB"
        else -> "$bytes B"
    }
}
