package sh.ory.oryclientexample.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceProtection
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclient.OryEnrolledDevice

/** Sets this device up as a second factor, verifies with it, and lists the account's devices. */
@Composable
fun DeviceScreen(
    viewModel: DeviceViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = promptHost()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val enrollment = state.enrollment
    val loadError = state.loadError
    val devicesError = state.devicesError
    var pendingRemoval by remember { mutableStateOf<OryEnrolledDevice?>(null) }
    var pinDialog by rememberSaveable { mutableStateOf<PinDialog?>(null) }
    val pinKey = OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin)

    when (pinDialog) {
        PinDialog.SetUp -> PinEntryDialog(
            title = "Choose a PIN",
            message = "Set a PIN to sign in without a password on this device.",
            action = "Set up",
            problem = viewModel::pinProblem,
            onSubmit = { pin ->
                pinDialog = null
                viewModel.enroll(activity, OryDeviceProtection.Pin(pin))
            },
            onDismiss = { pinDialog = null },
        )

        PinDialog.Reset -> PinEntryDialog(
            title = "Choose a new PIN",
            message = "Set a new PIN for this device. You do not need the old one.",
            action = "Reset",
            problem = viewModel::pinProblem,
            onSubmit = { pin ->
                pinDialog = null
                viewModel.resetPin(pin)
            },
            onDismiss = { pinDialog = null },
        )

        PinDialog.Verify -> PinEntryDialog(
            title = "Verify with PIN",
            message = "Enter this device's PIN.",
            action = "Verify",
            onSubmit = { pin ->
                pinDialog = null
                viewModel.verify(activity, pin)
            },
            onDismiss = { pinDialog = null },
        )

        null -> Unit
    }

    pendingRemoval?.let { device ->
        RemoveDeviceDialog(
            device = device,
            onConfirm = {
                pendingRemoval = null
                viewModel.remove(activity, device)
            },
            onDismiss = { pendingRemoval = null },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("This device", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Done") }
        }
        when {
            !viewModel.isAvailable -> Text("This device cannot hold a device key.")

            enrollment == null && loadError != null -> {
                Text(loadError, color = MaterialTheme.colorScheme.error)
                Button(onClick = viewModel::reload) { Text("Try again") }
            }

            enrollment == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))

            else -> {
                Text(describe(enrollment))
                Text("Session assurance: ${state.assuranceLevel.name}")
                if (enrollment is OryDeviceEnrollmentState.Enrolled) {
                    Button(
                        onClick = { if (enrollment == pinKey) pinDialog = PinDialog.Verify else viewModel.verify(activity) },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (enrollment == pinKey) "Verify with PIN" else "Verify with this device") }
                }
                if (enrollment == pinKey) {
                    OutlinedButton(
                        onClick = { pinDialog = PinDialog.Reset },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Reset PIN") }
                }
                // A device holds one key, for one account; enrolling again replaces this account's key.
                if (enrollment == OryDeviceEnrollmentState.EnrolledForAnotherAccount) {
                    OutlinedButton(
                        onClick = viewModel::forget,
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Forget the other account's key") }
                } else {
                    val again = if (enrollment is OryDeviceEnrollmentState.Enrolled) " again" else ""
                    if (viewModel.canUsePin) {
                        OutlinedButton(
                            onClick = { pinDialog = PinDialog.SetUp },
                            enabled = !state.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Set up$again with a PIN") }
                    }
                    if (viewModel.canUseBiometrics) {
                        OutlinedButton(
                            onClick = { viewModel.enroll(activity, OryDeviceProtection.Biometrics) },
                            enabled = !state.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Set up$again with biometrics") }
                    }
                    OutlinedButton(
                        onClick = { viewModel.enroll(activity, OryDeviceProtection.None) },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Set up$again without a PIN or biometrics") }
                }
            }
        }
        if (state.isBusy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        when (val status = state.status) {
            DeviceStatus.Idle -> Unit
            is DeviceStatus.Done -> Text(status.message)
            is DeviceStatus.Failed -> Text(status.message, color = MaterialTheme.colorScheme.error)
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Your devices", style = MaterialTheme.typography.titleMedium)
        when {
            devicesError != null -> Text(devicesError, color = MaterialTheme.colorScheme.error)
            state.devices.isEmpty() -> Text("No device is set up for this account.")
            else -> state.devices.forEach { device ->
                DeviceRow(device, enabled = !state.isBusy, onRemove = { pendingRemoval = device })
            }
        }
    }
}

@Composable
private fun DeviceRow(device: OryEnrolledDevice, enabled: Boolean, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(if (device.isCurrentDevice) "${device.name} (this device)" else device.name)
            Text(details(device), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onRemove, enabled = enabled) { Text("Remove") }
    }
}

@Composable
private fun RemoveDeviceDialog(device: OryEnrolledDevice, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove ${device.name}?") },
        text = {
            Text(
                if (device.isCurrentDevice) {
                    "This device can no longer verify you. To use it again, set it up again."
                } else {
                    "That device can no longer sign in or verify with its key."
                },
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Remove") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val enrollmentDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())

private fun details(device: OryEnrolledDevice): String = listOfNotNull(
    device.platform.value.ifEmpty { null },
    when (device.userVerification) {
        OryDeviceUserVerification.Platform -> "biometrics"
        OryDeviceUserVerification.Pin -> "PIN"
        OryDeviceUserVerification.None -> "no prompt"
        else -> device.userVerification.value
    },
    device.enrolledAt?.let { "enrolled ${enrollmentDate.format(it)}" },
    "locked".takeIf { device.isLocked },
).joinToString(" · ")

private fun describe(enrollment: OryDeviceEnrollmentState): String = when (enrollment) {
    OryDeviceEnrollmentState.NotEnrolled ->
        "Not set up. Set this device up as a second factor. With a PIN or biometrics, it also signs you in without a password."

    OryDeviceEnrollmentState.EnrolledForAnotherAccount ->
        "Set up for another account. Forget that key here to set the device up for this account; the other account keeps it."

    is OryDeviceEnrollmentState.Enrolled -> when (enrollment.userVerification) {
        OryDeviceUserVerification.Platform ->
            "Set up with biometrics. It verifies you as a second factor and signs you in without a password."

        OryDeviceUserVerification.Pin ->
            "Set up with a PIN. It verifies you as a second factor and signs you in without a password."

        else -> "Set up without a PIN or biometrics. It verifies you as a second factor."
    }
}

/** The PIN dialog the screen shows; saveable, so it survives rotation. */
private enum class PinDialog { SetUp, Reset, Verify }
