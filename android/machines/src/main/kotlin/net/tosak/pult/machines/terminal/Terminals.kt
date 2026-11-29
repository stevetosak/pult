package net.tosak.pult.machines.terminal

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError
import net.tosak.pult.bridge.TerminalListener
import net.tosak.pult.bridge.TerminalSession

/** What a terminal shows: the Machine's Shell, or a terminal Run of an Action. */
sealed interface TerminalKind {
    data object Shell : TerminalKind
    data class Run(val action: MachineAction, val values: Map<String, String>) : TerminalKind
}

sealed interface TerminalState {
    /** The login runs; keys wait for it. */
    data object Connecting : TerminalState
    data object Open : TerminalState

    /** The process ended with [exitCode], or with a [fault] (a refusal, a lost connection). */
    data class Ended(val exitCode: Int?, val fault: String?) : TerminalState
}

/**
 * A Shell or a terminal Run that the app holds (ADR 0007: a Run belongs to the
 * app, not to its screen). It is made by [Terminals]. Keys and sizes go to the
 * Core in order on one worker, never on the caller's thread.
 */
class OpenTerminal internal constructor(
    val machineId: String,
    val kind: TerminalKind,
) : TerminalListener {
    private val _state = MutableStateFlow<TerminalState>(TerminalState.Connecting)
    val state: StateFlow<TerminalState> = _state.asStateFlow()

    private val _ctrl = MutableStateFlow(false)

    /** The sticky Ctrl of the extra keys: it applies to the next key, then clears. */
    val ctrl: StateFlow<Boolean> = _ctrl.asStateFlow()

    lateinit var display: TerminalDisplay
        internal set
    internal lateinit var session: TerminalSession
    internal val commands = Channel<Command>(Channel.UNLIMITED)

    val running: Boolean get() = state.value !is TerminalState.Ended

    /** Keys typed into the terminal; dropped until the login is done and after the end. */
    fun keys(data: ByteArray) {
        if (state.value == TerminalState.Open) commands.trySend(Command.Keys(data.copyOf()))
    }

    fun extraKey(key: ExtraKey) {
        display.key(key, ctrl = _ctrl.value)
        _ctrl.value = false
    }

    fun toggleCtrl() = _ctrl.update { !it }

    /** Called by the terminal component after it applied the sticky Ctrl to a key. */
    fun clearCtrl() {
        _ctrl.value = false
    }

    /**
     * The Secret field: sends [text] and Enter, as typed keys. Nothing keeps
     * the text; the field clears itself.
     */
    fun sendSecret(text: String) = keys((text + "\r").toByteArray(Charsets.UTF_8))

    internal fun resize(rows: Int, cols: Int) {
        commands.trySend(Command.Resize(rows, cols))
    }

    override fun onOpened() {
        _state.compareAndSet(TerminalState.Connecting, TerminalState.Open)
    }

    override fun onOutput(data: ByteArray) = display.show(data)

    internal fun end(state: TerminalState.Ended) {
        _state.value = state
        commands.close()
    }

    internal sealed interface Command {
        class Keys(val data: ByteArray) : Command
        data class Resize(val rows: Int, val cols: Int) : Command
    }
}

/**
 * The Shells and terminal Runs of the app, in [scope], which lives as long as
 * the app's process. A Machine has at most one Shell and one terminal Run at a
 * time. [displays] makes the terminal component of each.
 */
class Terminals(
    private val core: PultCore,
    private val scope: CoroutineScope,
    private val displays: TerminalDisplays,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _open = MutableStateFlow<List<OpenTerminal>>(emptyList())
    val open: StateFlow<List<OpenTerminal>> = _open.asStateFlow()

    /** The terminals that go on: [open] without the ended ones, as each one ends. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val running: Flow<List<OpenTerminal>> = open.flatMapLatest { all ->
        if (all.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(all.map { t -> t.state.map { s -> t.takeIf { s !is TerminalState.Ended } } }) { it.filterNotNull() }
        }
    }

    fun shellOf(machineId: String): OpenTerminal? = find(machineId) { it is TerminalKind.Shell }
    fun runOf(machineId: String): OpenTerminal? = find(machineId) { it is TerminalKind.Run }

    /** The Machine's Shell; a new one when it has none. */
    fun shell(machineId: String): OpenTerminal = shellOf(machineId) ?: start(machineId, TerminalKind.Shell) { t ->
        core.shell(machineId, INITIAL_ROWS, INITIAL_COLS, t)
    }

    /** Starts a terminal Run; a terminal Run of the Machine that goes on is hung up first. */
    fun startRun(machineId: String, action: MachineAction, values: Map<String, String>): OpenTerminal {
        runOf(machineId)?.let(::close)
        return start(machineId, TerminalKind.Run(action, values)) { t ->
            core.startTerminalRun(machineId, action, values, INITIAL_ROWS, INITIAL_COLS, t)
        }
    }

    /** Hangs up a terminal that goes on, and forgets it. */
    fun close(terminal: OpenTerminal) {
        if (terminal.running) runCatching { terminal.session.hangUp() }
        _open.update { it - terminal }
        terminal.display.close()
    }

    private fun start(
        machineId: String,
        kind: TerminalKind,
        open: (OpenTerminal) -> TerminalSession,
    ): OpenTerminal {
        val t = OpenTerminal(machineId, kind)
        t.display = displays.create(onKeys = t::keys, onResize = t::resize)
        t.session = open(t)
        _open.update { it + t }
        scope.launch(io) {
            for (c in t.commands) {
                try {
                    when (c) {
                        is OpenTerminal.Command.Keys -> t.session.write(c.data)
                        is OpenTerminal.Command.Resize -> t.session.resize(c.rows, c.cols)
                    }
                } catch (_: PultError) {
                    // The session ended meanwhile; await reports how.
                }
            }
        }
        scope.launch {
            val end = try {
                TerminalState.Ended(t.session.await().exitCode, null)
            } catch (e: PultError.Stopped) {
                TerminalState.Ended(e.exitCode, "stopped")
            } catch (e: PultError) {
                TerminalState.Ended(null, e.message ?: e.toString())
            } catch (e: CancellationException) {
                t.end(TerminalState.Ended(null, "stopped"))
                throw e
            }
            t.end(end)
        }
        return t
    }

    private fun find(machineId: String, kind: (TerminalKind) -> Boolean) =
        _open.value.lastOrNull { it.machineId == machineId && kind(it.kind) }

    private companion object {
        // The component reports its real size once it is laid out; the Bridge
        // waits for that first size before it opens, and uses this one only
        // when none comes in time.
        const val INITIAL_ROWS = 24
        const val INITIAL_COLS = 80
    }
}
