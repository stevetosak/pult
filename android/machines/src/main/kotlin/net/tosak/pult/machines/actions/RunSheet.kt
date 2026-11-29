package net.tosak.pult.machines.actions

import android.content.ClipData
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.bridge.Param

/** The Run sheet (ADR 0007): the form, the confirm step, then the output. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunSheet(sheet: Sheet, machineName: String, model: ActionsViewModel) {
    ModalBottomSheet(onDismissRequest = model::closeSheet) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (sheet) {
                is Sheet.Form -> if (sheet.confirming) Confirm(sheet, machineName, model) else Form(sheet, model)
                is Sheet.Output -> Output(sheet.run, onStop = model::stop, onRunAgain = model::runShownAgain, onClose = model::closeSheet)
            }
        }
    }
}

@Composable
private fun Form(form: Sheet.Form, model: ActionsViewModel) {
    val a = form.action.action
    Text(a.title, style = MaterialTheme.typography.titleLarge)
    if (a.description.isNotEmpty()) Text(a.description, style = MaterialTheme.typography.bodyMedium)
    a.params.forEach { p ->
        ParamField(p, form.values[p.name].orEmpty(), form.faults[p.name]) { model.onValue(p.name, it) }
    }
    form.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(onClick = model::submit, modifier = Modifier.fillMaxWidth()) {
        Text(if (a.confirm) "Next" else "Run")
    }
}

@Composable
private fun ParamField(p: Param, value: String, fault: String?, onValue: (String) -> Unit) {
    val label = p.title.ifEmpty { p.name }
    when (p.type) {
        "bool" -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(checked = value == "true", onCheckedChange = { onValue(it.toString()) })
        }
        "choice" -> Column {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                p.options.forEach { o -> FilterChip(selected = value == o, onClick = { onValue(o) }, label = { Text(o) }) }
            }
        }
        else -> OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(label) },
            singleLine = true,
            isError = fault != null,
            supportingText = (fault ?: hint(p))?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = if (p.type == "int") KeyboardType.Number else KeyboardType.Text),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    // A bool or choice fault: the Core's message under the field.
    if (fault != null && (p.type == "bool" || p.type == "choice")) Text(fault, color = MaterialTheme.colorScheme.error)
}

private fun hint(p: Param): String? = when {
    p.type == "int" && p.min != null && p.max != null -> "${p.min} to ${p.max}"
    p.type == "string" && p.max != null -> "at most ${p.max} characters"
    else -> null
}

@Composable
private fun Confirm(form: Sheet.Form, machineName: String, model: ActionsViewModel) {
    val a = form.action.action
    Text("Run ${a.title} on $machineName?", style = MaterialTheme.typography.titleLarge)
    a.params.forEach { p -> Text("${p.title.ifEmpty { p.name }}: ${form.values[p.name].orEmpty()}", style = MonoStyle) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        TextButton(onClick = model::back) { Text(if (a.params.isEmpty()) "Cancel" else "Back") }
        Button(onClick = model::submit) { Text("Run") }
    }
}

@Composable
private fun ColumnScope.Output(run: OutputRun, onStop: () -> Unit, onRunAgain: () -> Unit, onClose: () -> Unit) {
    val output by run.output.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    val stderrColor = LocalStateColors.current.stop
    LaunchedEffect(output.segments) { scroll.animateScrollTo(scroll.maxValue) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(run.action.action.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        when (val end = output.end) {
            null -> {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                TextButton(onClick = onStop) { Text("Stop") }
            }
            else -> EndText(end)
        }
    }
    if (run.values.isNotEmpty()) {
        Text(run.values.entries.joinToString("  ") { "${it.key}=${it.value}" }, style = MaterialTheme.typography.bodySmall)
    }
    // The block takes the height of its text, up to a limit, then scrolls.
    SelectionContainer {
        Text(
            buildAnnotatedString {
                output.segments.forEach { s -> if (s.stderr) withStyle(SpanStyle(color = stderrColor)) { append(s.text) } else append(s.text) }
                if (output.segments.isEmpty() && output.end != null) append("(no output)")
            },
            style = MonoStyle,
            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(scroll),
        )
    }
    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (output.segments.isNotEmpty()) CopyButton(run.action.action.title, output.text)
        if (output.end != null) {
            TextButton(onClick = onRunAgain) { Text("Run again") }
            Button(onClick = onClose) { Text("Close") }
        }
    }
}

/** Copies the output as plain text; Android shows that it was copied. */
@Composable
private fun CopyButton(label: String, text: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    TextButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text))) } }) {
        Text("Copy")
    }
}
