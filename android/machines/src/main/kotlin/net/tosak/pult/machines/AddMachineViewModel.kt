package net.tosak.pult.machines

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError

/**
 * The Add Machine form. The Core checks the values (a name, a user, an
 * address with an optional port); the form shows its refusal as it came.
 */
data class AddMachineState(
    val name: String = "",
    val address: String = "",
    val user: String = "",
    val saving: Boolean = false,
    val error: String? = null,
    /** The id of the saved Machine; the screen then opens it. */
    val savedId: String? = null,
)

class AddMachineViewModel(private val core: PultCore) : ViewModel() {
    private val _state = MutableStateFlow(AddMachineState())
    val state: StateFlow<AddMachineState> = _state.asStateFlow()

    fun onName(value: String) = _state.update { it.copy(name = value, error = null) }
    fun onAddress(value: String) = _state.update { it.copy(address = value, error = null) }
    fun onUser(value: String) = _state.update { it.copy(user = value, error = null) }

    fun save() {
        val form = _state.value
        if (form.saving || form.savedId != null) return
        _state.value = form.copy(saving = true, error = null)
        viewModelScope.launch {
            _state.value = try {
                val machine = core.addMachine(form.name, form.address, form.user)
                _state.value.copy(saving = false, savedId = machine.id)
            } catch (e: PultError) {
                _state.value.copy(saving = false, error = e.message ?: e.toString())
            }
        }
    }
}
