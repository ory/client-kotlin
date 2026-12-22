package sh.ory.oryclient

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class TotpTest {

    @Test
    fun `a settings flow that offers an authenticator app has its QR code and secret`() {
        // Given a settings flow with the TOTP setup nodes
        val flow = settings("settings-flow-totp-setup")

        // When the setup is read
        val setup = assertNotNull(flow.totpSetup)

        // Then it carries the decoded PNG and the secret
        assertContentEquals(PNG_SIGNATURE, setup.qrCodePng.copyOf(PNG_SIGNATURE.size))
        assertEquals("JBSWY3DPEHPK3PXP", setup.secret)
        assertNull(flow.totpUnlinkAction)
        assertEquals(
            listOf(OryNodeGroup.Profile, OryNodeGroup.Password, OryNodeGroup.Totp),
            flow.availableMethods,
        )
    }

    @Test
    fun `the setup is decoded once per flow`() {
        val flow = settings("settings-flow-totp-setup")

        assertSame(flow.totpSetup, flow.totpSetup)
    }

    @Test
    fun `a linked authenticator app offers the unlink action instead of a setup`() {
        val flow = settings("settings-flow-totp-linked")

        assertNull(flow.totpSetup)
        val unlink = assertNotNull(flow.totpUnlinkAction)
        assertEquals(OryFieldName.TotpUnlink, unlink.name)
        assertEquals("true", unlink.value)
    }

    @Test
    fun `a flow without TOTP nodes has no setup or unlink action`() {
        val flow = settings("settings-flow")

        assertNull(flow.totpSetup)
        assertNull(flow.totpUnlinkAction)
    }

    @Test
    fun `a QR code that is not a base64 data URL gives no setup`() {
        // Given TOTP nodes whose image is a plain URL
        val flow = OryFlow(
            id = "settings-1",
            kind = OryFlowKind.SETTINGS,
            nodes = listOf(
                OryNode("totp_qr", OryNodeGroup.Totp, content = OryNodeContent.Image("https://example.com/qr.png")),
                OryNode("totp_secret_key", OryNodeGroup.Totp, content = OryNodeContent.Text(OryUiMessage(OryUiMessageId(1050006), "JBSWY3DPEHPK3PXP", OryUiMessage.Kind.Info))),
            ),
        )

        // Then there is nothing to show
        assertNull(flow.totpSetup)
    }

    @Test
    fun `setups compare their bytes and secret`() {
        val png = Base64.getDecoder().decode("iVBORw0KGgo=")

        assertEquals(OryTotpSetup(png, "A"), OryTotpSetup(png.copyOf(), "A"))
        assertEquals(OryTotpSetup(png, "A").hashCode(), OryTotpSetup(png.copyOf(), "A").hashCode())
        assertNotEquals(OryTotpSetup(png, "A"), OryTotpSetup(png, "B"))
    }

    @Test
    fun `the secret and QR code stay out of the flow description`() {
        val flow = settings("settings-flow-totp-setup")

        val description = flow.toString() + flow.nodes.joinToString()

        assertFalse("JBSWY3DPEHPK3PXP" in description)
        assertFalse("iVBORw0KGgo" in description)
    }

    @Test
    fun `the secret stays out of the description`() {
        val setup = OryTotpSetup(byteArrayOf(1, 2), "JBSWY3DPEHPK3PXP")

        assertEquals(false, setup.toString().contains("JBSWY3DPEHPK3PXP"))
    }

    private fun settings(fixture: String): OryFlow =
        FlowMapper.settings(OryJson.decodeFromString(SettingsFlow.serializer(), Fixtures.load(fixture)))

    private companion object {
        val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
