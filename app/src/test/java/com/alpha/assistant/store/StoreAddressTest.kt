package com.alpha.assistant.store

import org.junit.Assert.assertEquals
import org.junit.Test

/** A2: plain HTTP goes only to a private IPv4 literal or localhost; each other host needs HTTPS. The table names each case and its base. */
class StoreAddressTest {
    private val table = listOf(
        "" to null,
        "   " to null,
        "http://192.168.1.20:4747" to "http://192.168.1.20:4747",
        "http://192.168.1.20:4747/" to "http://192.168.1.20:4747",
        " http://10.0.2.2:4747 " to "http://10.0.2.2:4747",
        "http://10.255.255.255" to "http://10.255.255.255",
        "http://172.16.0.1:80" to "http://172.16.0.1:80",
        "http://172.31.255.1" to "http://172.31.255.1",
        "http://127.0.0.1:4747" to "http://127.0.0.1:4747",
        "http://localhost:4747" to "http://localhost:4747",
        "http://LOCALHOST:4747" to "http://localhost:4747",
        // Public IPv4 and the edges of the private ranges.
        "http://8.8.8.8" to null,
        "http://172.15.0.1" to null,
        "http://172.32.0.1" to null,
        "http://192.169.0.1" to null,
        "http://11.0.0.1" to null,
        // A host name, and a private address as the prefix of a public name.
        "http://store.example.com" to null,
        "http://192.168.1.20.example.com" to null,
        // Short and hexadecimal forms that a resolver reads as loopback.
        "http://127.1" to null,
        "http://0x7f.0.0.1" to null,
        "http://010.0.0.1" to null,
        "http://256.1.1.1" to null,
        // IPv6 is no private address of the list.
        "http://[::1]:4747" to null,
        "http://[fd00::1]" to null,
        // A user part, a query, a fragment, or a path is no base.
        "http://10.0.0.1@8.8.8.8" to null,
        "http://user:pass@192.168.1.20" to null,
        "http://192.168.1.20/?q=1" to null,
        "http://192.168.1.20/#x" to null,
        "http://192.168.1.20/api" to null,
        // Each other host needs HTTPS.
        "https://store.example.com" to "https://store.example.com",
        "https://8.8.8.8:443" to "https://8.8.8.8:443",
        "https://[::1]:4747" to "https://[::1]:4747",
        "ftp://192.168.1.20" to null,
        "192.168.1.20:4747" to null,
        "javascript:alert(1)" to null,
    )

    @Test fun eachAddressGetsItsBase() {
        val wrong = table.filter { (text, base) -> StoreAddress.base(text) != base }
            .map { (text, base) -> "$text: expected $base, got ${StoreAddress.base(text)}" }
        assertEquals(emptyList<String>(), wrong)
    }
}
