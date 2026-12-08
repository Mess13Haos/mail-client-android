package com.example.mailclient

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TlsProtocolSelectionTest {

    @Test
    fun `TLS 1_2 is offered on every Android version`() {
        for (sdk in intArrayOf(21, 24, 25, 27, 28, 29, 33, 35)) {
            assertTrue(
                TlsSupport.sslProtocolsFor(sdk).contains("TLSv1.2"),
                "TLSv1.2 missing for SDK $sdk"
            )
        }
    }

    @Test
    fun `TLS 1_3 is requested only where the platform supports it`() {
        // Android 7.0 (24) и 7.1 (25) — тестовый Samsung SM-J320F: TLS 1.3 там нет.
        assertFalse(TlsSupport.sslProtocolsFor(24).contains("TLSv1.3"))
        assertFalse(TlsSupport.sslProtocolsFor(25).contains("TLSv1.3"))
        assertFalse(TlsSupport.sslProtocolsFor(28).contains("TLSv1.3"))
        assertTrue(TlsSupport.sslProtocolsFor(29).contains("TLSv1.3"))
        assertTrue(TlsSupport.sslProtocolsFor(34).contains("TLSv1.3"))
    }

    @Test
    fun `protocol list is space separated as JavaMail expects`() {
        assertEquals("TLSv1.2", TlsSupport.sslProtocolsFor(25))
        assertEquals("TLSv1.3 TLSv1.2", TlsSupport.sslProtocolsFor(30))
    }
}
