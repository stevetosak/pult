package net.tosak.pult.base

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * The tosak design system's default theme (ADR 0006): its token values,
 * converted from oklch to sRGB, as a Material 3 color scheme. The light scheme
 * is the landing page's; the dark one keeps the hues with paper and ink
 * swapped. Every slot of both schemes is set, so no color of Material's
 * baseline scheme shows.
 */
private object Tokens {
    val paper = Color(0xFFE3E7EA) // --color-paper   oklch(0.925 0.006 250)
    val paper2 = Color(0xFFEEF0F3) // --color-paper-2 oklch(0.955 0.004 250)
    val paper3 = Color(0xFFD7DBDF) // --color-paper-3 oklch(0.89 0.007 250)
    val ink = Color(0xFF151B21) // --color-ink     oklch(0.22 0.015 250)
    val ink2 = Color(0xFF323940) // --color-ink-2   oklch(0.34 0.015 250)
    val muted = Color(0xFF4F565E) // --color-muted   oklch(0.45 0.015 250)
    val rule = Color(0xFFBABEC3) // --color-rule    oklch(0.8 0.008 250)
    val accent = Color(0xFFE93D95) // --color-accent  oklch(0.64 0.22 354)
    val ok = Color(0xFF3EB268) // --color-ok      oklch(0.68 0.15 152)
    val warn = Color(0xFFF2B036) // --color-warn    oklch(0.8 0.15 78)
    val stop = Color(0xFFDE3F25) // --color-stop    oklch(0.6 0.2 32)
}

/**
 * The accent and the state tokens as text: the same hue and chroma at another
 * lightness, so that small text reaches 4.5:1 on the scheme's surface (paper-2
 * in light, ink-2 in dark). The tokens stay for fills. Warn on ink-2 is 6.2:1
 * already, so the dark scheme keeps the token.
 */
private object TextTokens {
    val accentOnPaper = Color(0xFFC50677) // oklch(0.54 0.22 354)
    val okOnPaper = Color(0xFF007731) // oklch(0.49 0.15 152)
    val warnOnPaper = Color(0xFF935700) // oklch(0.51 0.15 78)
    val stopOnPaper = Color(0xFFC52201) // oklch(0.53 0.2 32)
    val accentOnInk = Color(0xFFFF76C7) // oklch(0.8 0.22 354), clipped to sRGB
    val okOnInk = Color(0xFF49BC71) // oklch(0.71 0.15 152)
    val stopOnInk = Color(0xFFFF8466) // oklch(0.8 0.2 32), clipped to sRGB
}

internal val LightScheme = lightColorScheme(
    primary = TextTokens.accentOnPaper,
    onPrimary = Tokens.paper2,
    primaryContainer = Tokens.accent,
    onPrimaryContainer = Tokens.ink,
    inversePrimary = Tokens.accent,
    secondary = Tokens.ink2,
    onSecondary = Tokens.paper2,
    secondaryContainer = Tokens.paper3,
    onSecondaryContainer = Tokens.ink,
    tertiary = Tokens.ink2,
    onTertiary = Tokens.paper2,
    tertiaryContainer = Tokens.paper3,
    onTertiaryContainer = Tokens.ink,
    background = Tokens.paper,
    onBackground = Tokens.ink,
    surface = Tokens.paper2,
    onSurface = Tokens.ink,
    surfaceVariant = Tokens.paper3,
    onSurfaceVariant = Tokens.muted,
    surfaceTint = Tokens.paper2,
    inverseSurface = Tokens.ink,
    inverseOnSurface = Tokens.paper2,
    error = TextTokens.stopOnPaper,
    onError = Tokens.paper2,
    errorContainer = lerp(Tokens.paper2, Tokens.stop, 0.2f),
    onErrorContainer = Tokens.ink,
    outline = Tokens.rule,
    outlineVariant = Tokens.paper3,
    scrim = Tokens.ink,
    surfaceBright = Tokens.paper2,
    surfaceContainer = Tokens.paper2,
    surfaceContainerHigh = Tokens.paper2,
    surfaceContainerHighest = Tokens.paper3,
    surfaceContainerLow = Tokens.paper2,
    surfaceContainerLowest = Tokens.paper2,
    surfaceDim = Tokens.paper3,
    primaryFixed = Fixed.primary,
    primaryFixedDim = Fixed.primaryDim,
    onPrimaryFixed = Fixed.on,
    onPrimaryFixedVariant = Fixed.onVariant,
    secondaryFixed = Fixed.neutral,
    secondaryFixedDim = Fixed.neutralDim,
    onSecondaryFixed = Fixed.on,
    onSecondaryFixedVariant = Fixed.onVariant,
    tertiaryFixed = Fixed.neutral,
    tertiaryFixedDim = Fixed.neutralDim,
    onTertiaryFixed = Fixed.on,
    onTertiaryFixedVariant = Fixed.onVariant,
)

internal val DarkScheme = darkColorScheme(
    primary = TextTokens.accentOnInk,
    onPrimary = Tokens.ink,
    primaryContainer = Tokens.accent,
    onPrimaryContainer = Tokens.ink,
    inversePrimary = TextTokens.accentOnPaper,
    secondary = Tokens.paper3,
    onSecondary = Tokens.ink,
    secondaryContainer = Tokens.muted,
    onSecondaryContainer = Tokens.paper,
    tertiary = Tokens.paper3,
    onTertiary = Tokens.ink,
    tertiaryContainer = Tokens.muted,
    onTertiaryContainer = Tokens.paper,
    background = Tokens.ink,
    onBackground = Tokens.paper,
    surface = Tokens.ink2,
    onSurface = Tokens.paper,
    surfaceVariant = Tokens.ink2,
    onSurfaceVariant = Tokens.rule,
    surfaceTint = Tokens.ink2,
    inverseSurface = Tokens.paper,
    inverseOnSurface = Tokens.ink,
    error = TextTokens.stopOnInk,
    onError = Tokens.ink,
    errorContainer = lerp(Tokens.ink2, Tokens.stop, 0.3f),
    onErrorContainer = Tokens.paper,
    outline = Tokens.muted,
    outlineVariant = Tokens.muted,
    scrim = Tokens.ink,
    surfaceBright = Tokens.muted,
    surfaceContainer = Tokens.ink2,
    surfaceContainerHigh = Tokens.ink2,
    surfaceContainerHighest = Tokens.muted,
    surfaceContainerLow = Tokens.ink2,
    surfaceContainerLowest = Tokens.ink,
    surfaceDim = Tokens.ink,
    primaryFixed = Fixed.primary,
    primaryFixedDim = Fixed.primaryDim,
    onPrimaryFixed = Fixed.on,
    onPrimaryFixedVariant = Fixed.onVariant,
    secondaryFixed = Fixed.neutral,
    secondaryFixedDim = Fixed.neutralDim,
    onSecondaryFixed = Fixed.on,
    onSecondaryFixedVariant = Fixed.onVariant,
    tertiaryFixed = Fixed.neutral,
    tertiaryFixedDim = Fixed.neutralDim,
    onTertiaryFixed = Fixed.on,
    onTertiaryFixedVariant = Fixed.onVariant,
)

/** The fixed slots, the same in light and dark. */
private object Fixed {
    val primary = Tokens.accent
    val primaryDim = TextTokens.accentOnPaper
    val neutral = Tokens.paper3
    val neutralDim = Tokens.rule
    val on = Tokens.ink
    val onVariant = Tokens.ink2
}

/** The colors for states, as text on a surface; Material 3 has no slots for them. */
@Immutable
data class StateColors(val ok: Color, val warn: Color, val stop: Color)

internal val LightStates = StateColors(ok = TextTokens.okOnPaper, warn = TextTokens.warnOnPaper, stop = TextTokens.stopOnPaper)
internal val DarkStates = StateColors(ok = TextTokens.okOnInk, warn = Tokens.warn, stop = TextTokens.stopOnInk)

val LocalStateColors = staticCompositionLocalOf { LightStates }

/** The terminal's own dark colors, whatever the system setting (ADR 0006). */
object TerminalColors {
    val background: Color = Tokens.ink
    val foreground: Color = Tokens.paper
}

private fun variable(resId: Int, weight: Int) =
    Font(resId, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

/** Rethink Sans for text (OFL, assets/licenses). */
val TextFamily = FontFamily(
    variable(R.font.rethink_sans, 400),
    variable(R.font.rethink_sans, 500),
    variable(R.font.rethink_sans, 600),
    variable(R.font.rethink_sans, 700),
)

/** Spline Sans Mono for commands, output and fingerprints (OFL, assets/licenses). */
val MonoFamily = FontFamily(
    variable(R.font.spline_sans_mono, 400),
    variable(R.font.spline_sans_mono, 600),
)

/** The style of a command, its output and a fingerprint. */
val MonoStyle = TextStyle(fontFamily = MonoFamily)

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.text() = copy(fontFamily = TextFamily)
    return Typography(
        displayLarge = base.displayLarge.text(), displayMedium = base.displayMedium.text(), displaySmall = base.displaySmall.text(),
        headlineLarge = base.headlineLarge.text(), headlineMedium = base.headlineMedium.text(), headlineSmall = base.headlineSmall.text(),
        titleLarge = base.titleLarge.text(), titleMedium = base.titleMedium.text(), titleSmall = base.titleSmall.text(),
        bodyLarge = base.bodyLarge.text(), bodyMedium = base.bodyMedium.text(), bodySmall = base.bodySmall.text(),
        labelLarge = base.labelLarge.text(), labelMedium = base.labelMedium.text(), labelSmall = base.labelSmall.text(),
    )
}

/** Pult's theme; the system setting chooses light or dark. */
@Composable
fun PultTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStateColors provides if (dark) DarkStates else LightStates) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, typography = typography(), content = content)
    }
}

/**
 * The dark scheme for what sits on a terminal (its extra keys, the Secret
 * field, its end bar), so that it reads on the terminal's ink whatever the
 * system setting.
 */
@Composable
fun TerminalTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStateColors provides DarkStates) {
        MaterialTheme(colorScheme = DarkScheme, typography = MaterialTheme.typography, content = content)
    }
}
