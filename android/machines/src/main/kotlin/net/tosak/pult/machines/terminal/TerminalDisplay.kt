package net.tosak.pult.machines.terminal

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The keys of the extra row that a phone keyboard lacks; Ctrl is sticky and separate. */
enum class ExtraKey(val label: String) {
    ESC("Esc"),
    TAB("Tab"),
    LEFT("←"),
    UP("↑"),
    DOWN("↓"),
    RIGHT("→"),
    ;

    companion object {
        val arrows = listOf(LEFT, UP, DOWN, RIGHT)
    }
}

/**
 * The terminal component of one [OpenTerminal]: it draws the screen from the
 * output and turns keys into the bytes it passes to `onKeys`. It lives as long
 * as its terminal, so the screen survives a closed tab.
 */
interface TerminalDisplay {
    /** Output of the Machine; [data] is valid only during the call. Ignored after [close]. */
    fun show(data: ByteArray)

    fun key(key: ExtraKey, ctrl: Boolean)

    fun close()

    /** Draws the screen and takes the keyboard; [terminal]'s sticky Ctrl applies to the next key. */
    @Composable
    fun Content(terminal: OpenTerminal, modifier: Modifier)
}

fun interface TerminalDisplays {
    fun create(onKeys: (ByteArray) -> Unit, onResize: (rows: Int, cols: Int) -> Unit): TerminalDisplay
}
