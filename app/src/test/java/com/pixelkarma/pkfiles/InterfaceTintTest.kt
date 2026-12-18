package com.pixelkarma.pkfiles

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceTintTest {
    @Test fun presetsKeepInterfaceTextLegible() {
        assertEquals(InterfaceTint.entries.size, InterfaceTint.entries.map { it.swatch }.toSet().size)
        InterfaceTint.entries.forEach { tint ->
            val colors = tint.colorScheme()
            assertContrast(tint, "settings", colors.onBackground, colors.background)
            assertContrast(tint, "file list", colors.onSurface, colors.surface)
            assertContrast(tint, "status and paths", colors.onSurfaceVariant, colors.surfaceVariant)
            assertContrast(tint, "selected names", colors.onPrimaryContainer, colors.primaryContainer)
            assertContrast(tint, "checkmark", colors.onPrimary, colors.primary)
        }
    }

    private fun assertContrast(tint: InterfaceTint, role: String, foreground: Color, background: Color) {
        val foregroundLuminance = foreground.luminance()
        val backgroundLuminance = background.luminance()
        val contrast = (maxOf(foregroundLuminance, backgroundLuminance) + .05f) /
            (minOf(foregroundLuminance, backgroundLuminance) + .05f)
        assertTrue("${tint.label} $role contrast was $contrast", contrast >= 4.5f)
    }
}
