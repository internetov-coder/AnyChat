package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import org.junit.Assert.*
import org.junit.Test

class ProviderProtocolTest {
    @Test fun catalogSupportsBooleanReasoningAndExplicitToolDenial() {
        val models = ProviderProtocol.parseModels(
            """{"data":[{"id":"nous","tool_call":false,"capabilities":{"tool_use":true,"reasoning":true}},{"id":"qwen4","reasoning":false}]}""",
            ProviderFormat.OPENAI,
        )
        assertTrue(models[0].reasoning)
        assertEquals(false, models[0].toolCalls)
        assertFalse(models[1].reasoning)
    }

    @Test fun modelsCatalogAcceptsMultipleShapes() {
        assertEquals("sample", ProviderProtocol.parseModels("""["sample"]""", ProviderFormat.OPENAI).single().id)
        assertEquals("sample", ProviderProtocol.parseModels("""{"models":[{"name":"models/sample","supportedGenerationMethods":["generateContent"]}]}""", ProviderFormat.GEMINI).single().id)
        assertTrue(ProviderProtocol.parseModels("""{"models":[{"name":"models/embed","supportedGenerationMethods":["embedContent"]}]}""", ProviderFormat.GEMINI).isEmpty())
    }

    @Test fun contextLimitsAreModelSpecificAndIgnoreInvalidValues() {
        val models = ProviderProtocol.parseModels("""{"data":[{"id":"big","context_length":262144},{"id":"small","capabilities":{"context_length":8192}},{"id":"unknown","context_window":-1}]}""", ProviderFormat.OPENAI)
        assertEquals(262144L, models[0].contextLimit)
        assertEquals(8192L, models[1].contextLimit)
        assertNull(models[2].contextLimit)
        val gemini = ProviderProtocol.parseModels("""{"models":[{"name":"models/gemini","inputTokenLimit":1048576}]}""", ProviderFormat.GEMINI)
        assertEquals(1048576L, gemini.single().contextLimit)
    }

    @Test fun profileGenerationOptionsUseNativeFieldsForEachApi() {
        val options = GenerationOptions(.4, 2048)
        val messages = listOf(PromptMessage("user", "hello"))
        val openAi = ProviderProtocol.chatRequest(ProviderFormat.OPENAI, "model", messages, "", true, options = options)
        assertEquals(2048, openAi["max_completion_tokens"].asInt)
        assertEquals(.4, openAi["temperature"].asDouble, .001)
        val responses = ProviderProtocol.chatRequest(ProviderFormat.RESPONSES, "model", messages, "", true, options = options)
        assertEquals(2048, responses["max_output_tokens"].asInt)
        val anthropic = ProviderProtocol.chatRequest(ProviderFormat.ANTHROPIC, "model", messages, "", true, options = options)
        assertEquals(2048, anthropic["max_tokens"].asInt)
        val gemini = ProviderProtocol.chatRequest(ProviderFormat.GEMINI, "gemini-3", messages, "low", true, options = options)
        val config = gemini.getAsJsonObject("generationConfig")
        assertEquals(2048, config["maxOutputTokens"].asInt)
        assertTrue(config.has("thinkingConfig"))
    }

    @Test fun openAiReasoningTextAndSeparateUsage() {
        val parser = ProtocolStream(ProviderFormat.OPENAI)
        val first = parser.accept("""{"choices":[{"delta":{"reasoning_content":"thought","content":"text"}}]}""")
        val last = parser.accept("""{"choices":[],"usage":{"prompt_tokens":44,"cached_tokens":12,"completion_tokens_details":{"reasoning_tokens":3}}}""")
        parser.accept("[DONE]")
        assertEquals("thought", first.thinking)
        assertEquals("text", first.text)
        assertEquals(44L, last.usage.input)
        assertEquals(12L, last.usage.cached)
        assertEquals(3L, last.usage.reasoning)
        assertTrue(parser.completed)
    }

    @Test fun explicitZeroCachedTokensTakesPrecedence() {
        val update = ProtocolStream(ProviderFormat.OPENAI).accept("""{"usage":{"prompt_tokens_details":{"cached_tokens":0},"cached_tokens":20}}""")
        assertEquals(0L, update.usage.cached)
    }

    @Test fun responsesUsesTerminalTextWithoutDuplicatingDeltas() {
        val terminal = """{"type":"response.completed","response":{"output":[{"content":[{"type":"output_text","text":"Hi"}]}],"usage":{"input_tokens":12,"output_tokens":4}}}"""
        val plain = ProtocolStream(ProviderFormat.RESPONSES)
        assertEquals("Hi", plain.accept(terminal).text)
        assertTrue(plain.completed)
        val streamed = ProtocolStream(ProviderFormat.RESPONSES)
        assertEquals("Hi", streamed.accept("""{"type":"response.output_text.delta","delta":"Hi"}""").text)
        val final = streamed.accept(terminal)
        assertEquals("", final.text)
        assertEquals(12L, final.usage.input)
        assertEquals(4L, final.usage.output)
    }

    @Test fun anthropicUsageMergesCacheAndOutput() {
        val parser = ProtocolStream(ProviderFormat.ANTHROPIC)
        val initial = parser.accept("""{"type":"message_start","message":{"usage":{"input_tokens":10,"cache_read_input_tokens":30,"cache_creation_input_tokens":5}}}""")
        val thought = parser.accept("""{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"abc"}}""")
        val end = parser.accept("""{"type":"message_delta","usage":{"output_tokens":20}}""")
        parser.accept("""{"type":"message_stop"}""")
        assertEquals("abc", thought.thinking)
        val usage = initial.usage.merge(end.usage)
        assertEquals(45L, usage.input)
        assertEquals(30L, usage.cached)
        assertEquals(20L, usage.output)
        assertTrue(parser.completed)
    }

    @Test fun geminiSeparatesThoughtFromContent() {
        val update = ProtocolStream(ProviderFormat.GEMINI).accept("""{"candidates":[{"content":{"parts":[{"text":"think","thought":true},{"text":"answer"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":16,"candidatesTokenCount":8,"thoughtsTokenCount":2,"cachedContentTokenCount":10}}""")
        assertEquals("think", update.thinking)
        assertEquals("answer", update.text)
        assertEquals(2L, update.usage.reasoning)
        assertEquals(10L, update.usage.cached)
    }

    @Test fun providerErrorsAreNotEmptySuccesses() {
        val failure = assertThrows(ProviderFailure::class.java) {
            ProtocolStream(ProviderFormat.ANTHROPIC).accept("""{"type":"error","error":{"type":"overloaded_error","message":"busy"}}""")
        }
        assertEquals(503, failure.status)
        assertThrows(ProviderFailure::class.java) {
            ProtocolStream(ProviderFormat.GEMINI).accept("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
        }
    }

    @Test fun nestedReasoningMetadataAndTerminalFallback() {
        val model = ProviderProtocol.parseModels("""{"data":[{"id":"sample","capabilities":{"reasoning":{"supported":true},"tool_calls":false}}]}""", ProviderFormat.OPENAI).single()
        assertTrue(model.reasoning)
        assertEquals(false, model.toolCalls)
        val parser = ProtocolStream(ProviderFormat.OPENAI)
        assertEquals("Hi", parser.accept("""{"choices":[{"delta":{"content":"Hi"}}]}""").text)
        assertEquals("", parser.accept("""{"choices":[{"message":{"content":"Hi"},"finish_reason":"stop"}],"usage":{"reasoning_tokens":4}}""").text)
    }

    @Test fun streamedErrorsPreserveStatus() {
        val rate = assertThrows(ProviderFailure::class.java) {
            ProtocolStream(ProviderFormat.OPENAI).accept("""{"error":{"code":"rate_limit_exceeded","message":"busy"}}""")
        }
        assertEquals(429, rate.status)
        val unavailable = assertThrows(ProviderFailure::class.java) {
            ProtocolStream(ProviderFormat.RESPONSES).accept("""{"type":"response.failed","response":{"error":{"code":"server_error","message":"busy"}}}""")
        }
        assertEquals(503, unavailable.status)
    }

    @Test fun geminiThinkingConfigUsesLevelsAndBudgets() {
        val messages = listOf(PromptMessage("user", "Hi"))
        val three = ProviderProtocol.chatRequest(ProviderFormat.GEMINI, "gemini-3-pro", messages, "high", true, true)
        assertEquals("HIGH", three["generationConfig"].asJsonObject["thinkingConfig"].asJsonObject["thinkingLevel"].asString)
        val two = ProviderProtocol.chatRequest(ProviderFormat.GEMINI, "gemini-2.5-pro", messages, "medium", true)
        assertEquals(2048, two["generationConfig"].asJsonObject["thinkingConfig"].asJsonObject["thinkingBudget"].asInt)
    }

    @Test fun requestShapesMatchProviderFormats() {
        val messages = listOf(PromptMessage("system", "Rules"), PromptMessage("user", "Hi"))
        val openAi = ProviderProtocol.chatRequest(ProviderFormat.OPENAI, "model", messages, "high", true)
        assertTrue(openAi["stream_options"].asJsonObject["include_usage"].asBoolean)
        assertEquals("high", openAi["reasoning_effort"].asString)
        val responses = ProviderProtocol.chatRequest(ProviderFormat.RESPONSES, "model", messages, "medium", true)
        assertTrue(responses.has("input"))
        assertFalse(responses["store"].asBoolean)
        val anthropic = ProviderProtocol.chatRequest(ProviderFormat.ANTHROPIC, "model", messages, "", true)
        assertEquals("Rules", anthropic["system"].asString)
        assertEquals(1, anthropic["messages"].asJsonArray.size())
        val gemini = ProviderProtocol.chatRequest(ProviderFormat.GEMINI, "model", messages, "", true)
        assertTrue(gemini.has("systemInstruction"))
        assertEquals(1, gemini["contents"].asJsonArray.size())
    }

    @Test fun endpointNormalizesExistingSuffixAndPreservesQuery() {
        val provider = ProviderConfig(name = "Test", baseUrl = "https://example.com/gateway/v1/chat/completions?tenant=sample", model = "model")
        assertEquals("https://example.com/gateway/v1/models?tenant=sample", ProviderApi.endpoint(provider, "models").toString())
        assertEquals("https://example.com/gateway/v1/images/generations?tenant=sample", ProviderApi.endpoint(provider, "images/generations").toString())
    }

    @Test fun imageRequestLeavesDefaultSizeToProvider() {
        val auto = ProviderProtocol.imageRequest("image-model", "Mountain", "")
        assertEquals("Mountain", auto["prompt"].asString)
        assertEquals(1, auto["n"].asInt)
        assertFalse(auto.has("size"))
        assertEquals("1024x1024", ProviderProtocol.imageRequest("image-model","Mountain","1024x1024")["size"].asString)
    }

    @Test fun sseHandlesCrLfMultilineUtf8AndFinalEvent() {
        val events = mutableListOf<String>()
        SseDecoder.read("data: Привіт\r\ndata: світе\r\n\r\ndata: [DONE]".reader()) { events.add(it); true }
        assertEquals(listOf("Привіт\nсвіте","[DONE]"), events)
    }
}
