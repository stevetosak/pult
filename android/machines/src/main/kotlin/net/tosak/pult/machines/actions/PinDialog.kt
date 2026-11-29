package net.tosak.pult.machines.actions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.PinState

/**
 * The Pin dialog (ADR 0007): a new Action whole, a changed one with its
 * changed fields first and their lines diffed against the confirmed Action.
 * It takes the whole screen, so that a script wraps as little as it can and
 * never scrolls sideways, where a change could hide.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinDialog(action: MachineAction, machineName: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val changed = action.state == PinState.Changed
    val fields = remember(action) { pinView(action.action, action.confirmed.takeIf { changed }) }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (changed) "This Action changed" else "A new Action") },
                    navigationIcon = {
                        IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
                    },
                    actions = { TextButton(onClick = onConfirm) { Text("Confirm") } },
                )
            },
        ) { padding ->
            Column(
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    if (changed) {
                        "$machineName changed this Action since you confirmed it. Check the marked lines before it runs."
                    } else {
                        "$machineName lists this Action for the first time. Check it before it runs."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                fields.forEach { PinFieldView(it, marked = changed) }
            }
        }
    }
}

@Composable
private fun PinFieldView(field: PinField, marked: Boolean) {
    val warn = marked && field.changed
    val numberWidth = field.lines.maxOf { it.number }.toString().length
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            if (warn) "${field.name} · changed" else field.name,
            style = MaterialTheme.typography.labelMedium,
            color = if (warn) LocalStateColors.current.warn else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        field.lines.forEach { line ->
            PinLine(line, style = if (field.script) ScriptStyle else MaterialTheme.typography.bodyLarge,
                numberWidth = numberWidth.takeIf { field.script }, marked = marked)
        }
    }
}

/**
 * One line of a field: its number when [numberWidth] is given, a "−" or "+"
 * when the dialog is [marked], then its text. A changed line has a light
 * background in its state colour and its changed words a stronger one; the
 * text keeps the surface's colour, so a removed line reads as well as an
 * added one.
 */
@Composable
private fun PinLine(line: DiffLine, style: TextStyle, numberWidth: Int?, marked: Boolean) {
    val colors = LocalStateColors.current
    val tint = when (line.change) {
        Change.Same -> null
        Change.Removed -> colors.stop
        Change.Added -> colors.ok
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth()
            .then(if (tint != null) Modifier.background(tint.copy(alpha = LINE_ALPHA)) else Modifier)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (numberWidth != null) {
            Text(line.number.toString().padStart(numberWidth), style = MonoStyle, color = muted, modifier = Modifier.alignByBaseline())
        }
        if (marked) {
            Text(marker(line.change), style = MonoStyle, color = tint ?: muted, modifier = Modifier.alignByBaseline())
        }
        Text(withMarks(line, tint), style = style, modifier = Modifier.weight(1f).alignByBaseline())
    }
}

private fun marker(change: Change) = when (change) {
    Change.Same -> " "
    Change.Removed -> "−"
    Change.Added -> "+"
}

private fun withMarks(line: DiffLine, tint: Color?): AnnotatedString = buildAnnotatedString {
    append(line.text)
    if (tint != null) {
        line.marks.forEach { addStyle(SpanStyle(background = tint.copy(alpha = WORD_ALPHA)), it.first, it.last + 1) }
    }
}

/** A script line in mono; a part that wraps is indented by about two characters, so it does not read as a new line. */
private val ScriptStyle = MonoStyle.copy(textIndent = TextIndent(restLine = 1.2.em))

private const val LINE_ALPHA = 0.12f
private const val WORD_ALPHA = 0.30f
