package sh.ory.oryclientexample.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** This device's key as the second factor, shown only when the device holds one. */
@Composable
fun DeviceStepUpSection(viewModel: DeviceStepUpViewModel, modifier: Modifier = Modifier) {
    val isEnrolled by viewModel.isEnrolled.collectAsStateWithLifecycle()
    if (!isEnrolled) return
    val activity = promptHost()
    val usesPin by viewModel.usesPin.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    var askForPin by remember { mutableStateOf(false) }

    if (askForPin) {
        PinEntryDialog(
            title = "Verify with PIN",
            message = "Enter this device's PIN.",
            action = "Verify",
            onSubmit = { pin ->
                askForPin = false
                viewModel.verify(activity, pin)
            },
            onDismiss = { askForPin = false },
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = { if (usesPin) askForPin = true else viewModel.verify(activity) },
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (usesPin) "Verify with PIN" else "Verify with this device") }
        if (isBusy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
