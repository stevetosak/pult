package net.tosak.pult.machines.actions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.tosak.pult.bridge.MachineAction
import net.tosak.pult.bridge.PinState
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError
import net.tosak.pult.bridge.Run

/** The Machine's Actions as the tab shows them. */
sealed interface ActionList {
    data object Loading : ActionList
    data class Failed(val message: String) : ActionList
    data class Loaded(val actions: List<MachineAction>) : ActionList
}

/** A group of Actions, in the order of the Action file; an Action with no group is in "". */
data class ActionGroup(val name: String, val rows: List<ActionRow>)

/** An Action with the Run of it that the app holds, for the mark on its row. */
data class ActionRow(val action: MachineAction, val run: OutputRun?)

/** The Action waits for the Operator to confirm it as the Machine shows it now. */
data class PinRequest(val action: MachineAction, val values: Map<String, String>?)

/** What the Run sheet shows. */
sealed interface Sheet {
    /**
     * The Parameter form; [confirming] is the confirm step of an Action with
     * `confirm: true`. [faults] are the Core's refusals, by Parameter.
     */
    data class Form(
        val action: MachineAction,
        val values: Map<String, String>,
        val faults: Map<String, String> = emptyMap(),
        val message: String? = null,
        val confirming: Boolean = false,
    ) : Sheet

    data class Output(val run: OutputRun) : Sheet
}

/** A terminal Run to open; the Terminal Feature opens it. */
data class TerminalRequest(val action: MachineAction, val values: Map<String, String>)

data class ActionsState(
    val list: ActionList = ActionList.Loading,
    /** A pull to refresh reads the list again; the list it shows stays until then. */
    val refreshing: Boolean = false,
    val groups: List<ActionGroup> = emptyList(),
    val pin: PinRequest? = null,
    val sheet: Sheet? = null,
    val terminal: TerminalRequest? = null,
    val showHistory: Boolean = false,
    val history: List<Run>? = null,
    val historyError: String? = null,
    /** A short message, for example why Run again cannot go on. */
    val notice: String? = null,
)

/**
 * The Actions Feature of one Machine (ADR 0007): one tap runs an Action that
 * needs nothing more; Parameters open the form with the file's defaults;
 * `confirm` asks in the sheet; a new or changed Action waits for the Pin
 * dialog. Kotlin checks no value: the Core refuses a bad one and the form
 * shows the fault at its field.
 */
class ActionsViewModel(
    private val core: PultCore,
    private val machineId: String,
    private val runs: OutputRuns,
) : ViewModel() {
    private val _state = MutableStateFlow(ActionsState())

    /** The tab showed once; [shown] reads the list again only after that. */
    private var shownOnce = false

    val state: StateFlow<ActionsState> = combine(_state, runs.runs) { s, all ->
        val mine = all.filter { it.machineId == machineId }
        val actions = (s.list as? ActionList.Loaded)?.actions.orEmpty()
        s.copy(groups = group(actions, mine))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ActionsState())

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(list = ActionList.Loading) }
            val list = try {
                ActionList.Loaded(core.actions(machineId))
            } catch (e: PultError) {
                ActionList.Failed(e.message ?: e.toString())
            }
            _state.update { it.copy(list = list) }
        }
    }

    /**
     * Pull to refresh: the History, or the Action list. A list that shows
     * stays while it is read again; one that failed loads from the start.
     */
    fun refresh() {
        val s = _state.value
        when {
            s.showHistory -> loadHistory()
            s.list is ActionList.Loaded -> reread(indicator = true)
            s.list is ActionList.Failed -> load()
        }
    }

    /**
     * The tab shows again (the app came back to the front, or the tab was
     * selected again): the Action file may have changed while it was away, so
     * the list is read again, with no indicator. The first show reads nothing,
     * because [load] already ran.
     */
    fun shown() {
        if (!shownOnce) {
            shownOnce = true
            return
        }
        if (_state.value.list is ActionList.Loaded) reread(indicator = false)
    }

    /** Reads the list again and keeps the one that shows if that fails. */
    private fun reread(indicator: Boolean) {
        if (_state.value.refreshing) return
        viewModelScope.launch {
            if (indicator) _state.update { it.copy(refreshing = true) }
            try {
                val actions = core.actions(machineId)
                _state.update { it.copy(list = ActionList.Loaded(actions), refreshing = false) }
            } catch (e: PultError) {
                _state.update { it.copy(refreshing = false, notice = e.message ?: e.toString()) }
            }
        }
    }

    /** A tap on an Action's row. A row with a Run that the app holds opens it. */
    fun tap(action: MachineAction) {
        val held = runs.runs.value.lastOrNull { it.machineId == machineId && it.action.action.id == action.action.id }
        if (held != null) {
            _state.update { it.copy(sheet = Sheet.Output(held)) }
            return
        }
        open(action, values = null)
    }

    /**
     * Opens an Action: through the Pin dialog when it is new or changed. With
     * [values] (Run again) the form always opens; it never runs at once.
     */
    private fun open(action: MachineAction, values: Map<String, String>?) {
        if (action.state != PinState.Confirmed) {
            _state.update { it.copy(pin = PinRequest(action, values)) }
            return
        }
        val a = action.action
        val filled = values ?: defaults(action)
        when {
            values == null && a.params.isEmpty() && !a.confirm ->
                if (a.isTerminal) openTerminal(action, filled) else start(action, filled)
            else -> _state.update {
                it.copy(sheet = Sheet.Form(action, filled, confirming = a.params.isEmpty() && a.confirm))
            }
        }
    }

    /** The Operator confirmed the Action as shown; the Run goes on its normal path. */
    fun confirmPin() {
        val request = _state.value.pin ?: return
        viewModelScope.launch {
            try {
                core.confirmAction(machineId, request.action)
                val actions = core.actions(machineId)
                _state.update { it.copy(pin = null, list = ActionList.Loaded(actions)) }
                val confirmed = actions.firstOrNull { it.action.id == request.action.action.id }
                when {
                    confirmed == null -> notice("The Machine no longer lists ${request.action.action.title}.")
                    // It changed again between the dialog and now: show it again.
                    confirmed.state != PinState.Confirmed -> _state.update { it.copy(pin = PinRequest(confirmed, request.values)) }
                    else -> open(confirmed, request.values)
                }
            } catch (e: PultError) {
                _state.update { it.copy(pin = null) }
                notice(e.message ?: e.toString())
            }
        }
    }

    fun cancelPin() = _state.update { it.copy(pin = null) }

    fun onValue(name: String, value: String) = _state.update {
        val form = it.sheet as? Sheet.Form ?: return@update it
        it.copy(sheet = form.copy(values = form.values + (name to value), faults = form.faults - name, message = null))
    }

    /** Run on the form: the confirm step first when the Action asks for it. */
    fun submit() {
        val form = _state.value.sheet as? Sheet.Form ?: return
        when {
            form.action.action.confirm && !form.confirming -> _state.update { it.copy(sheet = form.copy(confirming = true)) }
            form.action.action.isTerminal -> openTerminal(form.action, form.values)
            else -> start(form.action, form.values)
        }
    }

    /** Back from the confirm step to the form. */
    fun back() = _state.update {
        val form = it.sheet as? Sheet.Form ?: return@update it
        if (form.action.action.params.isEmpty()) it.copy(sheet = null) else it.copy(sheet = form.copy(confirming = false))
    }

    /** Closes the sheet. A Run goes on; one that ended is dismissed. */
    fun closeSheet() {
        (_state.value.sheet as? Sheet.Output)?.run?.let(runs::dismiss)
        _state.update { it.copy(sheet = null) }
    }

    fun stop() = (_state.value.sheet as? Sheet.Output)?.run?.stop()

    fun terminalOpened() = _state.update { it.copy(terminal = null) }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    fun showHistory(show: Boolean) {
        _state.update { it.copy(showHistory = show) }
        if (show) loadHistory()
    }

    fun loadHistory() {
        viewModelScope.launch {
            try {
                val history = core.history(machineId)
                _state.update { it.copy(history = history, historyError = null) }
            } catch (e: PultError) {
                _state.update { it.copy(historyError = e.message ?: e.toString()) }
            }
        }
    }

    /** Run again: the form filled with that Run's values; the pin and confirm steps still apply. */
    fun runAgain(run: Run) = runAgain(run.action, run.params)

    /** A tap on a Run of the history opens its output while the app still holds it. */
    fun openRun(run: Run) {
        val held = runs.output(run.id) ?: return notice(OUTPUT_NOT_KEPT)
        _state.update { it.copy(sheet = Sheet.Output(held)) }
    }

    /** Run again from the output sheet: the sheet closes and the form opens with the Run's values. */
    fun runShownAgain() {
        val run = (_state.value.sheet as? Sheet.Output)?.run ?: return
        closeSheet()
        runAgain(run.action.action.id, run.values)
    }

    /**
     * Opens the form of [actionId] filled with [values], through the pin and
     * confirm steps; it never runs at once (ADR 0007).
     */
    fun runAgain(actionId: String, values: Map<String, String>) {
        val actions = (_state.value.list as? ActionList.Loaded)?.actions.orEmpty()
        val action = actions.firstOrNull { it.action.id == actionId }
            ?: return notice("The Machine no longer lists $actionId.")
        _state.update { it.copy(showHistory = false) }
        // A value for a Parameter the Action no longer has would be refused; keep the others.
        val names = action.action.params.map { it.name }.toSet()
        open(action, defaults(action) + values.filterKeys { it in names })
    }

    private fun start(action: MachineAction, values: Map<String, String>) {
        val run = runs.start(machineId, action, values)
        _state.update { it.copy(sheet = Sheet.Output(run)) }
        viewModelScope.launch {
            val end = run.output.first { it.end != null }.end
            if (end is RunEnd.Refused) refused(action, values, end.error)
        }
    }

    /** The Core refused the Run before it started: back to the form, or to the Pin dialog. */
    private fun refused(action: MachineAction, values: Map<String, String>, error: PultError) {
        when (error) {
            // The Action changed after the list was read: read it again and ask.
            is PultError.NotConfirmed -> viewModelScope.launch {
                _state.update { it.copy(sheet = null) }
                try {
                    val actions = core.actions(machineId)
                    _state.update { it.copy(list = ActionList.Loaded(actions)) }
                    actions.firstOrNull { it.action.id == action.action.id }?.let { open(it, values) }
                        ?: notice("The Machine no longer lists ${action.action.title}.")
                } catch (e: PultError) {
                    notice(e.message ?: e.toString())
                }
            }
            is PultError.Invalid -> _state.update {
                it.copy(sheet = Sheet.Form(action, values, error.faults, message = error.message.takeIf { error.faults.isEmpty() }))
            }
            else -> _state.update { it.copy(sheet = Sheet.Form(action, values, message = error.message)) }
        }
    }

    private fun openTerminal(action: MachineAction, values: Map<String, String>) =
        _state.update { it.copy(sheet = null, terminal = TerminalRequest(action, values)) }

    private fun notice(text: String) = _state.update { it.copy(notice = text) }

    companion object {
        /** A Run of the history whose output the app no longer holds, or never held (a terminal Run). */
        const val OUTPUT_NOT_KEPT = "Output not kept"

        /** The form's first values: the file's defaults, never the last Run's (ADR 0007). */
        fun defaults(action: MachineAction): Map<String, String> = action.action.params.associate { p ->
            p.name to (p.default ?: when (p.type) {
                "bool" -> "false"
                "choice" -> p.options.firstOrNull().orEmpty()
                else -> ""
            })
        }

        internal fun group(actions: List<MachineAction>, held: List<OutputRun>): List<ActionGroup> =
            actions.groupBy { it.action.group }.map { (name, list) ->
                ActionGroup(name, list.map { a -> ActionRow(a, held.lastOrNull { it.action.action.id == a.action.id }) })
            }
    }
}
