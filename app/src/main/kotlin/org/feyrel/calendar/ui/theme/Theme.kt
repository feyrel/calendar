package org.feyrel.calendar.ui.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.prefs.AppFontSize
import org.feyrel.calendar.data.prefs.ThemePreference

/** No-op indication so taps do not leave extra white/grey press highlights across UI controls. */
object NoIndication : IndicationNodeFactory {
    private class EmptyNode : Modifier.Node()

    override fun create(interactionSource: InteractionSource): DelegatableNode = EmptyNode()

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = System.identityHashCode(this)
}

object CalendarTokens {
    val CornerSmall = 8.dp
    val CornerMedium = 12.dp
    val CornerSheet = 18.dp
    val HairlineWidth = 0.5.dp
    val ScreenHorizontalPadding = 16.dp
    val GridHorizontalPadding = 8.dp
    val MinTouchTarget = 48.dp
}

private val FlatShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(CalendarTokens.CornerSmall),
    medium = RoundedCornerShape(CalendarTokens.CornerMedium),
    large = RoundedCornerShape(CalendarTokens.CornerSheet),
    extraLarge = RoundedCornerShape(22.dp),
)

object TokenColors {
    val Date = Color(0xFF7AA2F7)
    val Time = Color(0xFF7DCFFF)
    val Duration = Color(0xFF73DACA)
    val Recurrence = Color(0xFFBB9AF7)
    val Reminder = Color(0xFFE0AF68)
    val Calendar = Color(0xFF9ECE6A)
    val Location = Color(0xFF2AC3DE)
    val Note = Color(0xFFC8D3F5)
    val Ambiguous = Color(0xFFFF9E64)
    val Error = Color(0xFFF7768E)
}

data class NamedColorPreset(
    val name: String,
    val argb: Long,
)

/** Independent palette for user calendars; never overwritten by app theme changes. */
val CalendarPaletteNamed: List<NamedColorPreset> = listOf(
    NamedColorPreset("Blue", 0xFF7AA2F7),
    NamedColorPreset("Green", 0xFF9ECE6A),
    NamedColorPreset("Purple", 0xFFBB9AF7),
    NamedColorPreset("Amber", 0xFFE0AF68),
    NamedColorPreset("Rose", 0xFFF7768E),
    NamedColorPreset("Teal", 0xFF73DACA),
    NamedColorPreset("Orange", 0xFFFF9E64),
    NamedColorPreset("Cyan", 0xFF7DCFFF),
    NamedColorPreset("Grey", CalendarRepository.DEFAULT_CALENDAR_COLOR),
)

val CalendarPalette: List<Long> = CalendarPaletteNamed.map { it.argb }

private const val Obsidian = 0xFF0E1116L
private const val DeepTeal = 0xFF0B1E22L
private const val Teal = 0xFF2DD4BFL
private const val Mint = 0xFFA7EDD6L
private const val SoftWhite = 0xFFF3F8F7L
private const val DarkTeal = 0xFF0F766EL
private const val Pine = 0xFF115E59L

internal fun defaultAccentArgb(dark: Boolean) = if (dark) Teal else DarkTeal
internal fun defaultBackgroundArgb(dark: Boolean) = if (dark) Obsidian else SoftWhite

val AccentPresets: List<NamedColorPreset> = listOf(
    NamedColorPreset("Teal", Teal),
    NamedColorPreset("Dark Teal", DarkTeal),
    NamedColorPreset("Sky", 0xFF8AB4F8),
    NamedColorPreset("Cobalt", 0xFF3B82F6),
    NamedColorPreset("Violet", 0xFFA78BFA),
    NamedColorPreset("Amber", 0xFFF59E0B),
    NamedColorPreset("Coral", 0xFFFB7185),
    NamedColorPreset("Grey", CalendarRepository.DEFAULT_CALENDAR_COLOR),
)

val DarkBackgroundPresets: List<NamedColorPreset> = listOf(
    NamedColorPreset("Obsidian", Obsidian),
    NamedColorPreset("Feyrel", DeepTeal),
    NamedColorPreset("Pure Black", 0xFF000000),
    NamedColorPreset("Slate", 0xFF141923),
    NamedColorPreset("Charcoal", 0xFF18181B),
    NamedColorPreset("Grey", 0xFF343740),
)

val LightBackgroundPresets: List<NamedColorPreset> = listOf(
    NamedColorPreset("Feyrel", SoftWhite),
    NamedColorPreset("Cloud", 0xFFF2F4F7),
    NamedColorPreset("Pure White", 0xFFFFFFFF),
    NamedColorPreset("Warm Paper", 0xFFF6EBDD),
    NamedColorPreset("Cool Mist", 0xFFE2EDF7),
    NamedColorPreset("Grey", 0xFFE7E7E7),
)

/** WCAG 2.1 contrast ratio between two colors (1.0..21.0). */
fun contrastRatio(a: Color, b: Color): Float {
    val l1 = a.luminance()
    val l2 = b.luminance()
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/** Parses `#RRGGBB` or `RRGGBB` hex strings into `0xFFRRGGBB` ARGB longs, or null if invalid. */
fun parseHexColorArgb(raw: String): Long? {
    val hex = raw.trim().removePrefix("#")
    if (hex.length != 6 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val rgb = hex.toLongOrNull(16) ?: return null
    return 0xFF000000L or rgb
}

fun formatHexColor(argb: Long): String = "#%06X".format(argb and 0xFFFFFFL)

/** Ensures an accent color achieves at least [minRatio] contrast against [background]. */
fun ensureReadableAccent(accent: Color, background: Color, minRatio: Float = 3.2f): Color {
    if (contrastRatio(accent, background) >= minRatio) return accent
    val target = if (contrastRatio(Color.White, background) > contrastRatio(Color.Black, background)) Color.White else Color.Black
    for (step in 1..10) {
        val candidate = lerp(accent, target, step * 0.08f)
        if (contrastRatio(candidate, background) >= minRatio) return candidate
    }
    return target
}

/**
 * Derives a unified Material 3 [ColorScheme] where selection and chip
 * containers all share the same theme accent, and foreground/surfaces automatically adapt to
 * custom background luminance for readable contrast.
 */
fun buildUnifiedColorScheme(
    isDark: Boolean,
    accentColor: Color = Color(defaultAccentArgb(isDark)),
    backgroundColor: Color = Color(defaultBackgroundArgb(isDark)),
): ColorScheme {
    val lightForeground = Color(0xFFE6EDF3)
    val darkForeground = Color(0xFF102322)
    val effectiveDark = contrastRatio(lightForeground, backgroundColor) >= contrastRatio(darkForeground, backgroundColor)
    val safeAccent = ensureReadableAccent(accentColor, backgroundColor)
    val branded = accentColor == Color(defaultAccentArgb(effectiveDark)) &&
        (backgroundColor == Color(defaultBackgroundArgb(effectiveDark)) || backgroundColor == Color(DeepTeal))
    val secondaryAccent = if (branded) Color(if (effectiveDark) Mint else Pine) else safeAccent
    val onAccent = if (contrastRatio(Color(DeepTeal), safeAccent) >= contrastRatio(Color.White, safeAccent)) {
        Color(DeepTeal)
    } else {
        Color.White
    }

    return if (effectiveDark) {
        val surface = Color.White.copy(alpha = 0.06f).compositeOver(backgroundColor)
        val surfaceVariant = Color.White.copy(alpha = 0.13f).compositeOver(backgroundColor)
        val accentContainer = lerp(backgroundColor, safeAccent, 0.24f)
        val onAccentContainer = if (branded) secondaryAccent else lerp(safeAccent, Color(0xFFFFFFFF), 0.72f)
        val outline = lightForeground.copy(alpha = 0.48f).compositeOver(backgroundColor)
        darkColorScheme(
            primary = safeAccent,
            onPrimary = onAccent,
            primaryContainer = accentContainer,
            onPrimaryContainer = onAccentContainer,
            secondary = secondaryAccent,
            surfaceTint = safeAccent,
            onSecondary = onAccent,
            secondaryContainer = accentContainer,
            onSecondaryContainer = onAccentContainer,
            tertiary = secondaryAccent,
            onTertiary = onAccent,
            background = backgroundColor,
            onBackground = Color(0xFFE6EDF3),
            surface = surface,
            onSurface = Color(0xFFE6EDF3),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = Color(0xFFA9B4C4),
            surfaceContainerLowest = backgroundColor,
            surfaceContainerLow = surface,
            surfaceContainer = surface,
            surfaceContainerHigh = surfaceVariant,
            surfaceContainerHighest = Color.White.copy(alpha = 0.18f).compositeOver(backgroundColor),
            outline = outline,
            outlineVariant = lightForeground.copy(alpha = 0.30f).compositeOver(backgroundColor),
            error = Color(0xFFFF7B72),
            onError = Color(0xFF330A08),
            errorContainer = Color(0xFF4C1614),
            onErrorContainer = Color(0xFFFFDAD6),
        )
    } else {
        val surface = lerp(backgroundColor, Color(0xFFFFFFFF), 0.65f)
        val surfaceVariant = darkForeground.copy(alpha = 0.12f).compositeOver(backgroundColor)
        val accentContainer = lerp(backgroundColor, safeAccent, 0.16f)
        val onAccentContainer = if (branded) secondaryAccent else lerp(safeAccent, Color(0xFF000000), 0.48f)
        val outline = darkForeground.copy(alpha = 0.52f).compositeOver(backgroundColor)
        lightColorScheme(
            primary = safeAccent,
            onPrimary = onAccent,
            primaryContainer = accentContainer,
            onPrimaryContainer = onAccentContainer,
            secondary = secondaryAccent,
            surfaceTint = safeAccent,
            onSecondary = onAccent,
            secondaryContainer = accentContainer,
            onSecondaryContainer = onAccentContainer,
            tertiary = secondaryAccent,
            onTertiary = onAccent,
            background = backgroundColor,
            onBackground = Color(0xFF102322),
            surface = surface,
            onSurface = Color(0xFF102322),
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = Color(0xFF475569),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = surface,
            surfaceContainer = surface,
            surfaceContainerHigh = surfaceVariant,
            surfaceContainerHighest = darkForeground.copy(alpha = 0.16f).compositeOver(backgroundColor),
            outline = outline,
            outlineVariant = darkForeground.copy(alpha = 0.30f).compositeOver(backgroundColor),
            error = Color(0xFFB91C1C),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFEE2E2),
            onErrorContainer = Color(0xFF7F1D1D),
        )
    }
}

@Composable
internal fun ThemePreference.usesDarkTheme(): Boolean = when (this) {
    ThemePreference.DARK -> true
    ThemePreference.LIGHT -> false
    ThemePreference.SYSTEM -> isSystemInDarkTheme()
}

private val LocalScaledDensity = staticCompositionLocalOf<Density?> { null }

/**
 * Re-applies the theme's scaled [LocalDensity] inside separate-window containers
 * such as [androidx.compose.material3.ModalBottomSheet] and [AlertDialog], whose
 * host ComposeView otherwise resets [LocalDensity] back to the system density.
 */
@Composable
fun ProvideAppDensity(content: @Composable () -> Unit) {
    val scaledDensity = LocalScaledDensity.current
    if (scaledDensity != null) {
        CompositionLocalProvider(LocalDensity provides scaledDensity, content = content)
    } else {
        content()
    }
}

@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = { ProvideAppDensity(confirmButton) },
        modifier = modifier,
        dismissButton = dismissButton?.let { { ProvideAppDensity(it) } },
        icon = icon?.let { { ProvideAppDensity(it) } },
        title = title?.let { { ProvideAppDensity(it) } },
        text = text?.let { { ProvideAppDensity(it) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeyrelCalendarTheme(
    preference: ThemePreference,
    accentColorArgb: Long? = null,
    backgroundColorArgb: Long? = null,
    fontSize: AppFontSize = AppFontSize.DEFAULT,
    content: @Composable () -> Unit,
) {
    val useDark = preference.usesDarkTheme()
    val systemDensity = LocalDensity.current
    val scaledDensity = remember(systemDensity, fontSize) {
        if (fontSize == AppFontSize.DEFAULT) systemDensity
        else Density(systemDensity.density, systemDensity.fontScale * fontSize.percent / 100f)
    }
    val colors = remember(useDark, accentColorArgb, backgroundColorArgb) {
        buildUnifiedColorScheme(
            isDark = useDark,
            accentColor = Color(accentColorArgb ?: defaultAccentArgb(useDark)),
            backgroundColor = Color(backgroundColorArgb ?: defaultBackgroundArgb(useDark)),
        )
    }
    MaterialTheme(
        colorScheme = colors,
        shapes = FlatShapes,
    ) {
        CompositionLocalProvider(
            LocalDensity provides scaledDensity,
            LocalScaledDensity provides scaledDensity,
            LocalRippleConfiguration provides null,
            LocalIndication provides NoIndication,
            content = content,
        )
    }
}
