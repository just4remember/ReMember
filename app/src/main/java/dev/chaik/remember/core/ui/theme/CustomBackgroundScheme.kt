package dev.chaik.remember.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils

internal fun contrastingContent(background: Color): Color =
    if (contrast(Color.White, background) >= contrast(Color.Black, background)) Color.White else Color.Black

internal fun customBackgroundScheme(background: Color, textColor: Color?, accentColor: Color?): ColorScheme {
    val foreground = contrastingContent(background)
    val dark = foreground == Color.White
    val opposite = if (dark) Color.Black else Color.White
    val base = accentScheme(background, dark)

    // У средних тонов смещаем карточки в сторону, которая повышает контраст текста.
    val towardText = contrast(foreground, blend(background, foreground, 0.20f)) >= 4.5
    val target = if (towardText) foreground else opposite
    fun surface(amount: Float) = blend(background, target, amount)
    val strongestSurface = surface(0.20f)
    val surfaces = listOf(background, surface(0.04f), surface(0.08f), surface(0.12f), surface(0.16f), strongestSurface)
    val text = textColor?.let { ensureContrast(it, foreground, surfaces, 4.5) } ?: foreground
    val primary = ensureContrast(accentColor ?: base.primary, foreground, surfaces, 4.5)
    val primaryContainer = blend(background, primary, 0.25f)
    val error = ensureContrast(base.error, foreground, surfaces, 4.5)
    return base.copy(
        background = background,
        onBackground = text,
        surface = background,
        onSurface = text,
        surfaceVariant = strongestSurface,
        onSurfaceVariant = ensureContrast(blend(text, background, 0.22f), foreground, surfaces, 4.5),
        surfaceContainerLowest = background,
        surfaceContainerLow = surface(0.04f),
        surfaceContainer = surface(0.08f),
        surfaceContainerHigh = surface(0.12f),
        surfaceContainerHighest = surface(0.16f),
        surfaceDim = if (target == Color.Black) strongestSurface else background,
        surfaceBright = if (target == Color.White) strongestSurface else background,
        surfaceTint = background,
        inverseSurface = foreground,
        inverseOnSurface = opposite,
        inversePrimary = ensureContrast(primary, opposite, listOf(foreground), 4.5),
        primary = primary,
        onPrimary = contrastingContent(primary),
        primaryContainer = primaryContainer,
        onPrimaryContainer = contrastingContent(primaryContainer),
        outline = ensureContrast(blend(background, foreground, 0.42f), foreground, surfaces, 3.0),
        outlineVariant = blend(background, foreground, 0.24f),
        error = error,
        onError = contrastingContent(error),
    )
}

private fun contrast(color: Color, background: Color): Double =
    ColorUtils.calculateContrast(color.toArgb(), background.toArgb())

private fun blend(from: Color, to: Color, amount: Float): Color =
    Color(ColorUtils.blendARGB(from.toArgb(), to.toArgb(), amount) or 0xFF000000.toInt())

private fun ensureContrast(color: Color, target: Color, surfaces: List<Color>, minimum: Double): Color {
    fun meetsContrast(candidate: Color) = surfaces.all { contrast(candidate, it) >= minimum }
    if (meetsContrast(color)) return color

    var low = 0f
    var high = 1f
    repeat(8) {
        val middle = (low + high) / 2
        if (meetsContrast(blend(color, target, middle))) high = middle else low = middle
    }
    return blend(color, target, high)
}
