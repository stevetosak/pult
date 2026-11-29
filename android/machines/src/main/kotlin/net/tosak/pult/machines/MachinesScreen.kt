package net.tosak.pult.machines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.bridge.Machine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachinesScreen(
    model: MachinesViewModel,
    features: List<Feature>,
    onAdd: () -> Unit,
    onOpen: (Machine) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    // Read again on every return to the list: a Machine may be added or removed.
    LaunchedEffect(Unit) { model.refresh() }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Machines") }) },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = "Add Machine") }
        },
    ) { padding ->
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
                    Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            "No Machines yet",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onAdd) { Text("Add a Machine") }
                    }
                } else {
                    LazyColumn {
                        items(s.machines, key = { it.id }) { m ->
                            MachineRow(m, goingOn = features.flatMap { it.goingOn(m) }, onClick = { onOpen(m) })
                        }
                    }
                }
            }
        }
    }
}

/** A Machine, its login, and what its Features hold open on it ([goingOn]). */
@Composable
private fun MachineRow(machine: Machine, goingOn: List<String>, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        supportingContent = {
            Column {
                Text("${machine.user}@${machine.address}", style = MonoStyle)
                if (goingOn.isNotEmpty()) {
                    Text(
                        goingOn.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalStateColors.current.ok,
                    )
                }
                if (machine.hostKey == null) {
                    Text(
                        "Host key not confirmed",
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalStateColors.current.warn,
                    )
                }
            }
        },
    ) { Text(machine.name) }
}
