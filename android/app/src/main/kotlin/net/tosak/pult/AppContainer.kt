package net.tosak.pult

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.tosak.pult.base.Panel
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.machines.MachinesPanel
import net.tosak.pult.machines.actions.ActionsFeature
import net.tosak.pult.machines.actions.OutputRuns
import net.tosak.pult.machines.terminal.EmulatorDisplay
import net.tosak.pult.machines.terminal.TerminalFeature
import net.tosak.pult.machines.terminal.Terminals

/**
 * What the app's parts share, made once per process (ADR 0006: own-code
 * wiring). The lists of Panels and Features are here, in one place.
 */
class AppContainer(context: Context) {
    private val _banner = MutableStateFlow<Banner?>(null)

    /** The banner to show over every screen; null when none. */
    val banner: StateFlow<Banner?> = _banner.asStateFlow()

    val lock = AppLock()

    val core: PultCore = PultCore.open(context.filesDir) { machineId, text ->
        _banner.value = Banner.parse(machineId, text)
    }

    /** The scope of the work that outlives a screen: the Runs and the Shells (ADR 0007). */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // The two Features call each other: a terminal Action opens a terminal Run,
    // and a terminal Run's Run again goes back through the Actions' form.
    private val terminal: TerminalFeature = TerminalFeature(
        Terminals(core, appScope, EmulatorDisplay.factory),
        runsAgain = { machineId, actionId, values -> actions.runAgain(machineId, actionId, values) },
    )
    private val actions: ActionsFeature = ActionsFeature(OutputRuns(core, appScope), terminalRuns = terminal)

    val panels: List<Panel> = listOf(
        MachinesPanel(core, features = listOf(actions, terminal)),
    )

    fun dismissBanner() {
        _banner.value = null
    }
}
