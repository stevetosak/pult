package net.tosak.pult.machines.terminal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.tosak.pult.bridge.Machine
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.machines.Feature
import net.tosak.pult.machines.MachineScope
import net.tosak.pult.machines.actions.RunsAgain
import net.tosak.pult.machines.actions.TerminalRuns

/**
 * The Terminal tab with the Machine's Shell, and the full screen of a
 * terminal Run over the tabs (ADR 0007). [terminals] holds both for the app's
 * process, so they go on when the tab or the Machine's screen closes; only a
 * hang-up ends them, and it asks first.
 */
class TerminalFeature(
    private val terminals: Terminals,
    private val runsAgain: RunsAgain? = null,
) : Feature, TerminalRuns {
    override val id = "terminal"
    override val title = "Terminal"

    override fun open(machine: MachineScope, action: MachineAction, values: Map<String, String>) {
        terminals.startRun(machine.machine.id, action, values)
    }

    @Composable
    override fun Content(machine: MachineScope) {
        val shell = shellOf(machine)
        if (shell == null) {
            Box(Modifier.fillMaxSize()) {
                Button(onClick = { terminals.shell(machine.machine.id) }, Modifier.align(Alignment.Center)) {
                    Text("Open a shell")
                }
            }
            return
        }
        TerminalView(shell, endedActions = {
            Button(onClick = {
                terminals.close(shell)
                terminals.shell(machine.machine.id)
            }) { Text("Open again") }
        })
    }

    /**
     * The Shell takes the whole screen while the keyboard is open, so it
     * shows more lines; Back closes the keyboard and the bars come back.
     */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    override fun wantsWholeScreen(machine: MachineScope): Boolean = shellOf(machine) != null && WindowInsets.isImeVisible

    /** The Shell's hang-up, in the title bar while a Shell is open. */
    @Composable
    override fun TitleActions(machine: MachineScope) {
        val shell = shellOf(machine) ?: return
        HangUpButton(shell, "the Shell") { terminals.close(shell) }
    }

    /** An open Shell and a terminal Run that goes on, for the Machine's row in the list. */
    @Composable
    override fun goingOn(machine: Machine): List<String> {
        val running by terminals.running.collectAsStateWithLifecycle(emptyList())
        return running.filter { it.machineId == machine.id }.map { t ->
            when (val kind = t.kind) {
                TerminalKind.Shell -> "Shell open"
                is TerminalKind.Run -> "Running: ${kind.action.action.title}"
            }
        }
    }

    @Composable
    private fun shellOf(machine: MachineScope): OpenTerminal? {
        val open by terminals.open.collectAsStateWithLifecycle()
        return open.lastOrNull { it.machineId == machine.machine.id && it.kind == TerminalKind.Shell }
    }

    @Composable
    override fun Overlay(machine: MachineScope) {
        val open by terminals.open.collectAsStateWithLifecycle()
        val run = open.lastOrNull { it.machineId == machine.machine.id && it.kind is TerminalKind.Run } ?: return
        val kind = run.kind as TerminalKind.Run
        val action = kind.action.action
        var askHangUp by remember(run) { mutableStateOf(false) }
        BackHandler { if (run.running) askHangUp = true else terminals.close(run) }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Header(action.title) { HangUpButton(run, action.title) { terminals.close(run) } }
                TerminalView(run, endedActions = {
                    if (runsAgain != null) {
                        TextButton(onClick = {
                            terminals.close(run)
                            runsAgain.runAgain(machine.machine.id, action.id, kind.values)
                        }) { Text("Run again") }
                    }
                    Button(onClick = { terminals.close(run) }) { Text("Close") }
                })
            }
        }
        if (askHangUp) {
            HangUpDialog(action.title, onHangUp = { askHangUp = false; terminals.close(run) }, onCancel = { askHangUp = false })
        }
    }

    @Composable
    private fun Header(title: String, close: @Composable () -> Unit) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            close()
        }
    }
}
