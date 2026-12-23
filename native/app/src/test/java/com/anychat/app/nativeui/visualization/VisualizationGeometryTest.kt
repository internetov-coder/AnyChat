package com.anychat.app.nativeui.visualization

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class VisualizationGeometryTest {
    @Test fun mapFitsMarkersAcrossInternationalDateLine() {
        val points = listOf(Offset(.98f,.45f), Offset(.02f,.5f))
        val view = MapViewport.fit(points)
        assertTrue(view.zoom > 2)
        assertTrue(view.x < .1f || view.x > .9f)
        points.forEach { point ->
            val projected = view.project(point, 400f, 200f)
            assertTrue(projected.x in 0f..400f && projected.y in 0f..200f)
        }
    }

    @Test fun viewportClampsLatitudeAndWrapsLongitude() {
        val view = MapViewport(1.2f, -.5f, 2f).clamped(400f, 200f)
        assertEquals(.2f, view.x, .0001f)
        assertEquals(.25f, view.y, .0001f)
        assertEquals(.04f, mapDeltaX(.02f, .98f), .0001f)
    }

    @Test fun tickStepsAdaptToSmallAndLargeRanges() {
        assertEquals(2.0, plotTickStep(10.0, 5), .00001)
        assertTrue(plotTickStep(.00001, 5) in 0.000001..0.000005)
        assertTrue(plotTickStep(1_000_000.0, 5) >= 100_000)
    }

    @Test fun heatmapForegroundIsReadableOnExplicitColors() {
        listOf("#777777", "#2874CD", "#ECEFF4", "#193B74", "#0F8").forEach { raw ->
            val color = dataColor(raw)!!
            val foreground = dataForeground(color)
            val first = color.luminance(); val second = foreground.luminance()
            assertTrue((max(first,second)+.05f)/(min(first,second)+.05f) >= 4.5f)
        }
    }

    @Test fun mermaidFrontmatterDoesNotOverrideLocalRendererSettings() {
        val source = "---\nconfig:\n  theme: dark\n---\n%%{init: {\"securityLevel\": \"loose\"}}%%\nflowchart LR\nA --> B\nstyle A fill:#00ff88"
        val normalized = normalizeMermaid(source)
        assertTrue(normalized.startsWith("flowchart LR"))
        assertTrue(normalized.contains("style A fill:#00ff88"))
        assertFalse(normalized.contains("securityLevel"))
    }
}
