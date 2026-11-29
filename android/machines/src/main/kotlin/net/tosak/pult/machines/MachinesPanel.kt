package net.tosak.pult.machines

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.navigation
import net.tosak.pult.base.Panel
import net.tosak.pult.bridge.PultCore

/** The Machines Panel: the Machines, and a screen with Feature tabs for each. */
class MachinesPanel(
    private val core: PultCore,
    private val features: List<Feature>,
) : Panel {
    override val id = "machines"
    override val title = "Machines"
    override val icon: ImageVector = Icons.Filled.Build

    override fun NavGraphBuilder.graph(nav: NavController) {
        navigation(route = this@MachinesPanel.id, startDestination = Routes.LIST) {
            composable(Routes.LIST) {
                MachinesScreen(
                    viewModel { MachinesViewModel(core) },
                    features = features,
                    onAdd = { nav.navigate(Routes.ADD) },
                    onOpen = { nav.navigate(Routes.machine(it.id)) },
                )
            }
            composable(Routes.ADD) {
                MachineFormScreen(
                    viewModel { MachineFormViewModel(core) },
                    onBack = { nav.popBackStack() },
                    // The new Machine's screen connects and asks for its host key.
                    onSaved = { machineId ->
                        nav.navigate(Routes.machine(machineId)) { popUpTo(Routes.ADD) { inclusive = true } }
                    },
                )
            }
            composable(Routes.EDIT) { entry ->
                val machineId = requireNotNull(entry.arguments?.getString(Routes.MACHINE_ID))
                MachineFormScreen(
                    viewModel { MachineFormViewModel(core, editId = machineId) },
                    onBack = { nav.popBackStack() },
                    // The Machine's screen reads the Machine again, and connects again when it must.
                    onSaved = {
                        nav.previousBackStackEntry?.savedStateHandle?.set(Routes.EDITED, true)
                        nav.popBackStack()
                    },
                )
            }
            composable(Routes.MACHINE) { entry ->
                val machineId = requireNotNull(entry.arguments?.getString(Routes.MACHINE_ID))
                val model = viewModel { MachineViewModel(core, machineId) }
                val edited by entry.savedStateHandle.getStateFlow(Routes.EDITED, false).collectAsStateWithLifecycle()
                LaunchedEffect(edited) {
                    if (edited) {
                        entry.savedStateHandle[Routes.EDITED] = false
                        model.edited()
                    }
                }
                MachineScreen(
                    model,
                    core = core,
                    features = features,
                    onBack = { nav.popBackStack(Routes.LIST, inclusive = false) },
                    onEdit = { nav.navigate(Routes.edit(machineId)) },
                )
            }
        }
    }

    private object Routes {
        const val LIST = "machines/list"
        const val ADD = "machines/add"
        const val MACHINE_ID = "machineId"
        const val MACHINE = "machines/machine/{$MACHINE_ID}"
        const val EDIT = "machines/edit/{$MACHINE_ID}"

        /** The result an edit leaves for the Machine's screen. */
        const val EDITED = "edited"
        fun machine(id: String) = "machines/machine/$id"
        fun edit(id: String) = "machines/edit/$id"
    }
}
