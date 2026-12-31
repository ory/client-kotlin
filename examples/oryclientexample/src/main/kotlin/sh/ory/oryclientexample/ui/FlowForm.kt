package sh.ory.oryclientexample.ui

import android.content.ClipData
import android.content.ClipDescription
import android.graphics.BitmapFactory
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryLookupSecret
import sh.ory.oryclient.OryNode
import sh.ory.oryclient.OryNodeContent
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OryUiMessage

/**
 * Renders any server-driven Ory flow — inputs from [OryFlow.nodes], buttons
 * from [OryFlow.actions], messages — so login and registration reuse one
 * composable. `OryClient` stays UI-agnostic; this is the glue an integrator
 * writes once.
 *
 * When the flow offers several methods ([OryFlow.availableMethods], for example
 * a password and a one-time code), segmented buttons show one method at a time:
 * the shared fields such as the identifier stay visible, and only the chosen
 * method's fields and buttons are added. [preferredMethod] is shown first when
 * the flow does not name one, for example the password section after recovery.
 */
@Composable
fun FlowForm(
    flow: OryFlow,
    value: (OryInputField) -> String,
    onValueChange: (OryInputField, String) -> Unit,
    onSubmit: (OryInputField) -> Unit,
    isSubmitting: Boolean,
    submitError: String?,
    modifier: Modifier = Modifier,
    preferredMethod: OryNodeGroup? = null,
) {
    val methods = flow.availableMethods.filter { it !in hiddenGroups }
    var selectedMethod by remember(flow.id) { mutableStateOf<OryNodeGroup?>(null) }
    val activeMethod = shownMethod(methods, selectedMethod, flow.activeMethod, preferredMethod)

    // A node or action is shown when it is shared, or belongs to the chosen method.
    fun isShown(group: OryNodeGroup): Boolean =
        group !in hiddenGroups && (group !in methods || group == activeMethod)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        submitError?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error) }

        for (message in flow.messages) {
            MessageText(message)
        }

        if (methods.size > 1) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                methods.forEachIndexed { index, method ->
                    SegmentedButton(
                        selected = method == activeMethod,
                        onClick = { selectedMethod = method },
                        shape = SegmentedButtonDefaults.itemShape(index, methods.size),
                        enabled = !isSubmitting,
                    ) {
                        Text(methodTitle(method))
                    }
                }
            }
        }

        for (node in flow.nodes.filter { isShown(it.group) }) {
            FlowNodeRow(
                flow = flow,
                node = node,
                value = { field -> value(field) },
                onValueChange = onValueChange,
                enabled = !isSubmitting,
            )
        }

        // Recovery asks where to send the code when the account has several
        // addresses. The labels are masked, for example al****@example.com.
        for (address in flow.recoveryAddressActions) {
            OutlinedButton(
                onClick = { onSubmit(address) },
                enabled = !isSubmitting && !address.isDisabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(address.label?.localizedText(LocalContext.current).orEmpty())
            }
        }

        for (action in flow.actions.filter { isShown(it.group) && it.name != OryFieldName.RecoverySelectAddress }) {
            Button(
                onClick = { onSubmit(action) },
                enabled = !isSubmitting && !action.isDisabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(action.label?.localizedText(LocalContext.current) ?: "Continue")
            }
        }

        if (isSubmitting) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

/** The user's choice, then the method the flow is in, then [preferred], then the first method. */
internal fun shownMethod(
    methods: List<OryNodeGroup>,
    selected: OryNodeGroup?,
    active: OryNodeGroup?,
    preferred: OryNodeGroup?,
): OryNodeGroup? = listOfNotNull(selected, active, preferred).firstOrNull { it in methods } ?: methods.firstOrNull()

/**
 * Methods this app does not offer in the generic form: social sign-in and SSO
 * continue in a browser, and OryClient cannot complete device keys, passkeys,
 * security keys, captchas or magic links.
 */
private val hiddenGroups = setOf(
    OryNodeGroup.DeviceAuthn,
    OryNodeGroup.Oidc,
    OryNodeGroup.Saml,
    OryNodeGroup.Passkey,
    OryNodeGroup.Webauthn,
    OryNodeGroup.Captcha,
    OryNodeGroup.Link,
)

private fun methodTitle(method: OryNodeGroup): String = when (method) {
    OryNodeGroup.Password -> "Password"
    OryNodeGroup.Code -> "Email code"
    OryNodeGroup.Totp -> "Authenticator"
    OryNodeGroup.LookupSecret -> "Backup codes"
    OryNodeGroup.Profile -> "Profile"
    else -> method.value
}

@Composable
private fun FlowNodeRow(
    flow: OryFlow,
    node: OryNode,
    value: (OryInputField) -> String,
    onValueChange: (OryInputField, String) -> Unit,
    enabled: Boolean,
) {
    when (val content = node.content) {
        is OryNodeContent.Input -> FlowInputRow(content.field, node.messages, value, onValueChange, enabled)
        is OryNodeContent.Text -> when (node.id) {
            TOTP_SECRET_NODE -> TotpSecretRow(content.text)
            // The codes arrive as one text node; `lookupSecrets` reads them one by one.
            LOOKUP_SECRETS_NODE -> LookupSecretsRow(flow.lookupSecrets)
            else -> Text(content.message.localizedText(LocalContext.current))
        }

        // The authenticator app QR code arrives inline; `totpSetup` decodes it.
        is OryNodeContent.Image ->
            if (node.id == TOTP_QR_NODE) {
                flow.totpSetup?.let { TotpQrCode(it.qrCodePng) }
            } else {
                Text(content.url)
            }

        is OryNodeContent.Link -> {
            val uriHandler = LocalUriHandler.current
            Text(
                text = content.label.localizedText(LocalContext.current),
                color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable(enabled = enabled) { uriHandler.openUri(content.url) },
            )
        }
    }
}

private const val TOTP_QR_NODE = "totp_qr"
private const val TOTP_SECRET_NODE = "totp_secret_key"
private const val LOOKUP_SECRETS_NODE = "lookup_secret_codes"

/**
 * The backup codes, with used ones struck through, and a button that copies the
 * unused ones so the user can store them in a password manager.
 */
@Composable
private fun LookupSecretsRow(secrets: List<OryLookupSecret>) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Store these codes somewhere safe. Each one signs you in once.")
        for (pair in secrets.chunked(2)) {
            Row(Modifier.fillMaxWidth()) {
                for (secret in pair) {
                    Text(
                        text = secret.code ?: "used",
                        fontFamily = FontFamily.Monospace,
                        textDecoration = if (secret.isUsed) TextDecoration.LineThrough else TextDecoration.None,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        TextButton(
            onClick = {
                val codes = secrets.mapNotNull { it.code }.joinToString("\n")
                scope.launch { clipboard.setClipEntry(ClipEntry(sensitiveClip("Backup codes", codes))) }
            },
        ) { Text("Copy unused codes") }
    }
}

@Composable
private fun TotpQrCode(png: ByteArray) {
    val bitmap = remember(png) { BitmapFactory.decodeByteArray(png, 0, png.size)?.asImageBitmap() } ?: return
    Image(
        bitmap = bitmap,
        contentDescription = "QR code for your authenticator app",
        filterQuality = FilterQuality.None,
        modifier = Modifier.size(220.dp),
    )
}

/**
 * The secret for an authenticator app on this phone, which cannot scan its own
 * screen. Copying it lets the user paste it into the app.
 */
@Composable
private fun TotpSecretRow(secret: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Or enter this key in your authenticator app:")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(secret, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
            TextButton(
                onClick = {
                    scope.launch { clipboard.setClipEntry(ClipEntry(sensitiveClip("Authenticator key", secret))) }
                },
            ) { Text("Copy") }
        }
    }
}

/** Marked sensitive, so Android 13 and later hide it in the clipboard preview. */
private fun sensitiveClip(label: String, text: String): ClipData = ClipData.newPlainText(label, text).apply {
    val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ClipDescription.EXTRA_IS_SENSITIVE
    } else {
        "android.content.extra.IS_SENSITIVE"
    }
    description.extras = PersistableBundle().apply { putBoolean(key, true) }
}

@Composable
private fun FlowInputRow(
    field: OryInputField,
    messages: List<OryUiMessage>,
    value: (OryInputField) -> String,
    onValueChange: (OryInputField, String) -> Unit,
    enabled: Boolean,
) {
    val label = field.label?.localizedText(LocalContext.current) ?: field.name.wireName
    when (field.kind) {
        OryInputField.Kind.Checkbox -> {
            val checked = value(field) == "true"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(label, modifier = Modifier.weight(1f))
                Switch(
                    checked = checked,
                    onCheckedChange = { onValueChange(field, if (it) "true" else "false") },
                    enabled = enabled && !field.isDisabled,
                )
            }
        }

        else -> OutlinedTextField(
            value = value(field),
            onValueChange = { onValueChange(field, it) },
            label = { Text(label) },
            singleLine = true,
            enabled = enabled && !field.isDisabled,
            visualTransformation = passwordTransformation(field),
            keyboardOptions = keyboardOptions(field),
            modifier = Modifier.fillMaxWidth().then(autofill(field)),
        )
    }

    for (message in messages) {
        MessageText(message)
    }
}

@Composable
private fun MessageText(message: OryUiMessage) {
    val color = if (message.kind == OryUiMessage.Kind.Error) {
        androidx.compose.material3.MaterialTheme.colorScheme.error
    } else {
        androidx.compose.material3.MaterialTheme.colorScheme.onSurface
    }
    Text(message.localizedText(LocalContext.current), color = color)
}

private fun passwordTransformation(field: OryInputField): VisualTransformation =
    if (field.kind == OryInputField.Kind.Password) {
        PasswordVisualTransformation()
    } else {
        VisualTransformation.None
    }

private fun autofill(field: OryInputField): Modifier {
    val type = autofillContentType(field) ?: return Modifier
    return Modifier.semantics { contentType = type }
}

// Without a type on every field, a password manager guesses and can fill the password into the identifier.
internal fun autofillContentType(field: OryInputField): ContentType? = when {
    isOneTimeCode(field) -> ContentType.SmsOtpCode
    isUnhintedIdentifier(field) -> ContentType.Username
    else -> when (field.autocomplete) {
        OryInputField.Autocomplete.Username, OryInputField.Autocomplete.UsernameWebauthn -> ContentType.Username
        OryInputField.Autocomplete.Email -> ContentType.EmailAddress
        OryInputField.Autocomplete.Telephone -> ContentType.PhoneNumber
        OryInputField.Autocomplete.CurrentPassword -> ContentType.Password
        OryInputField.Autocomplete.NewPassword -> ContentType.NewPassword
        else -> when (field.kind) {
            OryInputField.Kind.Password -> ContentType.Password
            OryInputField.Kind.Email -> ContentType.EmailAddress
            else -> null
        }
    }
}

internal fun keyboardOptions(field: OryInputField): KeyboardOptions =
    if (field.kind == OryInputField.Kind.Password) {
        KeyboardOptions(keyboardType = KeyboardType.Password)
    } else {
        KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = keyboardType(field),
        )
    }

private fun isOneTimeCode(field: OryInputField): Boolean =
    field.autocomplete == OryInputField.Autocomplete.OneTimeCode || field.name == OryFieldName.TotpCode

// Ory sends the sign-in identifier and the recovery address, an email address or
// a phone number, as plain text without an autocomplete attribute.
private fun isUnhintedIdentifier(field: OryInputField): Boolean =
    (field.name == OryFieldName.Identifier || field.name == OryFieldName.RecoveryAddress) && field.autocomplete == null

private fun keyboardType(field: OryInputField): KeyboardType = when {
    isOneTimeCode(field) -> keyboardTypeForCode(field)
    isUnhintedIdentifier(field) -> KeyboardType.Email
    else -> keyboardTypeForKind(field)
}

private fun keyboardTypeForCode(field: OryInputField): KeyboardType = when (field.inputMode) {
    null, OryInputField.InputMode.Numeric -> KeyboardType.Number
    else -> KeyboardType.Ascii
}

private fun keyboardTypeForKind(field: OryInputField): KeyboardType = when (field.kind) {
    OryInputField.Kind.Email -> KeyboardType.Email
    OryInputField.Kind.Password -> KeyboardType.Password
    OryInputField.Kind.Number -> KeyboardType.Number
    OryInputField.Kind.Telephone -> KeyboardType.Phone
    OryInputField.Kind.Url -> KeyboardType.Uri
    else -> KeyboardType.Text
}
