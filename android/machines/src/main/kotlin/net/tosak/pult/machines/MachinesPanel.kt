package net.tosak.pult.machines

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.ui.graphics.vector.ImageVector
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
                MachinesScreen(viewModel { MachinesViewModel(core) })
            }
        }
    }

    private object Routes {
        const val LIST = "machines/list"
    }
}
