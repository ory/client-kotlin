package sh.ory.oryclient

import android.content.Context
import android.content.res.Configuration
import android.icu.util.TimeZone
import android.os.LocaleList
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.localization.OryLocalizer
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.OryJson

class LocalizationTest {

    private val english = context("en-US")
    private val german = context("de-DE")
    private val polish = context("pl-PL")

    private fun context(languageTag: String): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocales(LocaleList(Locale.forLanguageTag(languageTag)))
        return base.createConfigurationContext(configuration)
    }

    private fun message(id: Long, text: String, context: Map<String, OryJsonValue> = emptyMap()) =
        OryUiMessage(OryUiMessageId(id), text, OryUiMessage.Kind.Error, context)

    private fun strings(values: List<String>) = OryJsonValue.ArrayValue(values.map(OryJsonValue::StringValue))

    @Test
    fun describesExceptionsInTheContextLanguage() {
        // Given
        val error = OryClientException.NotAuthenticated()

        // When / Then
        assertEquals("You are not signed in.", error.localizedDescription(english))
        assertEquals("Sie sind nicht angemeldet.", error.localizedDescription(german))
        assertEquals("Musisz się zalogować.", error.localizedDescription(polish))
    }

    @Test
    fun describesACaptchaRejection() {
        // Given
        val error = OryClientException.CaptchaRequired()

        // When / Then
        assertEquals("This form is protected by a captcha, which this app cannot show.", error.localizedDescription(english))
        assertEquals("Dieses Formular ist durch ein Captcha geschützt, das diese App nicht anzeigen kann.", error.localizedDescription(german))
    }

    @Test
    fun keepsTheEnglishMessageForLogs() {
        // Given
        val error = OryClientException.Network(IOException("timeout"))

        // When / Then
        assertEquals("Wystąpił błąd sieci.", error.localizedDescription(polish))
        assertEquals("A network error occurred: timeout", error.message)
    }

    @Test
    fun describesNestedAndCountedExceptions() {
        // Given
        val stepUp = OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(OryClientException.NotAuthenticated())
        val tooShort = OryClientException.PinPolicyViolation(OryPinPolicy.Violation.TooShort(minimumLength = 5))

        // When / Then
        assertEquals(
            "To urządzenie zostało skonfigurowane, ale weryfikacja za jego pomocą nie powiodła się: Musisz się zalogować.",
            stepUp.localizedDescription(polish),
        )
        assertEquals("Wybierz PIN, który ma co najmniej 5 znaków.", tooShort.localizedDescription(polish))
        assertEquals("Verwenden Sie eine PIN mit mindestens 5 Zeichen.", tooShort.localizedDescription(german))
    }

    @Test
    fun describesServerErrorsWithTheirFirstMessage() {
        // Given
        val withMessage = OryClientException.Server(
            400,
            null,
            listOf(message(4_000_003, "length must be >= 8, but got 3", mapOf("min_length" to OryJsonValue.IntValue(8), "actual_length" to OryJsonValue.IntValue(3)))),
        )
        val withoutMessage = OryClientException.Server(500, null, emptyList())

        // When / Then
        assertEquals("Die Länge muss >= 8 sein, 3 erhalten.", withMessage.localizedDescription(german))
        assertEquals("Serwer zwrócił błąd (kod 500).", withoutMessage.localizedDescription(polish))
    }

    @Test
    fun localizesFieldAndLinkLabels() {
        // Given a flow whose password field and link carry the labels Kratos sends.
        val flow = FlowMapper.login(
            OryJson.decodeFromString(
                LoginFlow.serializer(),
                """
                {
                  "id": "f",
                  "ui": {
                    "action": "https://example.com/x",
                    "method": "POST",
                    "nodes": [
                      {
                        "type": "input", "group": "password", "messages": [],
                        "meta": {"label": {"id": 1070001, "text": "Password", "type": "info"}},
                        "attributes": {"node_type": "input", "name": "password", "type": "password"}
                      },
                      {
                        "type": "a", "group": "default", "messages": [], "meta": {},
                        "attributes": {
                          "node_type": "a", "id": "continue", "href": "https://example.com/next",
                          "title": {"id": 1070009, "text": "Continue", "type": "info"}
                        }
                      }
                    ]
                  }
                }
                """.trimIndent(),
            ),
        )

        // When
        val password = assertNotNull(flow.nodes[0].inputField?.label)
        val link = assertIs<OryNodeContent.Link>(flow.nodes[1].content).label

        // Then
        assertEquals("Passwort", password.localizedText(german))
        assertEquals("Hasło", password.localizedText(polish))
        assertEquals("Weiter", link.localizedText(german))
        assertEquals("Kontynuuj", link.localizedText(polish))
    }

    @Test
    fun translatesTheProperty() {
        // Given
        val message = message(4_000_002, "Please enter the password and try again.", mapOf("property" to OryJsonValue.StringValue("password")))

        // When / Then
        assertEquals("Please enter the password and try again.", message.localizedText(english))
        assertEquals("Brakuje pola hasło.", message.localizedText(polish))
    }

    @Test
    fun joinsListsForTheLanguage() {
        // Given
        val message = message(
            4_000_026,
            "expected string,number, but got boolean",
            mapOf("allowed_types" to strings(listOf("string", "number")), "actual_type" to OryJsonValue.StringValue("boolean")),
        )

        // When / Then
        assertEquals("expected string and number, but got boolean", message.localizedText(english))
        assertEquals("erwartete string und number, boolean gefunden.", message.localizedText(german))
    }

    @Test
    fun dropsTheSentencesOfEmptyLists() {
        val cases = listOf(
            Triple(emptyList<String>(), emptyList<String>(), ""),
            Triple(listOf("password"), emptyList(), " You can sign in using password."),
            Triple(emptyList(), listOf("Google", "GitHub"), " You can sign in using one of the following social sign in providers: Google and GitHub."),
        )
        for ((types, providers, ending) in cases) {
            // Given
            val message = message(
                4_000_028,
                "You tried signing in with jane@example.com which is already in use by another account.",
                mapOf(
                    "credential_identifier_hint" to OryJsonValue.StringValue("jane@example.com"),
                    "available_credential_types" to strings(types),
                    "available_oidc_providers" to strings(providers),
                ),
            )

            // When / Then
            assertEquals(
                "You tried signing in with jane@example.com which is already in use by another account.$ending",
                message.localizedText(english),
            )
        }
    }

    @Test
    fun usesExactPluralBranches() {
        fun minimum(count: Long) = message(
            4_000_048,
            "Please fill in at least one email field.",
            mapOf("min_properties" to OryJsonValue.IntValue(count), "property" to OryJsonValue.StringValue("email")),
        )

        assertEquals("Please fill in at least one email field.", minimum(1).localizedText(english))
        assertEquals("Please fill in at least 3 email fields.", minimum(3).localizedText(english))
        assertEquals("Wypełnij co najmniej 3 pola adres e-mail.", minimum(3).localizedText(polish))
        assertEquals("Wypełnij co najmniej 5 pól adres e-mail.", minimum(5).localizedText(polish))
    }

    @Test
    fun fillsInTimestamps() {
        // Given
        val now = System.currentTimeMillis() / 1000
        val recovered = message(1_060_001, "You successfully recovered your account.", mapOf("privileged_session_expires_at_unix" to OryJsonValue.DoubleValue(now + 9.5 * 60)))
        val throttled = message(4_010_012, "Too many failed login attempts.", mapOf("retry_at_unix" to OryJsonValue.IntValue(now + 5 * 60)))

        // When / Then
        assertTrue(recovered.localizedText(english).endsWith("within the next 10 minutes."), recovered.localizedText(english))
        assertEquals("Too many failed login attempts. Please try again in 5 minutes.", throttled.localizedText(english))
        assertEquals(
            "Zu viele fehlgeschlagene Anmeldeversuche. Bitte versuchen Sie es in 5 Minuten erneut.",
            throttled.localizedText(german),
        )
    }

    @Test
    fun formatsDatesForTheLanguageAndTimeZone() {
        // Given
        val utc = TimeZone.getTimeZone("UTC")
        val kiritimati = TimeZone.getTimeZone("Pacific/Kiritimati")
        val message = message(1_050_014, "Secret was used at 2020-06-15", mapOf("used_at" to OryJsonValue.StringValue("2020-06-15T12:00:00Z")))
        val withOffset = message(1_050_014, "Secret was used at 2020-06-15", mapOf("used_at" to OryJsonValue.StringValue("2020-06-15T12:00:00.5+02:00")))

        // When / Then
        assertEquals("Secret was used at June 15, 2020", OryLocalizer(english, utc).message(message))
        assertEquals("Geheimnis wurde am 15. Juni 2020 verwendet", OryLocalizer(german, utc).message(message))
        assertEquals("Secret was used at June 15, 2020", OryLocalizer(english, utc).message(withOffset))
        assertEquals("Secret was used at June 16, 2020", OryLocalizer(english, kiritimati).message(message))
    }

    @Test
    fun fallsBackToTheServerText() {
        // Given
        val unknown = message(9_999_999, "A message from a newer Ory version.")
        val withoutContext = message(4_000_003, "length must be >= 8, but got 3")
        val withoutNestedContext = message(4_000_048, "Please fill in at least 3 fields.", mapOf("min_properties" to OryJsonValue.IntValue(3)))
        val withUnreadableDate = message(1_050_014, "Secret was used at yesterday", mapOf("used_at" to OryJsonValue.StringValue("yesterday")))
        val withDateOutOfRange = message(1_050_014, "Secret was used at the end of time", mapOf("used_at" to OryJsonValue.StringValue("+999999999-12-31T23:59:59Z")))
        val aboutTheWholeForm = message(
            4_000_048,
            "Please fill in at least 2 fields.",
            mapOf("min_properties" to OryJsonValue.IntValue(2), "property" to OryJsonValue.StringValue("")),
        )

        // When / Then
        assertEquals("A message from a newer Ory version.", unknown.localizedText(german))
        assertEquals("length must be >= 8, but got 3", withoutContext.localizedText(german))
        assertEquals("Please fill in at least 3 fields.", withoutNestedContext.localizedText(german))
        assertEquals("Please fill in at least 2 fields.", aboutTheWholeForm.localizedText(english))
        assertEquals("Please fill in at least 2 fields.", aboutTheWholeForm.localizedText(german))
        assertEquals("Secret was used at yesterday", withUnreadableDate.localizedText(german))
        assertEquals("Secret was used at the end of time", withDateOutOfRange.localizedText(german))
        for (retryAt in listOf(OryJsonValue.DoubleValue(1e30), OryJsonValue.DoubleValue(Double.NaN), OryJsonValue.IntValue(Long.MAX_VALUE))) {
            val throttled = message(4_010_012, "Too many failed login attempts.", mapOf("retry_at_unix" to retryAt))
            assertEquals("Too many failed login attempts.", throttled.localizedText(german), retryAt.toString())
        }
    }

    @Test
    fun resolvesTheRenamedLocaleFolders() {
        val cases = mapOf("he-IL" to "he", "id-ID" to "id", "nb-NO" to "nb", "fil-PH" to "fil", "zh-CN" to "zh-Hans", "sr-Latn-RS" to "sr-Latn", "ckb-IQ" to "ckb")
        for ((languageTag, localization) in cases) {
            assertEquals(localization, context(languageTag).getString(R.string.ory_localization), languageTag)
        }
    }
}
