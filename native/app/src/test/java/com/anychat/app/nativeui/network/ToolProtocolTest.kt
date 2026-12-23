package com.anychat.app.nativeui.network

import com.anychat.app.nativeui.data.ProviderFormat
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class ToolProtocolTest {
    @Test fun collectsParallelOpenAiCallsFromFragments() {
        val parser = ProtocolStream(ProviderFormat.OPENAI)
        val collector = ToolCallCollector()
        collector.accept(parser.accept("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_a","function":{"name":"web_search","arguments":"{\"query\":"}},{"index":1,"id":"call_b","function":{"name":"load_skill","arguments":"{\"name\":"}}]}}]}""").tools)
        collector.accept(parser.accept("""{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"a\"}"}},{"index":1,"function":{"arguments":"\"b\"}"}}]},"finish_reason":"tool_calls"}]}""").tools)
        val calls = collector.finish()
        assertEquals(listOf("call_a","call_b"), calls.map { it.id })
        assertEquals("""{"query":"a"}""", calls[0].arguments)
        assertEquals("""{"name":"b"}""", calls[1].arguments)
        assertTrue(parser.completed)
    }

    @Test fun sendsAssistantToolCallsAndMatchingResults() {
        val call = ModelToolCall("call_1","web_search","{\"query\":\"sample\"}")
        val messages = listOf(PromptMessage("user","Find"), PromptMessage("assistant","",toolCalls=listOf(call)),
            PromptMessage("tool","result",toolCallId=call.id,toolName=call.name))
        val tools = listOf(ToolDefinition("web_search","Search",JsonObject().apply { addProperty("type","object") }))
        val openAi = ProviderProtocol.chatRequest(ProviderFormat.OPENAI,"m",messages,"",true,tools=tools)
        assertEquals("call_1",openAi["messages"].asJsonArray[2].asJsonObject["tool_call_id"].asString)
        assertEquals(1,openAi["tools"].asJsonArray.size())
        val responses = ProviderProtocol.chatRequest(ProviderFormat.RESPONSES,"m",messages,"",true,tools=tools)
        assertEquals("function_call",responses["input"].asJsonArray[1].asJsonObject["type"].asString)
        assertEquals("function_call_output",responses["input"].asJsonArray[2].asJsonObject["type"].asString)
        val anthropic = ProviderProtocol.chatRequest(ProviderFormat.ANTHROPIC,"m",messages,"",true,tools=tools)
        assertEquals("tool_result",anthropic["messages"].asJsonArray[2].asJsonObject["content"].asJsonArray[0].asJsonObject["type"].asString)
        val gemini = ProviderProtocol.chatRequest(ProviderFormat.GEMINI,"m",messages,"",true,tools=tools)
        assertTrue(gemini["contents"].asJsonArray[2].asJsonObject["parts"].asJsonArray[0].asJsonObject.has("functionResponse"))
    }

    @Test fun usageAddsAcrossRequests() {
        val total = TokenUsage(input=12,output=4,reasoning=2,cached=3) + TokenUsage(input=18,output=8,reasoning=5,cached=0)
        assertEquals(30L,total.input)
        assertEquals(7L,total.reasoning)
        assertEquals(3L,total.cached)
    }
}
