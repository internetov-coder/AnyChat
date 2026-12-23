package com.anychat.app.nativeui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.anychat.app.nativeui.data.AccentPreference
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class NativePaletteTest {
    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance()
        val b = second.luminance()
        return (max(a, b) + .05f) / (min(a, b) + .05f)
    }

    @Test fun everyStaticPaletteKeepsTextLegibleInBothThemes() {
        for (accent in AccentPreference.entries) for (dark in listOf(false, true)) {
            val scheme = nativePalette(accent, dark)
            val roles = listOf(scheme.primary to scheme.onPrimary, scheme.secondary to scheme.onSecondary,
                scheme.tertiary to scheme.onTertiary, scheme.surface to scheme.onSurface,
                scheme.errorContainer to scheme.onErrorContainer, scheme.secondaryContainer to scheme.onSecondaryContainer)
            roles.forEach { (background, foreground) ->
                assertTrue("$accent/$dark: ${contrast(background, foreground)}", contrast(background, foreground) >= 4.5f)
            }
        }
    }

    @Test fun monochromeUsesNeutralPrimaryAndSurfaces() {
        for (dark in listOf(false, true)) {
            val scheme = nativePalette(AccentPreference.MONOCHROME, dark)
            listOf(scheme.primary, scheme.primaryContainer, scheme.surface, scheme.surfaceContainerHigh).forEach { color ->
                assertEquals(color.red, color.green, .001f)
                assertEquals(color.green, color.blue, .001f)
            }
        }
    }
}
