package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals

class FlowOptionsTest {

    @Test
    fun `the configure block runs once when the options are created`() {
        // Given a block that counts its runs
        var runs = 0

        // When the options of every flow are created with it
        OryLoginFlowOptions { runs += 1 }
        OryRegistrationFlowOptions { runs += 1 }
        OryVerificationFlowOptions { runs += 1 }
        OryRecoveryFlowOptions { runs += 1 }
        OrySettingsFlowOptions { runs += 1 }

        // Then each block ran once
        assertEquals(5, runs)
    }

    @Test
    fun `options of a flow compare by value`() {
        assertEquals(OryLoginFlowOptions(), OryLoginFlowOptions {})
        assertEquals(OryRegistrationFlowOptions(), OryRegistrationFlowOptions {})
        assertEquals(OryVerificationFlowOptions(), OryVerificationFlowOptions {})
        assertEquals(OryRecoveryFlowOptions(), OryRecoveryFlowOptions {})
        assertEquals(OrySettingsFlowOptions(), OrySettingsFlowOptions {})
        assertEquals(OryLoginFlowOptions().hashCode(), OryLoginFlowOptions {}.hashCode())
    }
}
