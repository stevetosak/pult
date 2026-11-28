package net.tosak.pult.machines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.tosak.pult.bridge.HostKey
import net.tosak.pult.bridge.Machine
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError

/** Where the connection to a Machine stands (ADR 0007). */
sealed interface Connection {
    /** Connecting; a login held for a Check waits here with no time limit. */
    data object Connecting : Connection

    /** The first connection: the Operator trusts the key or cancels. */
    data class Unpinned(val error: PultError.Unpinned) : Connection {
        val key: HostKey get() = error.key
    }

    /**
     * The Machine showed another key than the pinned one. There is no way to
     * trust it: the only way on is to remove the Machine and add it again.
     */
    data class KeyChanged(val shown: HostKey, val pinned: HostKey) : Connection

    data class Failed(val message: String) : Connection
    data object Connected : Connection
}

data class MachineState(
    val machine: Machine? = null,
    val connection: Connection = Connection.Connecting,
    /** The Machine is removed; the screen goes back to the list. */
    val removed: Boolean = false,
)

/** One Machine's screen: its connection, the host key steps and Remove. */
class MachineViewModel(
    private val core: PultCore,
    private val machineId: String,
) : ViewModel() {
    private val _state = MutableStateFlow(MachineState())
    val state: StateFlow<MachineState> = _state.asStateFlow()

    private var connecting: Job? = null

    init {
        connect()
    }

    fun connect() {
        connecting?.cancel()
        connecting = viewModelScope.launch {
            _state.update { it.copy(connection = Connection.Connecting) }
            val connection = try {
                if (_state.value.machine == null) {
                    val machine = core.machines().firstOrNull { it.id == machineId }
                        ?: throw PultError.NotFound("the Machine is removed")
                    _state.update { it.copy(machine = machine) }
                }
                core.connect(machineId)
                Connection.Connected
            } catch (e: PultError.Unpinned) {
                Connection.Unpinned(e)
            } catch (e: PultError.HostKeyChanged) {
                Connection.KeyChanged(e.shown, e.pinned)
            } catch (e: PultError) {
                Connection.Failed(e.message ?: e.toString())
            }
            _state.update { it.copy(connection = connection) }
        }
    }

    /** Pins the key the Operator saw, then connects with it. */
    fun trust() {
        val unpinned = _state.value.connection as? Connection.Unpinned ?: return
        viewModelScope.launch {
            try {
                core.pinHostKey(machineId, unpinned.error)
                refreshMachine()
                connect()
            } catch (e: PultError) {
                _state.update { it.copy(connection = Connection.Failed(e.message ?: e.toString())) }
            }
        }
    }

    /** Forgets the Machine and its pins; its history stays. */
    fun remove() {
        connecting?.cancel()
        viewModelScope.launch {
            try {
                core.removeMachine(machineId)
                _state.update { it.copy(removed = true) }
            } catch (e: PultError) {
                _state.update { it.copy(connection = Connection.Failed(e.message ?: e.toString())) }
            }
        }
    }

    private suspend fun refreshMachine() {
        val machine = core.machines().firstOrNull { it.id == machineId } ?: return
        _state.update { it.copy(machine = machine) }
    }
}
