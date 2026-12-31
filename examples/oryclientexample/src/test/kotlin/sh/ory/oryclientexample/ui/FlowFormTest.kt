package sh.ory.oryclientexample.ui

import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryInputField.Autocomplete
import sh.ory.oryclient.OryInputField.Kind
import sh.ory.oryclient.OryNodeGroup

class FlowFormTest {

    private val methods = listOf(OryNodeGroup.Profile, OryNodeGroup.Password)

    @Test
    fun `the preferred method is shown when nothing else chose one`() {
        val shown = shownMethod(methods, selected = null, active = null, preferred = OryNodeGroup.Password)

        assertEquals(OryNodeGroup.Password, shown)
    }

    @Test
    fun `the user's choice wins over the preferred method`() {
        val shown = shownMethod(methods, selected = OryNodeGroup.Profile, active = null, preferred = OryNodeGroup.Password)

        assertEquals(OryNodeGroup.Profile, shown)
    }

    @Test
    fun `the method the flow is in the middle of wins over the preferred method`() {
        val shown = shownMethod(methods, selected = null, active = OryNodeGroup.Profile, preferred = OryNodeGroup.Password)

        assertEquals(OryNodeGroup.Profile, shown)
    }

    @Test
    fun `a preferred method the flow does not offer falls back to the first method`() {
        val shown = shownMethod(listOf(OryNodeGroup.Profile), selected = null, active = null, preferred = OryNodeGroup.Password)

        assertEquals(OryNodeGroup.Profile, shown)
    }

    @Test
    fun `the sign-in identifier is filled as a username`() {
        val identifier = field(OryFieldName.Identifier, Kind.Text, Autocomplete.Username)

        assertSame(ContentType.Username, autofillContentType(identifier))
    }

    @Test
    fun `the sign-in identifier without a hint, as Ory sends it, is filled as a username`() {
        val identifier = field(OryFieldName.Identifier, Kind.Text, autocomplete = null)

        assertSame(ContentType.Username, autofillContentType(identifier))
    }

    @Test
    fun `the sign-in identifier without a hint gets the email keyboard`() {
        val options = keyboardOptions(field(OryFieldName.Identifier, Kind.Text, autocomplete = null))

        assertEquals(KeyboardType.Email, options.keyboardType)
    }

    @Test
    fun `the passkey-marked identifier is filled as a username`() {
        val identifier = field(OryFieldName.Identifier, Kind.Text, Autocomplete.UsernameWebauthn)

        assertSame(ContentType.Username, autofillContentType(identifier))
    }

    @Test
    fun `the sign-in password is filled as the saved password`() {
        val password = field(OryFieldName.Password, Kind.Password, Autocomplete.CurrentPassword)

        assertSame(ContentType.Password, autofillContentType(password))
    }

    @Test
    fun `a registration password is filled as a new password`() {
        val password = field(OryFieldName.Password, Kind.Password, Autocomplete.NewPassword)

        assertSame(ContentType.NewPassword, autofillContentType(password))
    }

    @Test
    fun `a password field without a hint is filled as a password`() {
        val password = field(OryFieldName.Password, Kind.Password, autocomplete = null)

        assertSame(ContentType.Password, autofillContentType(password))
    }

    @Test
    fun `an email trait is filled as an email address`() {
        val email = field(OryFieldName("traits.email"), Kind.Email, Autocomplete.Email)

        assertSame(ContentType.EmailAddress, autofillContentType(email))
    }

    @Test
    fun `the TOTP code is filled as a one-time code`() {
        val code = field(OryFieldName.TotpCode, Kind.Text, autocomplete = null)

        assertSame(ContentType.SmsOtpCode, autofillContentType(code))
    }

    @Test
    fun `a text field without a hint gets no autofill type`() {
        val name = field(OryFieldName("traits.name"), Kind.Text, autocomplete = null)

        assertNull(autofillContentType(name))
    }

    @Test
    fun `the identifier is typed without capitals or autocorrection`() {
        val options = keyboardOptions(field(OryFieldName.Identifier, Kind.Text, Autocomplete.Username))

        assertEquals(KeyboardCapitalization.None, options.capitalization)
        assertEquals(false, options.autoCorrectEnabled)
    }

    @Test
    fun `a code gets the number keyboard only when it has only digits`() {
        fun keyboard(inputMode: OryInputField.InputMode?) = keyboardOptions(
            OryInputField(OryFieldName.Code, Kind.Text, autocomplete = Autocomplete.OneTimeCode, inputMode = inputMode),
        ).keyboardType

        assertEquals(KeyboardType.Number, keyboard(OryInputField.InputMode.Numeric))
        assertEquals(KeyboardType.Number, keyboard(null))
        assertEquals(KeyboardType.Ascii, keyboard(OryInputField.InputMode.Text))
        assertEquals(KeyboardType.Ascii, keyboard(OryInputField.InputMode("future-mode")))
    }

    private fun field(name: OryFieldName, kind: Kind, autocomplete: Autocomplete?): OryInputField =
        OryInputField(name = name, kind = kind, autocomplete = autocomplete)
}
