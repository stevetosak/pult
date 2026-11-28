package net.tosak.pult.machines.actions

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.machines.Feature
import net.tosak.pult.machines.MachineScope

/** Opens a terminal Run of an Action; the Terminal Feature gives it. */
fun interface TerminalRuns {
    fun open(machine: MachineScope, action: MachineAction, values: Map<String, String>)
}

/**
 * The Actions tab (ADR 0007). [runs] holds the output Runs for the app's whole
 * process; [terminalRuns] opens a terminal Run, and is null in an app
 * without a Terminal Feature.
 */
class ActionsFeature(
    private val runs: OutputRuns,
    private val terminalRuns: TerminalRuns? = null,
) : Feature {
    override val id = "actions"
    override val title = "Actions"
    override val icon: ImageVector = Icons.Filled.PlayArrow

    @Composable
    override fun Content(machine: MachineScope) {
        val model = viewModel(key = "actions:${machine.machine.id}") {
            ActionsViewModel(machine.core, machine.machine.id, runs)
        }
        ActionsScreen(model, machine.machine.name) { request ->
            terminalRuns?.open(machine, request.action, request.values)
        }
    }
}
