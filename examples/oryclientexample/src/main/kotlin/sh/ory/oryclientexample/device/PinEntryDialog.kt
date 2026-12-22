package sh.ory.oryclientexample.device

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation

/**
 * Asks for a PIN and hands it to [onSubmit]; the caller makes the `OryClient` call. With [problem],
 * the dialog checks the PIN while the user types, for example with `OryClient.pinPolicy`, and
 * enables [action] only for a PIN without a problem.
 */
@Composable
fun PinEntryDialog(
    title: String,
    message: String,
    action: String,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
    problem: (String) -> String? = { null },
) {
    // Not rememberSaveable: the PIN stays out of the saved instance state.
    var pin by remember { mutableStateOf("") }
    val currentProblem = pin.takeIf { it.isNotEmpty() }?.let(problem)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(message)
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = currentProblem != null,
                    supportingText = currentProblem?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                    modifier = Modifier.fillMaxWidth().then(PinFieldNotAutofilled),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(pin) }, enabled = pin.isNotEmpty() && currentProblem == null) {
                Text(action)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// A PIN is not the account password: without this a password manager offers the saved password here
// and asks to save the PIN as the account's password.
internal val PinFieldNotAutofilled: Modifier = Modifier.semantics { contentDataType = ContentDataType.None }
