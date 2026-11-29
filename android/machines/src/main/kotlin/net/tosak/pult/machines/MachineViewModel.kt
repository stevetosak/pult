package net.tosak.pult.machines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.tosak.pult.bridge.ConnectFault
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

    /** The connect failed: [message] is the error as it came, [reason] its cause when the Core knows it. */
    data class Failed(val message: String, val reason: ConnectFault? = null) : Connection {
        constructor(e: PultError) : this(e.message ?: e.toString(), (e as? PultError.ConnectFailed)?.reason)
    }
    data object Connected : Connection
}

data class MachineState(
    val machine: Machine? = null,
    val connection: Connection = Connection.Connecting,
    /** The Machine is removed; the screen goes back to the list. */
    val removed: Boolean = false,
)

/** One Machine's screen: its connection, the host key steps, Edit and Remove. */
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
                Connection.Failed(e)
            }
            _state.update { it.copy(connection = connection) }
        }
    }

    /**
     * Reads the Machine again after the Operator edited it. A new address or
     * user connects again, as does a connect that had failed; a new name
     * keeps the connection.
     */
    fun edited() {
        val before = _state.value.machine ?: return connect()
        viewModelScope.launch {
            val now = try {
                core.machines().firstOrNull { it.id == machineId }
            } catch (e: PultError) {
                _state.update { it.copy(connection = Connection.Failed(e)) }
                return@launch
            }
            if (now == null) {
                _state.update { it.copy(removed = true) }
                return@launch
            }
            _state.update { it.copy(machine = now) }
            val moved = now.address != before.address || now.user != before.user
            if (moved || _state.value.connection is Connection.Failed) connect()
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
                _state.update { it.copy(connection = Connection.Failed(e)) }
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
                _state.update { it.copy(connection = Connection.Failed(e)) }
            }
        }
    }

    private suspend fun refreshMachine() {
        val machine = core.machines().firstOrNull { it.id == machineId } ?: return
        _state.update { it.copy(machine = machine) }
    }
}
