package com.anychat.app.nativeui

import com.anychat.app.nativeui.data.ProviderConfig
import org.junit.Assert.*
import org.junit.Test

class ContextMeterTest {
    @Test fun tokenEstimateIsBoundedAndStable() {
        assertEquals(0L, estimatedTokens(0))
        assertEquals(1L, estimatedTokens(1))
        assertEquals(2L, estimatedTokens(5))
        assertEquals(Long.MAX_VALUE, safeTokenSum(Long.MAX_VALUE, 10))
    }

    @Test fun usageSourceChangesWithModelProviderAndEndpoint() {
        val provider = ProviderConfig(id = "provider", name = "Fixture", model = "model-a", baseUrl = "https://example.invalid/v1")
        assertEquals(contextSource(provider), contextSource(provider.copy(reasoningEffort = "high")))
        assertNotEquals(contextSource(provider), contextSource(provider.copy(model = "model-b")))
        assertNotEquals(contextSource(provider), contextSource(provider.copy(id = "new-provider")))
        assertNotEquals(contextSource(provider), contextSource(provider.copy(baseUrl = "https://other.invalid/v1")))
    }
}
