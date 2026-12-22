package com.anychat.app.nativeui.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AnswerVariantTest {
    @Test fun switchingRestoresContentImageAndUsageWithoutChangingTurnIdentity() {
        val original = Turn(id = 17, conversationId = "chat", role = "assistant", content = "First",
            reasoning = "Reasoning", status = "complete", model = "model-a", imagePath = "/fixture/image.png",
            inputTokens = 20, outputTokens = 30, reasoningTokens = 4, cachedTokens = 5)
        val next = original.copy(content = "Second", reasoning = "", status = "failed", model = "model-b",
            imagePath = null, inputTokens = 0, outputTokens = 0, reasoningTokens = 0, cachedTokens = 0,
            variantIndex = 1, variantCount = 2, error = "429|fixture")
        val restored = AnswerVariant.from(original).applyTo(next)
        assertEquals(original.id, restored.id)
        assertEquals(original.conversationId, restored.conversationId)
        assertEquals(original.content, restored.content)
        assertEquals(original.reasoning, restored.reasoning)
        assertEquals(original.imagePath, restored.imagePath)
        assertEquals(original.model, restored.model)
        assertEquals(original.reasoningTokens, restored.reasoningTokens)
        assertEquals(original.cachedTokens, restored.cachedTokens)
        assertEquals(2, restored.variantCount)
        assertEquals(0, restored.variantIndex)
        assertEquals(null, restored.error)
    }
}
