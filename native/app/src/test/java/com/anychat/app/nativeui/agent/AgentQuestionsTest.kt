package com.anychat.app.nativeui.agent

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class AgentQuestionsTest {
    private val options = QuestionOptions("Which topic?", listOf("Compose", "Room"))

    @Test fun queuedQuestionsRejectStaleAndInvalidAnswers() = runBlocking {
        val questions = AgentQuestions()
        val first = async(start = CoroutineStart.UNDISPATCHED) { questions.ask("first", options) }
        val firstId = requireNotNull(questions.question.value).id
        val second = async(start = CoroutineStart.UNDISPATCHED) { questions.ask("second", options) }
        questions.answer(firstId, 20)
        assertFalse(first.isCompleted)
        questions.answer(firstId, 1)
        assertEquals("Room", first.await())
        val pending = withTimeout(1_000) { requireNotNull(questions.question.first { it?.callId == "second" }) }
        assertEquals("second", pending.callId)
        questions.answer(firstId, 0)
        assertFalse(second.isCompleted)
        questions.answer(pending.id, null)
        assertNull(second.await())
        assertNull(questions.question.value)
    }

    @Test fun stoppingAReplyRemovesItsQuestion() = runBlocking {
        val questions = AgentQuestions()
        val result = async(start = CoroutineStart.UNDISPATCHED) { questions.ask("ask", options) }
        assertNotNull(questions.question.value)
        result.cancelAndJoin()
        assertNull(questions.question.value)
    }
}
