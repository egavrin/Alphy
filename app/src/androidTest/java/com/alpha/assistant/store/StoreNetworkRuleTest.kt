package com.alpha.assistant.store

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.checked
import com.alpha.assistant.cloud.checkedExa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A2: the store address rule does not open plain HTTP for the cloud clients, which still use their own checks. */
@RunWith(AndroidJUnit4::class)
class StoreNetworkRuleTest {
    /** The network config permits cleartext for the store, and the cloud clients still refuse plain HTTP to each host but loopback. */
    @Test fun theCloudClientsStillRefusePlainHttp() {
        for (base in listOf("http://192.168.1.20:4747", "http://10.0.2.2:8080", "http://example.com")) {
            assertTrue(base, runCatching { Endpoints { base }.checked(AiProvider.OPENAI) }.isFailure)
            // A base that is no loopback sends the Exa key only to production.
            assertEquals(base, com.alpha.assistant.cloud.EXA_BASE, Endpoints { base }.checkedExa())
        }
        assertEquals("http://127.0.0.1:8080", Endpoints { "http://127.0.0.1:8080" }.checked(AiProvider.OPENAI))
    }
}
