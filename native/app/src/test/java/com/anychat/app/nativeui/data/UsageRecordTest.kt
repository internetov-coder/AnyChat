package com.anychat.app.nativeui.data

import com.anychat.app.nativeui.network.TokenUsage
import org.junit.Assert.*
import org.junit.Test

class UsageRecordTest {
    private val provider = ProviderConfig(id = "provider", name = "Example", baseUrl = "https://example.invalid/v1", model = "model-a")

    @Test fun recordsMeasuredUsageWithoutTreatingMissingAsZero() {
        assertNull(UsageRecord.from(provider, provider.model, TokenUsage()))
        val record = UsageRecord.from(provider, "image-model", TokenUsage(input = 0, output = 20, cached = 0))!!
        assertEquals("provider", record.providerId)
        assertEquals("image-model", record.model)
        assertEquals(0L, record.inputTokens)
        assertEquals(20L, record.outputTokens)
        assertNull(record.reasoningTokens)
        assertEquals(0L, record.cachedTokens)
    }

    @Test fun rejectsImpossibleCountersAndKeepsValidOnes() {
        assertNull(UsageRecord.from(provider, provider.model, TokenUsage(input = -5, output = Long.MAX_VALUE)))
        val result = UsageRecord.from(provider, provider.model, TokenUsage(input = 10, output = Long.MAX_VALUE))!!
        assertEquals(10L, result.inputTokens)
        assertNull(result.outputTokens)
    }
}
