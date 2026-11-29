package net.tosak.pult.base

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private class Scheme(val name: String, val colors: ColorScheme, val baseline: ColorScheme, val states: StateColors)

    private val schemes = listOf(
        Scheme("light", LightScheme, lightColorScheme(), LightStates),
        Scheme("dark", DarkScheme, darkColorScheme(), DarkStates),
    )

    @Test
    fun everySlotComesFromTheTokens() {
        for (s in schemes) {
            val ours = slots(s.colors)
            val baseline = slots(s.baseline)
            assertTrue("found only ${ours.size} slots", ours.size >= 48)
            val unset = ours.filter { (slot, color) -> baseline[slot] == color }.keys
            assertEquals("${s.name}: slots left at Material's baseline", emptySet<String>(), unset)
        }
    }

    @Test
    fun textReadsOnItsSurface() {
        for (s in schemes) {
            val c = s.colors
            val text = mapOf(
                "onSurface" to c.onSurface,
                "onSurfaceVariant" to c.onSurfaceVariant,
                "primary" to c.primary,
                "error" to c.error,
                "ok" to s.states.ok,
                "warn" to s.states.warn,
                "stop" to s.states.stop,
            )
            val grounds = mapOf(
                "surface" to c.surface,
                "background" to c.background,
                "surfaceContainerLow" to c.surfaceContainerLow,
                "surfaceContainerHigh" to c.surfaceContainerHigh,
            )
            val pairs = text.flatMap { (t, fg) -> grounds.map { (g, bg) -> "$t on $g" to contrast(fg, bg) } } +
                listOf(
                    "onPrimary on primary" to contrast(c.onPrimary, c.primary),
                    "onPrimaryContainer on primaryContainer" to contrast(c.onPrimaryContainer, c.primaryContainer),
                    "onSecondaryContainer on secondaryContainer" to contrast(c.onSecondaryContainer, c.secondaryContainer),
                    "onError on error" to contrast(c.onError, c.error),
                    "inverseOnSurface on inverseSurface" to contrast(c.inverseOnSurface, c.inverseSurface),
                )
            val low = pairs.filter { it.second < 4.5 }.map { "${it.first} %.2f".format(it.second) }
            assertEquals("${s.name}: text under 4.5:1", emptyList<String>(), low)
        }
    }

    /** The color slots of a scheme by getter name; Color is an inline class, so each getter returns a long. */
    private fun slots(scheme: ColorScheme): Map<String, Long> =
        ColorScheme::class.java.methods
            .filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType == Long::class.javaPrimitiveType }
            .associate { it.name.substringBefore('-') to it.invoke(scheme) as Long }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }
}
