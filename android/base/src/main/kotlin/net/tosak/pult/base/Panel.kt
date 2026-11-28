package net.tosak.pult.base

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder

/**
 * A top-level part of Pult with its own screens (ADR 0006): Machines first,
 * the management of notifications later. The app lists its Panels in one
 * explicit list and shows them in the navigation bar, which stays hidden
 * while there is only one.
 */
interface Panel {
    /** The route of the Panel's graph; stable, for example "machines". */
    val id: String
    val title: String
    val icon: ImageVector

    /**
     * Adds the Panel's screens as one nested graph with the route [id]. In
     * this body, a bare `id` is the builder's own Int id: write
     * `this@MyPanel.id`.
     */
    fun NavGraphBuilder.graph(nav: NavController)
}
