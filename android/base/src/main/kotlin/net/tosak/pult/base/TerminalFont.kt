package net.tosak.pult.base

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily

/**
 * The terminal's Typeface: Spline Sans Mono, then Symbols Nerd Font Mono for
 * the glyphs it lacks (the icons and powerline arrows of a shell prompt), then
 * the system's monospace. The symbol font is SymbolsNerdFontMono-Regular.ttf
 * of Nerd Fonts v3.5.1 (sha256 fe471e53…0df0e749; MIT, and the icon sets'
 * licences in assets/licenses). termlib shapes with this fallback chain and
 * scales a glyph that is wider than its cell into the cell.
 */
fun terminalTypeface(context: Context): Typeface {
    fun family(font: Int) = FontFamily.Builder(Font.Builder(context.resources, font).build()).build()
    return Typeface.CustomFallbackBuilder(family(R.font.spline_sans_mono))
        .addCustomFallback(family(R.font.symbols_nerd_font_mono))
        .setSystemFallback("monospace")
        .build()
}
