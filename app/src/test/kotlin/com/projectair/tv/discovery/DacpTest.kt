package com.projectair.tv.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DacpTest {
    @Test
    fun `the service name carries the DACP ID`() {
        assertEquals("iTunes_Ctrl_A1B2C3D4E5F60718", Dacp.serviceName("A1B2C3D4E5F60718"))
    }

    @Test
    fun `a command is a GET with the Active-Remote header`() {
        val request = Dacp.request(RemoteCommand.PLAY_PAUSE, "192.168.1.20", 3689, "1986535575")
        assertEquals(
            "GET /ctrl-int/1/playpause HTTP/1.1\r\n" +
                "Host: 192.168.1.20:3689\r\n" +
                "Active-Remote: 1986535575\r\n" +
                "Connection: close\r\n" +
                "\r\n",
            request,
        )
    }

    @Test
    fun `next and previous use the DACP command names`() {
        assertEquals("nextitem", RemoteCommand.NEXT.path)
        assertEquals("previtem", RemoteCommand.PREVIOUS.path)
    }

    @Test
    fun `an IPv6 host is bracketed`() {
        val request = Dacp.request(RemoteCommand.NEXT, "fe80::1", 50123, "1")
        assertEquals(true, request.contains("Host: [fe80::1]:50123\r\n"))
    }

    @Test
    fun `the status code is read from the status line`() {
        assertEquals(204, Dacp.statusCode("HTTP/1.1 204 No Content"))
        assertEquals(403, Dacp.statusCode("HTTP/1.1 403 Forbidden\r"))
        assertNull(Dacp.statusCode("garbage"))
        assertNull(Dacp.statusCode(""))
    }
}
