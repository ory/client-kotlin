package sh.ory.oryclientexample.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryLoginFlow
import sh.ory.oryclient.OryLoginFlowOptions
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OryVerificationFlow
import sh.ory.oryclientexample.login.LoginScreen
import sh.ory.oryclientexample.login.LoginViewModel
import sh.ory.oryclientexample.ui.FlowForm
import sh.ory.oryclientexample.verification.VerificationScreen
import sh.ory.oryclientexample.verification.VerificationViewModel

/**
 * Renders every section the settings flow offers. [title], [onClose] and
 * [preferredMethod] let recovery reuse the screen for its "set a new password"
 * step.
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    verificationClient: OryVerificationFlow,
    loginClient: OryLoginFlow,
    modifier: Modifier = Modifier,
    title: String = "Account settings",
    onClose: (() -> Unit)? = null,
    preferredMethod: OryNodeGroup? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isSubmitting by viewModel.isSubmitting.collectAsStateWithLifecycle()
    val submitError by viewModel.submitError.collectAsStateWithLifecycle()
    val confirmation by viewModel.confirmation.collectAsStateWithLifecycle()

    // A full-screen dialog, like a sheet on iOS, keeps the settings form and its
    // chosen section underneath for the retry.
    confirmation?.let { step ->
        val attempt = viewModel.confirmationAttempt
        val confirmationViewModel: LoginViewModel = viewModel(
            key = "settings-confirmation-$attempt",
            factory = viewModelFactory {
                initializer {
                    LoginViewModel(
                        client = loginClient,
                        onSignedIn = { viewModel.confirmed(attempt) },
                        options = step.loginOptions(),
                    )
                }
            },
        )
        Dialog(
            onDismissRequest = viewModel::cancelConfirmation,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(Modifier.fillMaxSize()) {
                LoginScreen(
                    viewModel = confirmationViewModel,
                    onCancel = viewModel::cancelConfirmation,
                )
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 16.dp, end = 8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            onClose?.let { TextButton(onClick = it) { Text("Done") } }
        }

        when (val current = state) {
            is SettingsUiState.Loading -> Centered { CircularProgressIndicator() }

            is SettingsUiState.Form -> FlowForm(
                flow = current.flow,
                value = { field -> viewModel.formValues[field] },
                onValueChange = viewModel::setValue,
                onSubmit = viewModel::submit,
                isSubmitting = isSubmitting,
                submitError = submitError,
                preferredMethod = preferredMethod,
            )

            is SettingsUiState.Verification -> {
                val verificationViewModel: VerificationViewModel = viewModel(
                    key = "settings-verification-${current.handle.flowId}",
                    factory = viewModelFactory {
                        initializer {
                            VerificationViewModel(
                                client = verificationClient,
                                existingFlowId = current.handle.flowId,
                            )
                        }
                    },
                )
                VerificationScreen(
                    viewModel = verificationViewModel,
                    onVerified = viewModel::verificationFinished,
                    successMessage = "Your new address has been verified.",
                    continueLabel = "Back to settings",
                )
            }

            is SettingsUiState.Saved -> Centered {
                Text("Saved", style = MaterialTheme.typography.headlineSmall)
                Text("Your changes have been saved.")
                Button(onClick = { viewModel.start() }) { Text("Make another change") }
            }

            is SettingsUiState.Failed -> Centered {
                Text("Something went wrong")
                Text(current.message)
                Button(onClick = { viewModel.start() }) { Text("Try again") }
            }
        }
    }
}

private fun SettingsConfirmation.loginOptions(): OryLoginFlowOptions = when (this) {
    SettingsConfirmation.Reauthentication -> OryLoginFlowOptions { refresh = true }
    SettingsConfirmation.SecondFactor -> OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        content()
    }
}
