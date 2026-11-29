package net.tosak.pult.machines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Add Machine, or Edit Machine when the model edits one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachineFormScreen(
    model: MachineFormViewModel,
    onBack: () -> Unit,
    onSaved: (machineId: String) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val first = remember { FocusRequester() }
    LaunchedEffect(state.savedId) { state.savedId?.let(onSaved) }
    // A new Machine starts at its name; an edit opens on the values as they are.
    LaunchedEffect(Unit) { if (!state.editing) first.requestFocus() }
    val submit = {
        keyboard?.hide()
        focus.clearFocus()
        model.save()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.editing) "Edit Machine" else "Add Machine") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Field("Name", state.name, model::onName, "laptop", KeyboardType.Text, Modifier.focusRequester(first))
            Field("Address", state.address, model::onAddress, "laptop or 100.64.0.1:22", KeyboardType.Uri)
            Field("User", state.user, model::onUser, "operator", KeyboardType.Ascii, onGo = submit)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = submit,
                enabled = state.loaded && !state.saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.saving) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                } else {
                    Text(if (state.editing) "Save" else "Add and connect")
                }
            }
        }
    }
}

/**
 * A field with its example as supporting text, so the example never reads
 * as typed text. The field with [onGo] is the last one: its keyboard action
 * is Go; the others go to the next field.
 */
@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    example: String,
    type: KeyboardType,
    modifier: Modifier = Modifier,
    onGo: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        supportingText = { Text("For example: $example") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = type,
            imeAction = if (onGo != null) ImeAction.Go else ImeAction.Next,
        ),
        keyboardActions = KeyboardActions(onGo = { onGo?.invoke() }),
        modifier = modifier.fillMaxWidth(),
    )
}
