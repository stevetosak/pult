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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * The tosak design system's default theme (ADR 0006): its token values,
 * converted from oklch to sRGB, as a Material 3 color scheme. The light scheme
 * is the landing page's; the dark one keeps the hues with paper and ink
 * swapped.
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

private val lightScheme = lightColorScheme(
    primary = Tokens.accent,
    onPrimary = Tokens.ink,
    secondary = Tokens.ink2,
    onSecondary = Tokens.paper2,
    background = Tokens.paper,
    onBackground = Tokens.ink,
    surface = Tokens.paper2,
    onSurface = Tokens.ink,
    surfaceVariant = Tokens.paper3,
    onSurfaceVariant = Tokens.muted,
    surfaceContainer = Tokens.paper3,
    outline = Tokens.rule,
    error = Tokens.stop,
    onError = Tokens.paper2,
)

private val darkScheme = darkColorScheme(
    primary = Tokens.accent,
    onPrimary = Tokens.ink,
    secondary = Tokens.paper3,
    onSecondary = Tokens.ink,
    background = Tokens.ink,
    onBackground = Tokens.paper,
    surface = Tokens.ink2,
    onSurface = Tokens.paper,
    surfaceVariant = Tokens.ink2,
    onSurfaceVariant = Tokens.rule,
    surfaceContainer = Tokens.ink2,
    outline = Tokens.muted,
    error = Tokens.stop,
    onError = Tokens.ink,
)

/** The terminal's own dark scheme, whatever the system setting (ADR 0006). */
object TerminalColors {
    val background: Color = Tokens.ink
    val foreground: Color = Tokens.paper
}

/** The colors for states, which Material 3 has no slots for. */
@Immutable
data class StateColors(val ok: Color, val warn: Color, val stop: Color)

val LocalStateColors = staticCompositionLocalOf { StateColors(Tokens.ok, Tokens.warn, Tokens.stop) }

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
    CompositionLocalProvider(LocalStateColors provides StateColors(Tokens.ok, Tokens.warn, Tokens.stop)) {
        MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, typography = typography(), content = content)
    }
}
