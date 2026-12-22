package sh.ory.oryclientexample.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Passwordless sign-in with this device's key, with a way back to the password: a PIN field when
 * [withPin], the biometric prompt otherwise.
 */
@Composable
fun DeviceLoginScreen(
    viewModel: DeviceLoginViewModel,
    withPin: Boolean,
    onUsePassword: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = promptHost()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    // Not rememberSaveable: the PIN stays out of the saved instance state.
    var pin by remember { mutableStateOf("") }

    // Centered while it fits, scrollable when large text or a landscape window makes it taller.
    BoxWithConstraints(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Welcome back", style = MaterialTheme.typography.headlineMedium)
            Text(
                if (withPin) {
                    "Enter your PIN to sign in with this device."
                } else {
                    "This device can sign you in with your fingerprint or face."
                },
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
            )
            if (withPin) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("PIN") },
                    singleLine = true,
                    enabled = !isBusy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .then(PinFieldNotAutofilled),
                )
                Button(
                    onClick = { viewModel.signInWithPin(pin) },
                    enabled = !isBusy && pin.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Sign in with PIN") }
            } else {
                Button(
                    onClick = { viewModel.signIn(activity) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Sign in with biometrics") }
            }
            if (isBusy) CircularProgressIndicator(Modifier.padding(top = 16.dp))
            errorMessage?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            TextButton(
                onClick = onUsePassword,
                enabled = !isBusy,
                modifier = Modifier.padding(top = 12.dp),
            ) { Text("Use your password") }
        }
    }
}
