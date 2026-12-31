package sh.ory.oryclient.internal.mappers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class FirstFactorDeviceMethodsTest {

    private fun login(fixture: String): OryFlow =
        FlowMapper.login(OryJson.decodeFromString(LoginFlow.serializer(), Fixtures.load(fixture)))

    @Test
    fun `the Android entry of the options lists the device methods that sign in without a password`() {
        val flow = login("login-flow-deviceauthn-first-factor")

        assertEquals(
            setOf(OryDeviceAuthenticationMethod.Pin, OryDeviceAuthenticationMethod.Biometric),
            flow.firstFactorDeviceMethods,
        )
    }

    @Test
    fun `a settings flow lists the device methods that sign in without a password too`() {
        // Ory adds the options node to API settings flows, so an app can tell before enrolling
        // whether a key with biometrics will sign in without a password.
        val flow = FlowMapper.settings(
            OryJson.decodeFromString(SettingsFlow.serializer(), Fixtures.load("settings-flow-deviceauthn")),
        )

        assertEquals(
            setOf(OryDeviceAuthenticationMethod.Pin, OryDeviceAuthenticationMethod.Biometric),
            flow.firstFactorDeviceMethods,
        )
    }

    @Test
    fun `a device flow without the options node lists no first-factor device method`() {
        assertTrue(login("login-flow-deviceauthn").firstFactorDeviceMethods.isEmpty())
    }

    @Test
    fun `a flow without device authentication lists no first-factor device method`() {
        assertTrue(login("login-flow").firstFactorDeviceMethods.isEmpty())
    }

    @Test
    fun `options for other platforms only list no Android method`() {
        val flow = OryJson.decodeFromString(
            LoginFlow.serializer(),
            Fixtures.load("login-flow-deviceauthn-first-factor").replace("\\\"Android\\\":[\\\"pin\\\",\\\"platform\\\"],", ""),
        ).let(FlowMapper::login)

        assertTrue(flow.firstFactorDeviceMethods.isEmpty())
    }

    @Test
    fun `options without a list are no list, not an empty one`() {
        listOf(null, "", "{}", "{\"first_factor_user_verification\":null}", "not json").forEach { options ->
            assertNull(DeviceAuthnOptionsMapper.firstFactorMethods(options), "options: $options")
        }
    }

    @Test
    fun `a list that admits no Android key is an empty list`() {
        listOf(
            "{\"first_factor_user_verification\":{\"iOS\":[],\"Android\":[]}}",
            "{\"first_factor_user_verification\":{\"iOS\":[\"pin\",\"platform\"]}}",
            "{\"first_factor_user_verification\":{\"Android\":[\"some_future_verification\"]}}",
        ).forEach { options ->
            assertEquals(emptySet(), DeviceAuthnOptionsMapper.firstFactorMethods(options), "options: $options")
        }
    }

    @Test
    fun `a list with the Android PIN only lists only PIN keys`() {
        val options = "{\"first_factor_user_verification\":{\"iOS\":[\"pin\",\"platform\"],\"Android\":[\"pin\"]}}"

        assertEquals(setOf(OryDeviceAuthenticationMethod.Pin), DeviceAuthnOptionsMapper.firstFactorMethods(options))
    }

    @Test
    fun `a flow built for previews keeps the methods it is given`() {
        val flow = OryFlow(
            id = "login-1",
            kind = OryFlowKind.LOGIN,
            firstFactorDeviceMethods = setOf(OryDeviceAuthenticationMethod.Biometric),
        )

        assertEquals(setOf(OryDeviceAuthenticationMethod.Biometric), flow.firstFactorDeviceMethods)
    }
}
