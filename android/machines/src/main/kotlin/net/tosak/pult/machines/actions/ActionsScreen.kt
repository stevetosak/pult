package net.tosak.pult.machines.actions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import net.tosak.pult.base.GroupHeading
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.base.PultIcons
import net.tosak.pult.base.groupedItems
import net.tosak.pult.bridge.PinState
import net.tosak.pult.bridge.Run

@Composable
fun ActionsScreen(model: ActionsViewModel, machineName: String, onTerminal: (TerminalRequest) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    // The Action file can change while the app is away; read it again when the tab shows again.
    LifecycleStartEffect(model) {
        model.shown()
        onStopOrDispose {}
    }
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
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = model::refresh, Modifier.fillMaxSize()) {
            if (state.showHistory) {
                BackHandler { model.showHistory(false) }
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

/** The space below the last group, so it does not touch the screen's edge. */
private val ListEnd = PaddingValues(bottom = 16.dp)

@Composable
private fun Actions(state: ActionsState, model: ActionsViewModel) {
    when (val list = state.list) {
        ActionList.Loading -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        is ActionList.Failed -> Message {
            Text(list.message, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = model::load) { Text("Retry") }
        }
        is ActionList.Loaded -> if (list.actions.isEmpty()) {
            Message { Text("The Machine's Action file lists no Actions.") }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = ListEnd) {
                state.groups.forEach { group ->
                    item(key = "group:${group.name}") {
                        if (group.name.isNotEmpty()) GroupHeading(group.name) else Spacer(Modifier.height(16.dp))
                    }
                    groupedItems(group.rows, key = { it.action.action.id }) { row, shapes ->
                        ActionRowItem(row, shapes, onTap = { model.tap(row.action) })
                    }
                }
            }
        }
    }
}

/** A message in place of a list; it scrolls, so a pull still refreshes. */
@Composable
private fun Message(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun ActionRowItem(row: ActionRow, shapes: ListItemShapes, onTap: () -> Unit) {
    val a = row.action.action
    val description: (@Composable () -> Unit)? =
        if (a.description.isEmpty()) null else { { Text(a.description, maxLines = 2) } }
    val mark: (@Composable () -> Unit)? =
        if (row.run == null && !a.isTerminal) null else { { RunMark(row) } }
    ListItem(
        onClick = onTap,
        shapes = shapes,
        supportingContent = description,
        trailingContent = mark,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(a.title, Modifier.weight(1f, fill = false))
            PinMark(row.action.state)
        }
    }
}

/**
 * The mark of an Action that waits for the Pin dialog, which its first tap
 * opens: new, or changed since the Operator confirmed it.
 */
@Composable
private fun PinMark(state: PinState) {
    val (text, meaning) = when (state) {
        PinState.Confirmed -> return
        PinState.New -> "new" to "New: confirm before it runs"
        PinState.Changed -> "changed" to "Changed: confirm before it runs"
    }
    val warn = LocalStateColors.current.warn
    Surface(
        Modifier.semantics { contentDescription = meaning },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, warn),
    ) {
        Text(text, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelSmall, color = warn)
    }
}

/**
 * The trailing mark of a row: a Run the app holds goes on, or it ended and is
 * not seen yet; else a terminal Action's icon.
 */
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
        row.action.action.isTerminal -> Icon(
            PultIcons.Terminal,
            contentDescription = "Opens a terminal",
            Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
        state.historyError != null -> Message {
            Text(state.historyError, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = model::loadHistory) { Text("Retry") }
        }
        history == null -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        else -> {
            val titles = (state.list as? ActionList.Loaded)?.actions.orEmpty().associate { it.action.id to it.action.title }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = ListEnd) {
                item(key = "heading") { GroupHeading("History") }
                if (history.isEmpty()) {
                    item(key = "empty") { Text("No Runs yet.", Modifier.padding(24.dp)) }
                }
                groupedItems(history, key = { it.id }) { run, shapes ->
                    HistoryRow(
                        run,
                        titles[run.action] ?: run.action,
                        shapes,
                        onOpen = { model.openRun(run) },
                        onRunAgain = { model.runAgain(run) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(run: Run, title: String, shapes: ListItemShapes, onOpen: () -> Unit, onRunAgain: () -> Unit) {
    val colors = LocalStateColors.current
    ListItem(
        onClick = onOpen,
        shapes = shapes,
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
