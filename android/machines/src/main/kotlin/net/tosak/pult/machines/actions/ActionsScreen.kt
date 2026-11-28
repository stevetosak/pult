package net.tosak.pult.machines.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.bridge.PinState
import net.tosak.pult.bridge.Run

@Composable
fun ActionsScreen(model: ActionsViewModel, machineName: String, onTerminal: (TerminalRequest) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.terminal) {
        state.terminal?.let {
            onTerminal(it)
            model.terminalOpened()
        }
    }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            model.noticeShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !state.showHistory, onClick = { model.showHistory(false) }, label = { Text("Actions") })
                FilterChip(selected = state.showHistory, onClick = { model.showHistory(true) }, label = { Text("History") })
            }
            if (state.showHistory) {
                History(state, model)
            } else {
                Actions(state, model)
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    state.pin?.let { PinDialog(it.action, machineName, onConfirm = model::confirmPin, onCancel = model::cancelPin) }
    state.sheet?.let { RunSheet(it, machineName, model) }
}

@Composable
private fun Actions(state: ActionsState, model: ActionsViewModel) {
    when (val list = state.list) {
        ActionList.Loading -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        is ActionList.Failed -> Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(list.message, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = model::load) { Text("Retry") }
        }
        is ActionList.Loaded -> if (list.actions.isEmpty()) {
            Text("The Machine's Action file lists no Actions.", Modifier.padding(24.dp))
        } else {
            LazyColumn {
                state.groups.forEach { group ->
                    if (group.name.isNotEmpty()) {
                        item(key = "group:${group.name}") {
                            Text(
                                group.name,
                                Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    items(group.rows, key = { it.action.action.id }) { row -> ActionRowItem(row, onTap = { model.tap(row.action) }) }
                }
            }
        }
    }
}

@Composable
private fun ActionRowItem(row: ActionRow, onTap: () -> Unit) {
    val a = row.action.action
    ListItem(
        onClick = onTap,
        supportingContent = {
            when {
                row.action.state == PinState.New -> Text("New: confirm before it runs", color = LocalStateColors.current.warn)
                row.action.state == PinState.Changed -> Text("Changed: confirm before it runs", color = LocalStateColors.current.warn)
                a.description.isNotEmpty() -> Text(a.description, maxLines = 2)
            }
        },
        trailingContent = { RunMark(row) },
    ) {
        Text(a.title)
    }
}

/** The mark of a Run the app holds: it goes on, or it ended and is not seen yet. */
@Composable
private fun RunMark(row: ActionRow) {
    val run = row.run
    when {
        run != null -> {
            val output by run.output.collectAsStateWithLifecycle()
            when (val end = output.end) {
                null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else -> EndText(end)
            }
        }
        row.action.action.isTerminal -> Text("terminal", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun EndText(end: RunEnd) {
    val colors = LocalStateColors.current
    when (end) {
        is RunEnd.Exited -> Text("exit ${end.exitCode}", style = MonoStyle, color = if (end.exitCode == 0) colors.ok else colors.stop)
        is RunEnd.Faulted -> Text(end.message, style = MonoStyle, color = colors.stop)
        is RunEnd.Refused -> Text("refused", style = MonoStyle, color = colors.stop)
    }
}

@Composable
private fun History(state: ActionsState, model: ActionsViewModel) {
    val history = state.history
    when {
        state.historyError != null -> Column(Modifier.padding(24.dp)) {
            Text(state.historyError, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = model::loadHistory) { Text("Retry") }
        }
        history == null -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        history.isEmpty() -> Text("No Runs yet.", Modifier.padding(24.dp))
        else -> {
            val titles = (state.list as? ActionList.Loaded)?.actions.orEmpty().associate { it.action.id to it.action.title }
            LazyColumn {
                items(history, key = { it.id }) { run ->
                    HistoryRow(run, titles[run.action] ?: run.action, onRunAgain = { model.runAgain(run) })
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(run: Run, title: String, onRunAgain: () -> Unit) {
    val colors = LocalStateColors.current
    ListItem(
        supportingContent = {
            Column {
                if (run.params.isNotEmpty()) {
                    Text(run.params.entries.joinToString("  ") { "${it.key}=${it.value}" }, style = MonoStyle)
                }
                Text("${startText(run.start)} · ${durationText(run)}", style = MaterialTheme.typography.bodySmall)
            }
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                when {
                    run.running -> Text("running", style = MonoStyle)
                    run.fault.isNotEmpty() -> Text(run.fault, style = MonoStyle, color = colors.stop)
                    else -> Text("exit ${run.exitCode}", style = MonoStyle, color = if (run.exitCode == 0) colors.ok else colors.stop)
                }
                TextButton(onClick = onRunAgain) { Text("Run again") }
            }
        },
    ) {
        Text(title)
    }
}

private val startFormat = DateTimeFormatter.ofPattern("d MMM HH:mm:ss")

internal fun startText(start: String): String =
    runCatching { startFormat.format(Instant.parse(start).atZone(ZoneId.systemDefault())) }.getOrDefault(start)

internal fun durationText(run: Run): String {
    if (run.running) return "running"
    val s = run.durationMs / 1000
    return when {
        s < 1 -> "${run.durationMs} ms"
        s < 60 -> "$s s"
        else -> "${s / 60} min ${s % 60} s"
    }
}
