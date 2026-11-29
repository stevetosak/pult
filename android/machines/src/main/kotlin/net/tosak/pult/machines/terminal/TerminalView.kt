package net.tosak.pult.machines.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.tosak.pult.base.DestructiveTextButton
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.SecureScreen
import net.tosak.pult.base.TerminalColors
import net.tosak.pult.base.TerminalTheme

/**
 * A terminal with its extra keys and the Secret field, and a bar when it
 * ended. Screenshots are blocked while it shows (ADR 0007).
 */
@Composable
fun TerminalView(terminal: OpenTerminal, endedActions: @Composable () -> Unit, modifier: Modifier = Modifier) {
    SecureScreen()
    val state by terminal.state.collectAsStateWithLifecycle()
    TerminalTheme { TerminalColumn(terminal, state, endedActions, modifier) }
}

@Composable
private fun TerminalColumn(
    terminal: OpenTerminal,
    state: TerminalState,
    endedActions: @Composable () -> Unit,
    modifier: Modifier,
) {
    Column(modifier.fillMaxSize().background(TerminalColors.background).imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            terminal.display.Content(terminal, Modifier.fillMaxSize())
            if (state == TerminalState.Connecting) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
        when (val s = state) {
            TerminalState.Connecting -> Unit
            TerminalState.Open -> {
                ExtraKeys(terminal)
                SecretField(terminal)
            }
            is TerminalState.Ended -> EndBar(s, endedActions)
        }
    }
}

@Composable
private fun ExtraKeys(terminal: OpenTerminal) {
    val ctrl by terminal.ctrl.collectAsStateWithLifecycle()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilterChip(selected = ctrl, onClick = terminal::toggleCtrl, label = { Text("Ctrl") })
        ExtraKey.entries.forEach { key ->
            FilterChip(selected = false, onClick = { terminal.extraKey(key) }, label = { Text(key.label) })
        }
    }
}

/**
 * The Secret field: a password field that sends its text and Enter, then
 * clears. Its text is plain composition state, never saved with the screen.
 */
@Composable
private fun SecretField(terminal: OpenTerminal) {
    var text by remember { mutableStateOf("") }
    val send = {
        terminal.sendSecret(text)
        text = ""
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        placeholder = { Text("Secret, sent with Enter") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
        trailingIcon = {
            IconButton(onClick = send, enabled = text.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send the secret")
            }
        },
    )
}

@Composable
private fun EndBar(end: TerminalState.Ended, actions: @Composable () -> Unit) {
    val colors = LocalStateColors.current
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (text, color) = when {
            end.fault != null -> "ended: ${end.fault}" to colors.stop
            end.exitCode == 0 -> "exit 0" to colors.ok
            else -> "exit ${end.exitCode}" to colors.stop
        }
        Text(text, Modifier.weight(1f), color = color)
        actions()
    }
}

/** A close button that asks before it hangs up a terminal that goes on. */
@Composable
fun HangUpButton(terminal: OpenTerminal, what: String, onClose: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    IconButton(onClick = { if (terminal.running) ask = true else onClose() }) {
        Icon(Icons.Filled.Close, contentDescription = "Hang up")
    }
    if (ask) HangUpDialog(what, onHangUp = { ask = false; onClose() }, onCancel = { ask = false })
}

@Composable
fun HangUpDialog(what: String, onHangUp: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Hang up $what?") },
        text = { Text("The process on the Machine ends.") },
        confirmButton = { DestructiveTextButton(onClick = onHangUp) { Text("Hang up") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
