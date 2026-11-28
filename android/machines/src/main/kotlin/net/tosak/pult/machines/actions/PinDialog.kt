package net.tosak.pult.machines.actions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.PinState

/**
 * The Pin dialog (ADR 0007): a new Action whole, a changed one with each
 * changed field marked and its lines diffed against the confirmed Action.
 */
@Composable
fun PinDialog(action: MachineAction, machineName: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val changed = action.state == PinState.Changed
    val fields = remember(action) { pinView(action.action, action.confirmed.takeIf { changed }) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (changed) "This Action changed" else "A new Action") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (changed) {
                        "$machineName changed this Action since you confirmed it. Check the marked lines before it runs."
                    } else {
                        "$machineName lists this Action for the first time. Check it before it runs."
                    },
                )
                fields.forEach { PinFieldView(it, marked = changed) }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Confirm") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun PinFieldView(field: PinField, marked: Boolean) {
    val colors = LocalStateColors.current
    Column(Modifier.fillMaxWidth()) {
        Text(
            if (marked && field.changed) "${field.name} · changed" else field.name,
            style = MaterialTheme.typography.labelMedium,
            color = if (marked && field.changed) colors.warn else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        field.lines.forEach { line ->
            when (line.change) {
                DiffLine.Change.Same -> Text("  ${line.text}", style = MonoStyle)
                DiffLine.Change.Removed -> Text(
                    "- ${line.text}",
                    style = MonoStyle.copy(textDecoration = TextDecoration.LineThrough),
                    color = colors.stop,
                    modifier = Modifier.fillMaxWidth().background(colors.stop.copy(alpha = 0.12f)).padding(horizontal = 2.dp),
                )
                DiffLine.Change.Added -> Text(
                    "+ ${line.text}",
                    style = MonoStyle,
                    color = colors.ok,
                    modifier = Modifier.fillMaxWidth().background(colors.ok.copy(alpha = 0.12f)).padding(horizontal = 2.dp),
                )
            }
        }
    }
}
