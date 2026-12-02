package com.example

import com.example.ai.WebResearchTools
import com.example.model.ProxyProfile
import com.example.model.ProxyType
import com.example.model.RoutingMode
import com.example.network.NetworkDiagnosticsEngine
import com.example.network.ProxyClientFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun resolveEffectiveProxy_picksFastestReachableInFailoverMode() {
        val slow = ProxyProfile(
            id = "1",
            name = "Slow",
            type = ProxyType.HTTP,
            host = "10.0.0.1",
            port = 8080,
            enabledInChain = true,
            isReachable = true,
            lastLatencyMs = 240
        )
        val fast = ProxyProfile(
            id = "2",
            name = "Fast",
            type = ProxyType.SOCKS5,
            host = "10.0.0.2",
            port = 1080,
            enabledInChain = true,
            isReachable = true,
            lastLatencyMs = 45
        )
        val offline = ProxyProfile(
            id = "3",
            name = "Down",
            type = ProxyType.HTTP,
            host = "10.0.0.3",
            port = 3128,
            enabledInChain = true,
            isReachable = false,
            lastLatencyMs = 15
        )

        assertNull(ProxyClientFactory.resolveEffectiveProxy(RoutingMode.DIRECT, "2", listOf(slow, fast, offline)))
        assertEquals("1", ProxyClientFactory.resolveEffectiveProxy(RoutingMode.SINGLE, "1", listOf(slow, fast, offline))?.id)
        assertEquals("2", ProxyClientFactory.resolveEffectiveProxy(RoutingMode.FAILOVER_CHAIN, null, listOf(slow, fast, offline))?.id)
    }

    @Test
    fun cleanHost_and_normalizeUrl_handleSchemesAndPorts() {
        assertEquals("example.com", NetworkDiagnosticsEngine.cleanHost("https://example.com:8443/path"))
        assertEquals("https://example.com", NetworkDiagnosticsEngine.normalizeUrl("example.com"))
    }

    @Test
    fun extractSearchTerms_stripsConversationalFillers() {
        assertEquals("BGP anycast", WebResearchTools.extractSearchTerms("Explain how BGP anycast works?"))
        assertEquals("TLS 1.3 RFC", WebResearchTools.extractSearchTerms("Search latest TLS 1.3 RFC overview"))
    }
}
