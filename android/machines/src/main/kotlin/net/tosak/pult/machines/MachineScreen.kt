package net.tosak.pult.machines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.tosak.pult.base.DestructiveButton
import net.tosak.pult.base.DestructiveTextButton
import net.tosak.pult.base.LocalStateColors
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.bridge.HostKey
import net.tosak.pult.bridge.PultCore

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachineScreen(
    model: MachineViewModel,
    core: PultCore,
    features: List<Feature>,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    var menu by rememberSaveable { mutableStateOf(false) }
    var askRemove by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.removed) { if (state.removed) onBack() }
    val scope = state.machine?.let { remember(it, core) { MachineScope(it, core) } }
    val available = state.machine?.let { m -> remember(m, features) { features.filter { it.isAvailable(m) } } }.orEmpty()
    val current = available.getOrNull(selected) ?: available.firstOrNull()
    val connected = scope?.takeIf { state.connection == Connection.Connected }
    val whole = connected != null && current?.wantsWholeScreen(connected) == true

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                if (!whole) TopAppBar(
                    title = { Text(state.machine?.name ?: "") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    actions = {
                        if (connected != null) current?.TitleActions(connected)
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                            DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; askRemove = true })
                        }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                when (val c = state.connection) {
                    Connection.Connecting -> Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        TextButton(onClick = onBack) { Text("Cancel") }
                    }
                    is Connection.Unpinned -> HostKeyDialog(c.key, onTrust = model::trust, onCancel = onBack)
                    is Connection.KeyChanged -> KeyChanged(c, onRemove = { askRemove = true }, Modifier.align(Alignment.Center))
                    is Connection.Failed -> ConnectFailed(
                        c,
                        user = state.machine?.user.orEmpty(),
                        onEdit = onEdit,
                        onRetry = model::connect,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    Connection.Connected -> if (connected != null) {
                        FeatureTabs(connected, available, current, showTabs = !whole, onSelect = { selected = it })
                    }
                }
            }
        }
        if (connected != null) available.forEach { it.Overlay(connected) }
    }

    if (askRemove) {
        AlertDialog(
            onDismissRequest = { askRemove = false },
            title = { Text("Remove ${state.machine?.name ?: "the Machine"}?") },
            text = { Text("Pult forgets the Machine, its host key and its Action pins. Its history stays.") },
            confirmButton = { DestructiveTextButton(onClick = { askRemove = false; model.remove() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { askRemove = false }) { Text("Cancel") } },
        )
    }
}

/**
 * A failed connect: a plain sentence for a cause the Core knows, the error as
 * it came, and the two ways on — Edit for a wrong value, Retry for a passing
 * fault.
 */
@Composable
private fun ConnectFailed(c: Connection.Failed, user: String, onEdit: () -> Unit, onRetry: () -> Unit, modifier: Modifier) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Could not connect", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.error)
        c.reason?.let { Text(it.sentence(user), style = MaterialTheme.typography.bodyLarge) }
        Text(
            c.message,
            style = MaterialTheme.typography.bodySmall.merge(MonoStyle),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onEdit) { Text("Edit") }
            Button(onClick = onRetry) { Text("Retry") }
        }
    }
}

/** The first connection: the key, how to read it on the Machine, Trust or Cancel. */
@Composable
private fun HostKeyDialog(key: HostKey, onTrust: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Trust this host key?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The Machine showed this key for the first time.")
                KeyText(key)
                Text("To compare, run this on the Machine:", style = MaterialTheme.typography.bodySmall)
                Text(FINGERPRINT_COMMAND, style = MonoStyle)
            }
        },
        confirmButton = { TextButton(onClick = onTrust) { Text("Trust") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** A changed key stops the Machine; no button trusts the new key (ADR 0007). */
@Composable
private fun KeyChanged(c: Connection.KeyChanged, onRemove: () -> Unit, modifier: Modifier) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("The host key changed", style = MaterialTheme.typography.titleLarge, color = LocalStateColors.current.stop)
        Text(
            "The Machine showed another key than the one you trusted. If the system was not set up again, " +
                "someone may be between the phone and the Machine.",
        )
        Text("Trusted", style = MaterialTheme.typography.labelMedium)
        KeyText(c.pinned)
        Text("Shown now", style = MaterialTheme.typography.labelMedium)
        KeyText(c.shown)
        Text(
            "To go on, remove the Machine and add it again. That also clears its Action pins.",
            style = MaterialTheme.typography.bodySmall,
        )
        DestructiveButton(onClick = onRemove) { Text("Remove Machine") }
    }
}

/**
 * A key as `pult host-key` prints it: the algorithm, then the hash in groups
 * of four, which wrap only between groups so each one is read whole.
 */
@Composable
private fun KeyText(key: HostKey) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${key.algorithm} SHA256", style = MonoStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (key.groups.isEmpty()) {
            Text(key.fingerprint, style = MonoStyle)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                key.groups.forEach { Text(it, style = MaterialTheme.typography.bodyLarge.merge(MonoStyle)) }
            }
        }
    }
}

@Composable
private fun FeatureTabs(
    scope: MachineScope,
    features: List<Feature>,
    current: Feature?,
    showTabs: Boolean,
    onSelect: (Int) -> Unit,
) {
    if (current == null) {
        Box(Modifier.fillMaxSize()) {
            Text("Connected", Modifier.align(Alignment.Center), color = LocalStateColors.current.ok)
        }
        return
    }
    Column {
        if (showTabs) PrimaryTabRow(selectedTabIndex = features.indexOf(current)) {
            features.forEachIndexed { i, f ->
                Tab(
                    selected = f == current,
                    onClick = { onSelect(i) },
                    text = { Text(f.title) },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        current.Content(scope)
    }
}
