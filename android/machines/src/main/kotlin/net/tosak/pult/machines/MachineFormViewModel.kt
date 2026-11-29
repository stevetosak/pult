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
 * The Machine form, for Add Machine and for Edit Machine. The Core checks the
 * values (a name, a user, an address with an optional port); the form shows
 * its refusal as it came.
 */
data class MachineFormState(
    val editing: Boolean = false,
    /** False while Edit reads the Machine's values; Save waits for them. */
    val loaded: Boolean = true,
    val name: String = "",
    val address: String = "",
    val user: String = "",
    val saving: Boolean = false,
    val error: String? = null,
    /** The id of the saved Machine; the screen then leaves. */
    val savedId: String? = null,
)

/** Adds a Machine, or edits the Machine [editId] when it is set. */
class MachineFormViewModel(
    private val core: PultCore,
    private val editId: String? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(MachineFormState(editing = editId != null, loaded = editId == null))
    val state: StateFlow<MachineFormState> = _state.asStateFlow()

    init {
        if (editId != null) load(editId)
    }

    fun onName(value: String) = _state.update { it.copy(name = value, error = null) }
    fun onAddress(value: String) = _state.update { it.copy(address = value, error = null) }
    fun onUser(value: String) = _state.update { it.copy(user = value, error = null) }

    fun save() {
        val form = _state.value
        if (!form.loaded || form.saving || form.savedId != null) return
        _state.value = form.copy(saving = true, error = null)
        viewModelScope.launch {
            _state.value = try {
                val machine = if (editId == null) {
                    core.addMachine(form.name, form.address, form.user)
                } else {
                    core.editMachine(editId, form.name, form.address, form.user)
                }
                _state.value.copy(saving = false, savedId = machine.id)
            } catch (e: PultError) {
                _state.value.copy(saving = false, error = e.message ?: e.toString())
            }
        }
    }

    private fun load(id: String) {
        viewModelScope.launch {
            _state.value = try {
                val m = core.machines().firstOrNull { it.id == id } ?: throw PultError.NotFound("the Machine is removed")
                _state.value.copy(loaded = true, name = m.name, address = m.address, user = m.user)
            } catch (e: PultError) {
                _state.value.copy(error = e.message ?: e.toString())
            }
        }
    }
}
