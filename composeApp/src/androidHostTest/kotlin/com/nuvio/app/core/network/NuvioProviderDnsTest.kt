package com.nuvio.app.core.network

import com.nuvio.app.core.network.NuvioProviderDns.isOnlyDeadAddresses
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NuvioProviderDnsTest {
    private fun of(vararg ips: String) = ips.map { InetAddress.getByName(it) }

    @Test
    fun `what a home filter answers is told from a real address`() {
        assertTrue(of("0.0.0.0").isOnlyDeadAddresses())
        assertTrue(of("::", "0.0.0.0").isOnlyDeadAddresses())
        assertTrue(of("127.0.0.1").isOnlyDeadAddresses())
        assertFalse(of("0.0.0.0", "104.21.1.38").isOnlyDeadAddresses())
        assertFalse(of("192.168.68.50").isOnlyDeadAddresses())
        assertFalse(emptyList<InetAddress>().isOnlyDeadAddresses())
    }
}
