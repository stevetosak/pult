package net.tosak.pult.machines

import androidx.compose.runtime.Composable
import net.tosak.pult.bridge.Machine
import net.tosak.pult.bridge.PultCore

/**
 * A tab on a Machine's screen (ADR 0006): Actions and Terminal first, Files or
 * Status later. A Feature is a package in this module and one line in the
 * Machines Panel's list; it changes no other Feature.
 */
interface Feature {
    val id: String
    val title: String

    /** Whether the Machine can offer this Feature, for example Files over SFTP. */
    fun isAvailable(machine: Machine): Boolean = true

    @Composable
    fun Content(machine: MachineScope)

    /**
     * The Feature's buttons in the Machine screen's title bar, shown while
     * its tab is selected, before the screen's own menu; none by default.
     */
    @Composable
    fun TitleActions(machine: MachineScope) = Unit

    /**
     * What the Feature shows over all the tabs while it needs the whole
     * screen, for example a terminal Run; nothing by default.
     */
    @Composable
    fun Overlay(machine: MachineScope) = Unit
}

/** What a Feature gets: the Machine, and the Core for its calls. */
class MachineScope(val machine: Machine, val core: PultCore)
