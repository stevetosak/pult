package net.tosak.pult.machines.terminal

import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.res.ResourcesCompat
import net.tosak.pult.base.R
import net.tosak.pult.base.TerminalColors
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory
import org.connectbot.terminal.VTermKey

/** The terminal component of connectbot/termlib (libvterm). */
class EmulatorDisplay private constructor(private val emulator: TerminalEmulator) : TerminalDisplay {
    @Volatile
    private var closed = false

    override fun show(data: ByteArray) {
        if (!closed) runCatching { emulator.writeInput(data) }
    }

    override fun key(key: ExtraKey, ctrl: Boolean) {
        if (closed) return
        emulator.dispatchKey(if (ctrl) VTERM_MOD_CTRL else 0, key.code)
    }

    override fun close() {
        closed = true
        emulator.close()
    }

    @Composable
    override fun Content(terminal: OpenTerminal, modifier: Modifier) {
        val context = LocalContext.current
        val typeface = remember { ResourcesCompat.getFont(context, R.font.spline_sans_mono) ?: Typeface.MONOSPACE }
        val modifiers = remember(terminal) { StickyCtrl(terminal) }
        Terminal(
            terminalEmulator = emulator,
            modifier = modifier,
            typeface = typeface,
            backgroundColor = TerminalColors.background,
            foregroundColor = TerminalColors.foreground,
            keyboardEnabled = true,
            modifierManager = modifiers,
        )
    }

    /** The extra keys' sticky Ctrl, for the keys the soft keyboard types. */
    private class StickyCtrl(private val terminal: OpenTerminal) : ModifierManager {
        override fun isCtrlActive() = terminal.ctrl.value
        override fun isAltActive() = false
        override fun isShiftActive() = false
        override fun clearTransients() = terminal.clearCtrl()
    }

    companion object {
        /** libvterm's VTERM_MOD_CTRL. */
        private const val VTERM_MOD_CTRL = 4

        private val ExtraKey.code: Int
            get() = when (this) {
                ExtraKey.ESC -> VTermKey.ESCAPE
                ExtraKey.TAB -> VTermKey.TAB
                ExtraKey.LEFT -> VTermKey.LEFT
                ExtraKey.DOWN -> VTermKey.DOWN
                ExtraKey.UP -> VTermKey.UP
                ExtraKey.RIGHT -> VTermKey.RIGHT
            }

        /**
         * Makes displays on the main thread's Looper, in the terminal's dark
         * scheme. termlib 0.3.15 keeps the default colors given to `create`
         * only for its first, empty frame and leaves libvterm's black and
         * white for the cells, so they are set again on the emulator.
         */
        val factory = TerminalDisplays { onKeys, onResize ->
            val emulator = TerminalEmulatorFactory.create(
                defaultForeground = TerminalColors.foreground,
                defaultBackground = TerminalColors.background,
                onKeyboardInput = onKeys,
                onResize = { onResize(it.rows, it.columns) },
            )
            emulator.setDefaultColors(TerminalColors.foreground.toArgb(), TerminalColors.background.toArgb())
            EmulatorDisplay(emulator)
        }
    }
}
