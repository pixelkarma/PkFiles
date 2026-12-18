package com.pixelkarma.pkfiles

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

internal enum class InterfaceTint(val label: String, val swatch: Color) {
    Mint("Mint", Color(0xff9cebb7)),
    Sky("Sky", Color(0xff9bd1ff)),
    Lavender("Lavender", Color(0xffc9bbff)),
    Rose("Rose", Color(0xffffb3ca)),
    Amber("Amber", Color(0xffffce86)),
    Slate("Slate", Color(0xffc2ceda));

    fun colorScheme(): ColorScheme {
        val base = Color(0xff101416)
        fun surface(tint: Float) = lerp(base, swatch, tint)

        return darkColorScheme(
            primary = swatch,
            onPrimary = base,
            primaryContainer = surface(.24f),
            onPrimaryContainer = swatch,
            inversePrimary = surface(.35f),
            secondary = lerp(swatch, Color(0xffdce1e5), .45f),
            onSecondary = base,
            secondaryContainer = surface(.19f),
            onSecondaryContainer = surface(.91f),
            background = surface(.025f),
            onBackground = surface(.96f),
            surface = surface(.055f),
            onSurface = surface(.96f),
            surfaceVariant = surface(.11f),
            onSurfaceVariant = lerp(Color(0xffaeb8bc), swatch, .16f),
            surfaceTint = swatch,
            surfaceContainerLowest = base,
            surfaceContainerLow = surface(.055f),
            surfaceContainer = surface(.10f),
            surfaceContainerHigh = surface(.14f),
            surfaceContainerHighest = surface(.19f),
            outline = surface(.53f),
            outlineVariant = surface(.22f),
            inverseSurface = surface(.94f),
            inverseOnSurface = base,
        )
    }
}
