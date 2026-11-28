package net.tosak.pult.machines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.bridge.Machine
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.bridge.PultError

sealed interface MachinesState {
    data object Loading : MachinesState
    data class Loaded(val machines: List<Machine>) : MachinesState
    data class Failed(val message: String) : MachinesState
}

class MachinesViewModel(private val core: PultCore) : ViewModel() {
    private val _state = MutableStateFlow<MachinesState>(MachinesState.Loading)
    val state: StateFlow<MachinesState> = _state.asStateFlow()

    init {
        refresh()
    }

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachinesScreen(model: MachinesViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    Scaffold(topBar = { TopAppBar(title = { Text("Machines") }) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (val s = state) {
                MachinesState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is MachinesState.Failed -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(s.message, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = model::refresh) { Text("Retry") }
                }
                is MachinesState.Loaded -> if (s.machines.isEmpty()) {
                    Text(
                        "No Machines yet",
                        Modifier.align(Alignment.Center),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn {
                        items(s.machines, key = { it.id }) { m ->
                            ListItem(
                                headlineContent = { Text(m.name) },
                                supportingContent = { Text("${m.user}@${m.address}", style = MonoStyle) },
                            )
                        }
                    }
                }
            }
        }
    }
}
