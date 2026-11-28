package net.tosak.pult.machines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.tosak.pult.bridge.Machine
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError

sealed interface MachinesState {
    data object Loading : MachinesState
    data class Loaded(val machines: List<Machine>) : MachinesState
    data class Failed(val message: String) : MachinesState
}

/** The list of Machines, read again each time the list screen shows. */
class MachinesViewModel(private val core: PultCore) : ViewModel() {
    private val _state = MutableStateFlow<MachinesState>(MachinesState.Loading)
    val state: StateFlow<MachinesState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _state.value = try {
                MachinesState.Loaded(core.machines())
            } catch (e: PultError) {
                MachinesState.Failed(e.message ?: e.toString())
            }
        }
    }
}
