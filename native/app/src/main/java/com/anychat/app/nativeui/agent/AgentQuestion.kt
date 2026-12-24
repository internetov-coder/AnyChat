package com.anychat.app.nativeui.agent

import com.google.gson.JsonObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

internal data class QuestionOptions(val question: String, val choices: List<String>) {
    companion object {
        fun parse(args: JsonObject): QuestionOptions {
            val text = args.get("question")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.trim().orEmpty()
            require(text.length in 1..400)
            return QuestionOptions(text, parseChoices(args))
        }

        fun parseChoices(args: JsonObject): List<String> {
            val choices = args.get("choices")?.takeIf { it.isJsonArray }?.asJsonArray ?: error("Missing choices")
            require(choices.size() in 2..6)
            val options = choices.map {
                require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
                it.asString.trim().also { label -> require(label.length in 1..100) }
            }
            require(options.distinct().size == options.size)
            return options
        }
    }
}

internal data class AgentQuestion(val id: String, val callId: String, val options: QuestionOptions)

/** Only the currently visible question can consume a user's answer. */
internal class AgentQuestions {
    private val lock = Mutex()
    private data class Waiting(val question: AgentQuestion, val answer: CompletableDeferred<String?>)
    private val mutablePending = MutableStateFlow<Waiting?>(null)
    private val mutableQuestion = MutableStateFlow<AgentQuestion?>(null)
    val question = mutableQuestion.asStateFlow()

    suspend fun ask(callId: String, options: QuestionOptions): String? = lock.withLock {
        val pending = Waiting(AgentQuestion(UUID.randomUUID().toString(), callId, options), CompletableDeferred())
        mutablePending.value = pending
        mutableQuestion.value = pending.question
        try { pending.answer.await() }
        finally {
            mutablePending.value = null
            mutableQuestion.value = null
        }
    }

    fun answer(id: String, option: Int?) {
        val pending = mutablePending.value?.takeIf { it.question.id == id } ?: return
        if (option == null) pending.answer.complete(null)
        else pending.question.options.choices.getOrNull(option)?.let { pending.answer.complete(it) }
    }
}
