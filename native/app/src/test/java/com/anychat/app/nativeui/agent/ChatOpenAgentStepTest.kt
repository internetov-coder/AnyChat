package com.anychat.app.nativeui.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ChatOpenAgentStepTest {
    @Test fun openingAChatReadsSavedToolCallsByTheirStoredNames() {
        val step = AgentStep(
            conversationId = "chat-1",
            turnId = 7,
            variantIndex = 0,
            step = 1,
            text = "",
            reasoning = "",
            callsJson = """[{"id":"call-1","name":"open_app","arguments":"{\"app\":\"Chrome\"}"}]""",
            resultsJson = """[{"id":"call-1","name":"open_app","output":"Opened Chrome","failed":false}]""",
        )

        val call = step.calls().single()
        val result = step.results().single()

        assertEquals("call-1", call.id)
        assertEquals("open_app", call.name)
        assertEquals("""{"app":"Chrome"}""", call.arguments)
        assertEquals("call-1", result.id)
        assertEquals("open_app", result.name)
        assertEquals("Opened Chrome", result.output)
        assertNotNull(call.name)
        assertNotNull(call.arguments)
    }

    @Test fun openingAPhoneControlChatLoadsThinkingActionsAndResults() {
        val step = AgentStep(
            conversationId = "chat-phone",
            turnId = 11,
            variantIndex = 0,
            step = 1,
            reasoning = "The user asked to open Chrome.",
            text = "",
            callsJson = """[{"id":"phone-1","name":"phone_action","arguments":"{\"action\":\"open_app\",\"app\":\"Chrome\"}","thoughtSignature":null,"syntheticId":false}]""",
            resultsJson = """[{"id":"phone-1","name":"phone_action","output":"Opened Chrome. The app should now be in the foreground.","failed":false}]""",
        )

        val call = step.calls().single()
        val result = step.results().associateBy { it.id }.getValue(call.id)
        val actions = step.calls().filterNot { it.name in setOf("ask_user", "show_ui", "update_todo") }

        assertEquals("The user asked to open Chrome.", step.reasoning)
        assertEquals("phone_action", call.name)
        assertEquals("""{"action":"open_app","app":"Chrome"}""", call.arguments)
        assertEquals("phone-1", result.id)
        assertEquals(false, result.failed)
        assertEquals(1, actions.size)
        assertEquals("Opened Chrome. The app should now be in the foreground.", result.output)
    }

    @Test fun savedChecklistSurvivesTheSameJsonTheChatScreenLoads() {
        val step = AgentStep(
            conversationId = "chat-1",
            turnId = 8,
            variantIndex = 0,
            step = 1,
            text = "",
            reasoning = "",
            callsJson = """[{"id":"todo-1","name":"update_todo","arguments":"{\"items\":[{\"title\":\"Open Chrome\",\"status\":\"done\"}]}"}]""",
            resultsJson = """[{"id":"todo-1","name":"update_todo","output":"ok","failed":false}]""",
        )

        val items = AgentChecklist.latest(listOf(step))
        assertEquals(1, items.size)
        assertEquals("Open Chrome", items.single().title)
        assertEquals(ChecklistState.DONE, items.single().state)
    }
}
