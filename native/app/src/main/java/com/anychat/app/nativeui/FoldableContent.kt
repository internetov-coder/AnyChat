package com.anychat.app.nativeui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

@Composable
internal fun FoldableContent(
    streaming: Boolean,
    modifier: Modifier = Modifier,
    fadeColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var foldable by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val foldThreshold = with(density) { 300.dp.roundToPx() }
    val collapsedHeight = with(density) { 230.dp.roundToPx() }
    val fadeHeight = with(density) { 42.dp.toPx() }
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().clipToBounds().drawWithContent {
                drawContent()
                if (foldable && !expanded) {
                    drawRect(
                        brush = Brush.verticalGradient(listOf(Color.Transparent, fadeColor), startY = size.height - fadeHeight, endY = size.height),
                        topLeft = Offset(0f, size.height - fadeHeight),
                        size = Size(size.width, fadeHeight),
                    )
                }
            }.layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = Constraints.Infinity))
                val canFold = !streaming && placeable.height > foldThreshold
                if (foldable != canFold) foldable = canFold
                val height = if (canFold && !expanded) collapsedHeight else placeable.height
                layout(placeable.width, height.coerceAtMost(constraints.maxHeight)) { placeable.place(0, 0) }
            },
        ) { content() }
        if (foldable) {
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.Center) {
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text(stringResource(if (expanded) R.string.collapse_text else R.string.expand_text), style = MaterialTheme.typography.labelLarge)
                    Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp).rotate(if (expanded) 180f else 0f))
                }
            }
        }
    }
}
