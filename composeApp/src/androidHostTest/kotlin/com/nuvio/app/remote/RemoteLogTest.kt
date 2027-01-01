package com.nuvio.app.remote

import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.SocketTimeoutException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteLogTest {
    @BeforeTest @AfterTest fun clean() = RemoteLog.clear()

    @Test fun repeatsShareOneLineAndOldOnesGo() {
        assertTrue("wasn't used" in RemoteLog.steps())
        repeat(3) { RemoteLog.note("searched") }
        assertTrue(RemoteLog.steps().endsWith("searched (3 times)"))
        repeat(40) { RemoteLog.note("step $it") }
        assertEquals(24, RemoteLog.steps().lines().size)
        assertTrue(RemoteLog.steps().endsWith("step 39"))
    }

    @Test fun whyNothingCame() {
        assertEquals(RemoteLog.Miss.REFUSED, RemoteLog.missOf(ConnectException("Failed to connect").apply { initCause(IOException("ECONNREFUSED (Connection refused)")) }))
        assertEquals(RemoteLog.Miss.BLOCKED, RemoteLog.missOf(IOException("connect failed: EPERM (Operation not permitted)")))
        assertEquals(RemoteLog.Miss.SILENT, RemoteLog.missOf(SocketTimeoutException("timeout")))
        assertEquals(RemoteLog.Miss.SILENT, RemoteLog.missOf(IOException()))
    }

    @Test fun aSearchInOneLine() {
        val search = RemoteLog.Search(253, 22)
        search.tv()
        repeat(2) { search.miss(RemoteLog.Miss.REFUSED) }
        search.miss(RemoteLog.Miss.SILENT)
        assertEquals(
            "searched: 253 addresses, TVs=1, other devices that answered=2, no answer=1, blocked on this phone=0, only part of this large network (/22)",
            search.line(true)
        )
        assertTrue(RemoteLog.Search(253, 24).line(false).startsWith("search stopped early: "))
    }

    @Test fun sameNetwork() {
        fun same(a: String, b: String, size: Int) = RemoteLog.sameNetwork(InetAddress.getByName(a), InetAddress.getByName(b), size)
        assertTrue(same("192.168.1.20", "192.168.1.200", 24))
        assertFalse(same("192.168.1.20", "192.168.2.20", 24))
        assertTrue(same("192.168.0.20", "192.168.3.20", 22))
        assertFalse(same("192.168.1.20", "192.168.1.200", 25))
    }
}
