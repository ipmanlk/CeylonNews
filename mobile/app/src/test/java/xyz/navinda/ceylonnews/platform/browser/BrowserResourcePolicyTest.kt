package xyz.navinda.ceylonnews.platform.browser

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.policy.ResourceType

class BrowserResourcePolicyTest {
    @Test
    fun `preflight and data methods are requests`() {
        assertEquals(ResourceType.Xhr, resourceType("OPTIONS", "/v1/query", emptyMap()))
        assertEquals(ResourceType.Xhr, resourceType("POST", "/v1/query", emptyMap()))
    }

    @Test
    fun `fetch destination lookup ignores header casing`() {
        assertEquals(
            ResourceType.Xhr,
            resourceType("GET", "/v1/query", mapOf("sec-fetch-dest" to "empty"))
        )
        assertEquals(
            ResourceType.Document,
            resourceType("GET", "/news", mapOf("SEC-FETCH-DEST" to "document"))
        )
    }

    @Test
    fun `resource fallbacks identify scripts and json requests`() {
        assertEquals(ResourceType.Script, resourceType("GET", "/app.js", emptyMap()))
        assertEquals(
            ResourceType.Xhr,
            resourceType("GET", "/feed", mapOf("accept" to "application/json"))
        )
        assertEquals(ResourceType.Other, resourceType("GET", "/page", emptyMap()))
    }
}
