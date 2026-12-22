package sh.ory.oryclient

import java.util.Objects

/**
 * The Ory UI group a node belongs to: which authentication method renders it.
 *
 * An open set: a group added by a newer Ory version arrives with its wire
 * [value] intact, so its nodes still render and an app can match it by value.
 * Compare with the constants; a `when` over groups needs an `else` branch.
 *
 * @property value The group name as sent by Ory, for example `password`.
 */
@JvmInline
public value class OryNodeGroup(public val value: String) {

    override fun toString(): String = value

    public companion object {
        /** Fields shared by every method, such as the CSRF token. */
        public val Default: OryNodeGroup = OryNodeGroup("default")

        /** Password sign-in, registration and password changes. */
        public val Password: OryNodeGroup = OryNodeGroup("password")

        /**
         * Social sign-in through OpenID Connect providers.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val Oidc: OryNodeGroup = OryNodeGroup("oidc")

        /** Identity traits, such as the name or email address. */
        public val Profile: OryNodeGroup = OryNodeGroup("profile")

        /**
         * Recovery and verification by magic link.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val Link: OryNodeGroup = OryNodeGroup("link")

        /**
         * One-time codes sent by email or SMS: sign-in and registration without a
         * password, recovery and verification. See [OryFlow.resendCodeAction].
         */
        public val Code: OryNodeGroup = OryNodeGroup("code")

        /**
         * Time-based one-time passwords from an authenticator app: a second factor
         * in login, and linking or unlinking the app in settings. See
         * [OryFlow.totpSetup] and [OryFlow.totpUnlinkAction].
         */
        public val Totp: OryNodeGroup = OryNodeGroup("totp")

        /**
         * Backup codes: a second factor in login, and creating, showing and turning
         * off the codes in settings. See [OryFlow.lookupSecrets].
         */
        public val LookupSecret: OryNodeGroup = OryNodeGroup("lookup_secret")

        /**
         * Security keys and platform authenticators used as a second factor.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val Webauthn: OryNodeGroup = OryNodeGroup("webauthn")

        /**
         * Passkeys.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val Passkey: OryNodeGroup = OryNodeGroup("passkey")

        /**
         * The identifier step of an identifier-first login: the identifier field and
         * its Continue button. Not a method of its own, so it is never in
         * [OryFlow.availableMethods]; render it with the shared fields.
         */
        public val IdentifierFirst: OryNodeGroup = OryNodeGroup("identifier_first")

        /**
         * A captcha challenge.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val Captcha: OryNodeGroup = OryNodeGroup("captcha")

        /**
         * SAML single sign-on.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val Saml: OryNodeGroup = OryNodeGroup("saml")

        /**
         * Device authentication with this device's key.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val DeviceAuthn: OryNodeGroup = OryNodeGroup("deviceauthn")

        /**
         * OAuth2 consent.
         * OryClient cannot complete this method: hide the actions in this group.
         */
        public val Oauth2Consent: OryNodeGroup = OryNodeGroup("oauth2_consent")
    }
}

/** A renderable element of a server-driven flow UI. */
public class OryNode(
    public val id: String,
    public val group: OryNodeGroup,
    public val messages: List<OryUiMessage> = emptyList(),
    public val content: OryNodeContent,
) {
    /**
     * The input field of this node, or `null` when it renders text, an image or a
     * link.
     */
    public val inputField: OryInputField?
        get() = (content as? OryNodeContent.Input)?.field

    override fun equals(other: Any?): Boolean =
        other is OryNode &&
            id == other.id &&
            group == other.group &&
            messages == other.messages &&
            content == other.content

    override fun hashCode(): Int = Objects.hash(id, group, messages, content)

    override fun toString(): String = "OryNode(id=$id, group=$group, messages=$messages, content=$content)"
}

/**
 * What to render for an [OryNode].
 *
 * A `when` over the content can be exhaustive. A node of a type this library
 * does not render is left out of [OryFlow.nodes]. Supporting a new type adds a
 * subtype, which the changelog lists as a breaking change.
 */
public sealed interface OryNodeContent {
    /**
     * An interactive form field.
     *
     * @property field The field to render and to read the user's value for.
     */
    public class Input(public val field: OryInputField) : OryNodeContent {
        override fun equals(other: Any?): Boolean = other is Input && field == other.field

        override fun hashCode(): Int = field.hashCode()

        override fun toString(): String = "Input(field=$field)"
    }

    /**
     * A block of informational text.
     *
     * @property message The text with its message id and context, for example the
     *   backup codes of [OryFlow.lookupSecrets] in its `secrets` context. Show its
     *   [OryUiMessage.localizedText], which is in the app's language.
     */
    public class Text(public val message: OryUiMessage) : OryNodeContent {
        /**
         * Ory's English text, the same as [message]'s [OryUiMessage.text]. Show
         * [message]'s [OryUiMessage.localizedText] to users instead.
         */
        public val text: String
            get() = message.text

        override fun equals(other: Any?): Boolean = other is Text && message == other.message

        override fun hashCode(): Int = message.hashCode()

        override fun toString(): String = "Text(message=$message)"
    }

    /**
     * An image to display, for example the QR code of a TOTP setup.
     *
     * `toString` leaves out the contents of a `data:` URI, because the TOTP QR
     * code encodes the authenticator app secret.
     *
     * @property url The image URL, often a `data:` URI.
     */
    public class Image(public val url: String) : OryNodeContent {
        override fun equals(other: Any?): Boolean = other is Image && url == other.url

        override fun hashCode(): Int = url.hashCode()

        override fun toString(): String =
            if (url.startsWith("data:")) "Image(url=data:…, length=${url.length})" else "Image(url=$url)"
    }

    /**
     * A link the user can follow, for example "Continue" after a verification.
     *
     * ```kotlin
     * Text(
     *     text = content.label.localizedText(LocalContext.current),
     *     modifier = Modifier.clickable { uriHandler.openUri(content.url) },
     * )
     * ```
     *
     * @property label The link text with its message id and context. Show its
     *   [OryUiMessage.localizedText], which is in the app's language.
     * @property url The link target.
     */
    public class Link(public val label: OryUiMessage, public val url: String) : OryNodeContent {
        override fun equals(other: Any?): Boolean = other is Link && label == other.label && url == other.url

        override fun hashCode(): Int = Objects.hash(label, url)

        override fun toString(): String = "Link(label=$label, url=$url)"
    }
}
