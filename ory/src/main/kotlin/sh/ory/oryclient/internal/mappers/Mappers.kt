package sh.ory.oryclient.internal.mappers

import java.time.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import sh.ory.oryclient.OryAuthenticatedSession
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclient.OryEnrolledDevice
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryFlowState
import sh.ory.oryclient.OryIdentity
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryJsonValue
import sh.ory.oryclient.OryNode
import sh.ory.oryclient.OryNodeContent
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.OrySubmission
import sh.ory.oryclient.OryUiMessage
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.internal.dto.DeviceAuthnOptions
import sh.ory.oryclient.internal.dto.Identity
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.dto.RecoveryFlow
import sh.ory.oryclient.internal.dto.RegistrationFlow
import sh.ory.oryclient.internal.dto.Session
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.dto.UiContainer
import sh.ory.oryclient.internal.dto.VerificationFlow
import sh.ory.oryclient.internal.dto.UiNodeAttributes
import sh.ory.oryclient.internal.dto.UiNodeMeta
import sh.ory.oryclient.internal.dto.UiText
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.internal.repositories.ListedDeviceKey

internal object MessageMapper {
    fun map(text: UiText): OryUiMessage =
        OryUiMessage(
            id = OryUiMessageId(text.id),
            text = text.text,
            kind = OryUiMessage.Kind(text.type),
            context = (text.context as? JsonObject)?.mapValues { JsonValueMapper.map(it.value) }.orEmpty(),
        )
}

internal object JsonValueMapper {
    fun map(element: JsonElement): OryJsonValue = when (element) {
        is JsonObject -> OryJsonValue.ObjectValue(element.mapValues { map(it.value) })
        is JsonArray -> OryJsonValue.ArrayValue(element.map(::map))
        JsonNull -> OryJsonValue.Null
        is JsonPrimitive -> primitive(element)
    }

    private fun primitive(element: JsonPrimitive): OryJsonValue {
        if (element.isString) return OryJsonValue.StringValue(element.content)
        element.booleanOrNull?.let { return OryJsonValue.BooleanValue(it) }
        if (element.content.none { it in ".eE" }) element.longOrNull?.let { return OryJsonValue.IntValue(it) }
        element.doubleOrNull?.let { return OryJsonValue.DoubleValue(it) }
        return OryJsonValue.StringValue(element.content)
    }
}

internal object SessionMapper {
    fun map(dto: Session): OrySession = OrySession(
        id = dto.id,
        isActive = dto.active ?: false,
        expiresAt = parseInstant(dto.expiresAt),
        authenticatedAt = parseInstant(dto.authenticatedAt),
        authenticatorAssuranceLevel = OryAuthenticatorAssuranceLevel.parse(dto.authenticatorAssuranceLevel),
        identity = dto.identity?.let(IdentityMapper::map),
    )
}

internal object EnrolledDeviceMapper {
    private const val LOCKED = "locked"

    fun map(key: ListedDeviceKey, thisDeviceKeyId: String?): OryEnrolledDevice = OryEnrolledDevice(
        clientKeyId = key.clientKeyId,
        name = key.name,
        enrolledAt = key.createdAt,
        platform = OryEnrolledDevice.Platform(key.platform),
        userVerification = key.userVerification?.let(::OryDeviceUserVerification) ?: OryDeviceUserVerification.None,
        isLocked = key.state == LOCKED,
        isCurrentDevice = key.clientKeyId == thisDeviceKeyId,
    )
}

internal object IdentityMapper {
    // Traits are schema-defined free-form JSON, preserved as raw JSON for the
    // integrator to decode into their own type.
    fun map(dto: Identity): OryIdentity = OryIdentity(
        id = dto.id,
        schemaId = dto.schemaId,
        traitsJson = dto.traits?.toString() ?: "{}",
    )
}

internal object FlowMapper {

    private const val DEVICE_OPTIONS_NODE = "deviceauthn_options"
    private const val ANDROID = "Android"

    fun login(dto: LoginFlow): OryFlow =
        make(
            dto.id,
            dto.expiresAt,
            dto.active,
            dto.state,
            dto.ui,
            OryFlowKind.LOGIN,
            requestedAal = dto.requestedAal?.let(OryAuthenticatorAssuranceLevel::parse),
            isRefresh = dto.refresh == true,
        )

    fun registration(dto: RegistrationFlow): OryFlow =
        make(dto.id, dto.expiresAt, dto.active, dto.state, dto.ui, OryFlowKind.REGISTRATION)

    fun verification(dto: VerificationFlow): OryFlow =
        make(dto.id, dto.expiresAt, dto.active, dto.state, dto.ui, OryFlowKind.VERIFICATION)

    fun recovery(dto: RecoveryFlow): OryFlow =
        make(dto.id, dto.expiresAt, dto.active, dto.state, dto.ui, OryFlowKind.RECOVERY)

    fun settings(dto: SettingsFlow): OryFlow =
        make(dto.id, dto.expiresAt, dto.active, dto.state, dto.ui, OryFlowKind.SETTINGS)

    private fun make(
        id: String,
        expiresAt: String?,
        active: String?,
        state: String?,
        ui: UiContainer,
        kind: OryFlowKind,
        requestedAal: OryAuthenticatorAssuranceLevel? = null,
        isRefresh: Boolean = false,
    ): OryFlow {
        val values = LinkedHashMap<String, String>()
        val nodes = mutableListOf<OryNode>()
        val actions = mutableListOf<OryInputField>()
        var submittedIdentifier: String? = null

        for (node in ui.nodes) {
            val group = OryNodeGroup(node.group)
            val messages = node.messages.map(MessageMapper::map)
            when (val attributes = node.attributes) {
                is UiNodeAttributes.Input -> {
                    val field = inputField(attributes, node.meta, group)
                    when {
                        field.kind.isSubmit -> actions += field
                        field.kind == OryInputField.Kind.Hidden -> {
                            // Kratos can send several hidden inputs of one name, such as one identifier
                            // per address of a second-factor code step, and reads the first, as a
                            // browser submits it.
                            values.putIfAbsent(field.name.wireName, field.value ?: "")
                            // Ory hides the identifier input once an identifier-first login is past its first step.
                            if (group == OryNodeGroup.IdentifierFirst && field.name == OryFieldName.Identifier) {
                                submittedIdentifier = field.value?.takeIf { it.isNotEmpty() }
                            }
                        }
                        else -> {
                            values.putIfAbsent(field.name.wireName, field.value ?: "")
                            nodes += OryNode(
                                id = field.name.wireName,
                                group = group,
                                messages = messages,
                                content = OryNodeContent.Input(field),
                            )
                        }
                    }
                }

                is UiNodeAttributes.Text ->
                    nodes += OryNode(attributes.id, group, messages, OryNodeContent.Text(MessageMapper.map(attributes.text)))

                is UiNodeAttributes.Image ->
                    if (attributes.src.isNotBlank()) {
                        nodes += OryNode(attributes.id, group, messages, OryNodeContent.Image(attributes.src))
                    }

                is UiNodeAttributes.Anchor ->
                    if (attributes.href.isNotBlank()) {
                        nodes += OryNode(
                            attributes.id,
                            group,
                            messages,
                            OryNodeContent.Link(MessageMapper.map(attributes.title), attributes.href),
                        )
                    }

                // A node type this SDK version does not know: skip it and keep
                // the rest of the flow renderable.
                is UiNodeAttributes.Unknown -> Unit
            }
        }

        return OryFlow(
            id = id,
            kind = kind,
            expiresAt = parseInstant(expiresAt),
            messages = ui.messages.map(MessageMapper::map),
            nodes = nodes,
            actions = actions,
            activeMethod = active?.takeIf { it.isNotEmpty() }?.let(::OryNodeGroup),
            state = state?.takeIf { it.isNotEmpty() }?.let(::OryFlowState),
            submittedIdentifier = submittedIdentifier,
            requestedAal = requestedAal,
            isRefresh = isRefresh,
            firstFactorDeviceMethods = firstFactorDeviceMethods(values[DEVICE_OPTIONS_NODE]),
            requiresCaptcha = ui.nodes.any { OryNodeGroup(it.group) == OryNodeGroup.Captcha },
            submission = OrySubmission(action = ui.action, method = ui.method, values = values),
        )
    }

    // The hidden `deviceauthn_options` node holds plain JSON; its "Android" entry lists the user
    // verifications of the keys that can sign in without a password.
    private fun firstFactorDeviceMethods(options: String?): Set<OryDeviceAuthenticationMethod> {
        if (options.isNullOrBlank()) return emptySet()
        val decoded = try {
            OryJson.decodeFromString(DeviceAuthnOptions.serializer(), options)
        } catch (_: SerializationException) {
            return emptySet()
        } catch (_: IllegalArgumentException) {
            return emptySet()
        }
        return decoded.firstFactorUserVerification?.get(ANDROID).orEmpty().mapNotNull { verification ->
            when (verification) {
                "pin" -> OryDeviceAuthenticationMethod.Pin
                "platform" -> OryDeviceAuthenticationMethod.Biometric
                else -> null
            }
        }.toSet()
    }

    private fun inputField(attributes: UiNodeAttributes.Input, meta: UiNodeMeta, group: OryNodeGroup): OryInputField =
        OryInputField(
            name = OryFieldName(attributes.name),
            kind = OryInputField.Kind(attributes.type),
            label = (attributes.label ?: meta.label)?.let(MessageMapper::map),
            value = stringValue(attributes.value),
            isRequired = attributes.required,
            isDisabled = attributes.disabled,
            autocomplete = attributes.autocomplete?.let(OryInputField::Autocomplete),
            options = attributes.options.map { OryInputField.Option(stringValue(it.value) ?: "") },
            group = group,
        )

    private fun stringValue(value: JsonElement?): String? {
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive is kotlinx.serialization.json.JsonNull) return null
        return primitive.content
    }
}

internal fun parseInstant(wire: String?): Instant? =
    wire?.let { runCatching { Instant.parse(it) }.getOrNull() }
