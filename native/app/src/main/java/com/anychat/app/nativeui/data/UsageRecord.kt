package com.anychat.app.nativeui.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.anychat.app.nativeui.network.TokenUsage
import java.util.UUID

@Entity(tableName = "usage_records", indices = [Index("recordedAt")])
data class UsageRecord(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val recordedAt: Long = System.currentTimeMillis(),
    val providerId: String,
    val providerName: String,
    val model: String,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val reasoningTokens: Long?,
    val cachedTokens: Long?,
) {
    companion object {
        internal const val MAX_COUNTER = 1_000_000_000_000L
        internal fun from(provider: ProviderConfig, model: String?, usage: TokenUsage): UsageRecord? {
            fun valid(value: Long?) = value?.takeIf { it in 0..MAX_COUNTER }
            val values = listOf(valid(usage.input), valid(usage.output), valid(usage.reasoning), valid(usage.cached))
            if (values.all { it == null }) return null
            return UsageRecord(providerId = provider.id, providerName = provider.name.take(200), model = model.orEmpty().take(300),
                inputTokens = values[0], outputTokens = values[1], reasoningTokens = values[2], cachedTokens = values[3])
        }
    }
}

data class ModelUsage(
    val providerId: String,
    val providerName: String,
    val model: String,
    val responses: Long,
    val input: Long,
    val output: Long,
    val reasoning: Long,
    val cached: Long,
    val inputKnown: Long = 0,
    val outputKnown: Long = 0,
    val reasoningKnown: Long = 0,
    val cachedKnown: Long = 0,
)

data class DayUsage(val day: String, val input: Long, val output: Long)
