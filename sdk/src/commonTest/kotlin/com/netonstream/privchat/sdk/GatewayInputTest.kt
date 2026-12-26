package com.netonstream.privchat.sdk

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GatewayInputTest {
    private val primary = ServerEndpoint(TransportProtocol.Tcp, "first", 9001)
    private fun config(vararg endpoints: ServerEndpoint) =
        PrivchatConfig(dataDir = "", serverEndpoints = endpoints.toList())

    @Test fun validatesEveryGateBeforeNarrowingPort() {
        assertEquals("serverEndpoints", config().endpointError()?.field)
        for (port in listOf(-1, 0, 65536, 65537)) {
            assertEquals("serverEndpoints[1].port", config(primary, primary.copy(port = port)).endpointError()?.field)
        }
        assertEquals("serverEndpoints[1].host", config(primary, primary.copy(host = " ")).endpointError()?.field)
        assertNull(config(primary.copy(port = 1), primary.copy(port = 65535)).endpointError())
    }

    @Test fun preservesNonZeroUnsignedMessageIds() {
        assertEquals("localMessageId", localIdError(0uL)?.field)
        assertNull(localIdError(1uL))
        assertNull(localIdError(ULong.MAX_VALUE))
    }
}
