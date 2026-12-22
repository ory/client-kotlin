package sh.ory.oryclient.internal.mappers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.builtins.ListSerializer
import sh.ory.oryclient.OrySettingsHandle
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.internal.dto.ContinueWith
import sh.ory.oryclient.internal.network.OryJson

class ContinuationMapperTest {

    private fun items(json: String): List<ContinueWith> =
        OryJson.decodeFromString(ListSerializer(ContinueWith.serializer()), json)

    @Test
    fun `every hand-off the client acts on is read`() {
        // Given the four continue_with items Kratos sends to native apps
        val continuation = ContinuationMapper.map(
            items(
                """[
                {"action": "set_ory_session_token", "ory_session_token": "ory_st_1"},
                {"action": "show_verification_ui", "flow": {"id": "verification-1", "verifiable_address": "user@example.com", "url": "https://example.com/v"}},
                {"action": "show_settings_ui", "flow": {"id": "settings-1", "url": "https://example.com/s"}},
                {"action": "show_recovery_ui", "flow": {"id": "recovery-1", "url": "https://example.com/r"}}
                ]""",
            ),
        )

        // Then each one lands in its own field
        assertEquals(
            FlowContinuation(
                sessionToken = "ory_st_1",
                verification = OryVerificationHandle(flowId = "verification-1", address = "user@example.com"),
                settings = OrySettingsHandle("settings-1"),
                recoveryFlowId = "recovery-1",
            ),
            continuation,
        )
    }

    @Test
    fun `the first item of each kind wins and unknown items are skipped`() {
        val continuation = ContinuationMapper.map(
            items(
                """[
                {"action": "redirect_browser_to", "redirect_browser_to": "https://example.com"},
                {"action": "something_new", "data": {}},
                {"action": "show_settings_ui", "flow": {"id": "first"}},
                {"action": "show_settings_ui", "flow": {"id": "second"}}
                ]""",
            ),
        )

        assertEquals(FlowContinuation(settings = OrySettingsHandle("first")), continuation)
    }

    @Test
    fun `no items is an empty continuation`() {
        assertEquals(FlowContinuation(), ContinuationMapper.map(emptyList()))
    }
}
