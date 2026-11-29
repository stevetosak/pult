package net.tosak.pult.machines.actions

import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import net.tosak.pult.base.PultIcons
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.machines.Feature
import net.tosak.pult.machines.MachineScope

/** Opens a terminal Run of an Action; the Terminal Feature gives it. */
fun interface TerminalRuns {
    fun open(machine: MachineScope, action: MachineAction, values: Map<String, String>)
}

/**
 * Runs an Action again through the Actions tab's form, pin and confirm steps;
 * the Actions Feature gives it, for a terminal Run's end bar.
 */
fun interface RunsAgain {
    fun runAgain(machineId: String, actionId: String, values: Map<String, String>)
}

/**
 * The Actions tab (ADR 0007). [runs] holds the output Runs for the app's whole
 * process; [terminalRuns] opens a terminal Run, and is null in an app
 * without a Terminal Feature.
 */
class ActionsFeature(
    private val runs: OutputRuns,
    private val terminalRuns: TerminalRuns? = null,
) : Feature, RunsAgain {
    override val id = "actions"
    override val title = "Actions"

    private data class Again(val machineId: String, val actionId: String, val values: Map<String, String>)

    /** A Run again asked from outside the tab; the tab takes it when it shows. */
    private val again = MutableStateFlow<Again?>(null)

    override fun runAgain(machineId: String, actionId: String, values: Map<String, String>) {
        again.value = Again(machineId, actionId, values)
    }

    @Composable
    override fun Content(machine: MachineScope) {
        val model = model(machine)
        val asked by again.collectAsStateWithLifecycle()
        LaunchedEffect(asked) {
            val a = asked?.takeIf { it.machineId == machine.machine.id } ?: return@LaunchedEffect
            again.compareAndSet(a, null)
            model.runAgain(a.actionId, a.values)
        }
        ActionsScreen(model, machine.machine.name) { request ->
            terminalRuns?.open(machine, request.action, request.values)
        }
    }

    /** History, as a toggle in the title bar; Back also leaves it. */
    @Composable
    override fun TitleActions(machine: MachineScope) {
        val model = model(machine)
        val state by model.state.collectAsStateWithLifecycle()
        IconToggleButton(checked = state.showHistory, onCheckedChange = model::showHistory) {
            Icon(PultIcons.History, contentDescription = "History")
        }
    }

    /** The tab's model; the title bar and the tab share it through its key. */
    @Composable
    private fun model(machine: MachineScope): ActionsViewModel =
        viewModel(key = "actions:${machine.machine.id}") { ActionsViewModel(machine.core, machine.machine.id, runs) }
}
