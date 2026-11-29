package net.tosak.pult.machines.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
                // The field opens on demand: Pult cannot see when the Machine asks for a password.
                var secret by remember(terminal) { mutableStateOf(false) }
                ExtraKeys(terminal, secret, onSecret = { secret = !secret })
                if (secret) SecretField(terminal, onSent = { secret = false })
            }
            is TerminalState.Ended -> EndBar(s, endedActions)
        }
    }
}

/** The keys a phone keyboard lacks, in one row that fits the width: Esc, Tab, Ctrl, the arrows, Secret. */
@Composable
private fun ExtraKeys(terminal: OpenTerminal, secret: Boolean, onSecret: () -> Unit) {
    val ctrl by terminal.ctrl.collectAsStateWithLifecycle()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val key = Modifier.weight(1f)
        Key(key, onClick = { terminal.extraKey(ExtraKey.ESC) }) { Text(ExtraKey.ESC.label) }
        Key(key, onClick = { terminal.extraKey(ExtraKey.TAB) }) { Text(ExtraKey.TAB.label) }
        Key(key, selected = ctrl, onClick = terminal::toggleCtrl) { Text("Ctrl") }
        ExtraKey.arrows.forEach { arrow -> Key(key, onClick = { terminal.extraKey(arrow) }) { Text(arrow.label) } }
        Key(key, selected = secret, onClick = onSecret) {
            Icon(Icons.Filled.Lock, contentDescription = "Secret", Modifier.size(18.dp))
        }
    }
}

/** One extra key; [selected] marks a key that stays on (Ctrl, an open Secret field). */
@Composable
private fun Key(modifier: Modifier, selected: Boolean = false, onClick: () -> Unit, label: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier.height(36.dp),
        shape = MaterialTheme.shapes.small,
        color = if (selected) colors.secondaryContainer else colors.surface,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface,
        border = BorderStroke(1.dp, colors.outline),
    ) {
        Box(contentAlignment = Alignment.Center) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) { label() }
        }
    }
}

/**
 * The Secret field: a password field that sends its text and Enter, then
 * closes. Its text is plain composition state, never saved with the screen.
 */
@Composable
private fun SecretField(terminal: OpenTerminal, onSent: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val send = {
        terminal.sendSecret(text)
        text = ""
        onSent()
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp).focusRequester(focus),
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

/** The bar of an ended terminal: how it ended, in its state color, and what can follow. */
@Composable
private fun EndBar(end: TerminalState.Ended, actions: @Composable () -> Unit) {
    val colors = LocalStateColors.current
    val ok = end.fault == null && end.exitCode == 0
    val text = when {
        end.fault != null -> "Ended · ${end.fault}"
        else -> "Ended · exit ${end.exitCode}"
    }
    val color = if (ok) colors.ok else colors.stop
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, contentDescription = null, tint = color)
        Text(text, Modifier.weight(1f), color = color, style = MaterialTheme.typography.titleSmall)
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
