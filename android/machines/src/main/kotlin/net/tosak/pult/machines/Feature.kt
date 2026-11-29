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
     * Whether the Feature takes the whole Machine screen now, without its
     * title bar and tab row, for example the Shell while the keyboard is
     * open; never by default.
     */
    @Composable
    fun wantsWholeScreen(machine: MachineScope): Boolean = false

    /**
     * What the Feature holds open on the Machine, for the Machine's row in
     * the Machines list, for example "Shell open"; nothing by default. The
     * list shows it without knowing the Feature.
     */
    @Composable
    fun goingOn(machine: Machine): List<String> = emptyList()

    /**
     * What the Feature shows over the whole Machine screen, title bar
     * included, for example a terminal Run; nothing by default.
     */
    @Composable
    fun Overlay(machine: MachineScope) = Unit
}

/** What a Feature gets: the Machine, and the Core for its calls. */
class MachineScope(val machine: Machine, val core: PultCore)
