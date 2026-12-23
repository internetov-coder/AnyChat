package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class ReasoningReplayTest {
    @Test fun responsesReplaysOpaqueReasoningAndAssistantPhaseWithoutDuplicatingText() {
        val parser = ProtocolStream(ProviderFormat.RESPONSES)
        val replay = ReasoningReplay(ProviderFormat.RESPONSES)
        val item = """{"type":"reasoning","id":"rs_1","encrypted_content":"opaque-provider-data","summary":[{"type":"summary_text","text":"summary"}]}"""
        replay.accept(parser.accept("""{"type":"response.output_item.done","output_index":0,"item":$item}""").replay)
        assertEquals("Answer", parser.accept("""{"type":"response.output_text.delta","delta":"Answer"}""").text)
        val end = parser.accept("""{"type":"response.completed","response":{"output":[$item,{"type":"message","role":"assistant","phase":"commentary","content":[{"type":"output_text","text":"Answer"}]},{"type":"function_call","name":"lookup","call_id":"call-1","arguments":"{}"}]}}""")
        replay.accept(end.replay)
        assertEquals("", end.text)
        assertEquals(2, replay.snapshot().size)
        val saved = decodeReplay(ProviderFormat.RESPONSES, encodeReplay(replay.snapshot()))
        val history = listOf(PromptMessage("user", "Question"), PromptMessage("assistant", "Answer", toolCalls = listOf(ModelToolCall("call-1", "lookup", "{}")), replay = saved), PromptMessage("tool", "Result", toolCallId = "call-1"))
        val input = ProviderProtocol.chatRequest(ProviderFormat.RESPONSES, "gpt-5", history, "high", true).getAsJsonArray("input")
        assertEquals(5, input.size())
        assertEquals("opaque-provider-data", input[1].asJsonObject["encrypted_content"].asString)
        assertEquals("commentary", input[2].asJsonObject["phase"].asString)
        assertEquals("Answer", input[2].asJsonObject.getAsJsonArray("content")[0].asJsonObject["text"].asString)
        assertEquals("call-1", input[3].asJsonObject["call_id"].asString)
        assertEquals("call-1", input[4].asJsonObject["call_id"].asString)
    }

    @Test fun signedAnthropicThinkingSurvivesStreamAndToolResults() {
        val parser = ProtocolStream(ProviderFormat.ANTHROPIC)
        val buffer = ReasoningReplay(ProviderFormat.ANTHROPIC)
        val events = listOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"first "}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"thought"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig-"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"data"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"redacted_thinking","data":"redacted"}}""",
            """{"type":"content_block_stop","index":1}""",
        )
        val visible = events.joinToString("") { event -> parser.accept(event).let { update -> buffer.accept(update.replay); update.thinking } }
        assertEquals("first thought", visible)
        val calls = listOf(ModelToolCall("a", "lookup", "{}"), ModelToolCall("b", "lookup", "{}"))
        val history = listOf(PromptMessage("user", "Question"), PromptMessage("assistant", "", toolCalls = calls,
            replay = decodeReplay(ProviderFormat.ANTHROPIC, encodeReplay(buffer.snapshot()))),
            PromptMessage("tool", "A", toolCallId = "a"), PromptMessage("tool", "B", toolCallId = "b"))
        val messages = ProviderProtocol.chatRequest(ProviderFormat.ANTHROPIC, "claude-sonnet-4-6", history, "high", true).getAsJsonArray("messages")
        val content = messages[1].asJsonObject.getAsJsonArray("content")
        assertEquals(4, content.size())
        assertEquals("first thought", content[0].asJsonObject["thinking"].asString)
        assertEquals("sig-data", content[0].asJsonObject["signature"].asString)
        assertEquals("redacted", content[1].asJsonObject["data"].asString)
        assertEquals(2, messages[2].asJsonObject.getAsJsonArray("content").size())
    }

    @Test fun replayRejectsWrongFormatIncompleteAndNonAssistantItems() {
        val malformed = """[{"index":0,"payload":{"type":"message","role":"system","phase":"commentary","content":[{"type":"output_text","text":"wrong"}]}},{"index":1,"payload":{"type":"reasoning","id":"rs_1","summary":[]}}]"""
        assertTrue(decodeReplay(ProviderFormat.RESPONSES, malformed).isEmpty())
        val thinking = ReplayItem(0, JsonParser.parseString("""{"type":"thinking","thinking":"thought","signature":"sig"}""").asJsonObject)
        assertTrue(decodeReplay(ProviderFormat.RESPONSES, encodeReplay(listOf(thinking))).isEmpty())
        val parser = ProtocolStream(ProviderFormat.ANTHROPIC)
        assertTrue(parser.accept("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"no signature"}}""").replay.isEmpty())
        assertTrue(parser.accept("""{"type":"content_block_stop","index":0}""").replay.isEmpty())
    }

    @Test fun claudeReasoningUsesAdaptiveOrLegacyBudgetDependingOnModel() {
        val messages = listOf(PromptMessage("user", "Hello"))
        val options = GenerationOptions(.4, 2048)
        val old = ProviderProtocol.chatRequest(ProviderFormat.ANTHROPIC, "claude-haiku-4-5", messages, "high", true, options = options)
        assertEquals("enabled", old.getAsJsonObject("thinking")["type"].asString)
        assertEquals(2047, old.getAsJsonObject("thinking")["budget_tokens"].asInt)
        assertFalse(old.has("temperature"))
        val modern = ProviderProtocol.chatRequest(ProviderFormat.ANTHROPIC, "claude-opus-5-6", messages, "xhigh", true, options = options)
        assertEquals("adaptive", modern.getAsJsonObject("thinking")["type"].asString)
        assertEquals("xhigh", modern.getAsJsonObject("output_config")["effort"].asString)
        val provider = ProviderConfig(name = "Claude", baseUrl = "https://api.anthropic.com/v1", format = ProviderFormat.ANTHROPIC.name, model = "claude-opus-4-6")
        assertEquals(listOf("low", "medium", "high", "max"), reasoningLevels(provider))
        assertTrue(reasoningLevels(provider.copy(model = "claude-opus-5-6")).contains("xhigh"))
        assertTrue(reasoningLevels(provider.copy(reasoningSupported = false)).isEmpty())
    }
}
