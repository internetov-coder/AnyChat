package com.anychat.app.nativeui.data

import androidx.room.withTransaction
import java.util.Locale

internal object MemoryRecall {
    const val PIN_LIMIT = 8
    private val word = Regex("[\\p{L}\\p{N}]{3,}")
    fun titleKey(title: String) = title.trim().lowercase(Locale.ROOT)
    fun select(entries: List<ProfileMemoryEntry>, query: String, limit: Int, includeRecent: Boolean = false): List<ProfileMemoryEntry> {
        val terms = word.findAll(query.take(4000).lowercase(Locale.ROOT)).map { it.value }.distinct().take(32).toList()
        val ranked = entries.map { entry ->
            val title = entry.normalizedTitle
            val content = entry.content.lowercase(Locale.ROOT)
            val score = terms.sumOf { term -> (if (term in title) 3 else 0) + (if (term in content) 1 else 0) }
            entry to score
        }.filter { it.second > 0 || includeRecent && terms.isEmpty() }
            .sortedWith(compareByDescending<Pair<ProfileMemoryEntry, Int>> { it.second }.thenByDescending { it.first.updatedAt })
        return ranked.take(limit.coerceIn(1, 20)).map { it.first }
    }

    fun forPrompt(entries: List<ProfileMemoryEntry>, query: String): List<ProfileMemoryEntry> {
        val pinned = entries.filter { it.pinned }.take(PIN_LIMIT)
        return pinned + select(entries.filterNot { it.pinned }, query, 4)
    }
}

internal class ProfileMemoryRepository(private val database: ConversationDatabase, private val semantic: SemanticMemory? = null) {
    private val dao = database.dao()
    private suspend fun requireEnabled(profileId: String) {
        val profile = dao.profile(profileId)
        require(profile?.memoryEnabled == true && profile.allows(ProfileTool.MEMORY)) { "Profile memory is disabled" }
    }

    suspend fun recall(profile: AssistantProfile, prompt: String, config: ProviderConfig? = null, embeddingModel: String? = null): List<ProfileMemoryEntry> {
        if (!profile.memoryEnabled || !profile.allows(ProfileTool.MEMORY)) return emptyList()
        val entries = dao.memories(profile.id)
        if (semantic != null && config != null && !embeddingModel.isNullOrBlank()) {
            val ranked = kotlinx.coroutines.withTimeoutOrNull(12_000) { semantic.rank(config, embeddingModel, entries.filterNot { it.pinned }, prompt, 4) }
            if (ranked != null) return entries.filter { it.pinned }.take(MemoryRecall.PIN_LIMIT) + ranked
        }
        return MemoryRecall.forPrompt(entries, prompt)
    }

    suspend fun search(profileId: String, query: String): List<ProfileMemoryEntry> {
        requireEnabled(profileId)
        return MemoryRecall.select(dao.memories(profileId), query, 8, includeRecent = true)
    }

    suspend fun previous(profileId: String, title: String): ProfileMemoryEntry? {
        requireEnabled(profileId)
        return dao.memoryByTitle(profileId, MemoryRecall.titleKey(title))
    }

    suspend fun entry(profileId: String, id: String): ProfileMemoryEntry? {
        requireEnabled(profileId)
        return dao.memory(profileId, id)
    }

    suspend fun saveApproved(profileId: String, title: String, content: String, previous: ProfileMemoryEntry?) = database.withTransaction {
        requireEnabled(profileId)
        val current = dao.memoryByTitle(profileId, MemoryRecall.titleKey(title))
        require(current == previous) { "Memory changed during approval" }
        save(profileId, title, content, previous, previous?.pinned == true)
    }

    suspend fun saveManual(profileId: String, title: String, content: String, previous: ProfileMemoryEntry?, pinned: Boolean) = database.withTransaction {
        require(dao.profile(profileId) != null)
        if (previous != null) require(dao.memory(profileId, previous.id) == previous) { "Memory changed" }
        save(profileId, title, content, previous, pinned)
    }

    private suspend fun save(profileId: String, title: String, content: String, previous: ProfileMemoryEntry?, pinned: Boolean): ProfileMemoryEntry {
        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        require(cleanTitle.length in 1..100 && cleanContent.length in 1..4000)
        val key = MemoryRecall.titleKey(cleanTitle)
        val existing = dao.memoryByTitle(profileId, key)
        require(existing == null || existing.id == previous?.id) { "Memory title already exists" }
        if (previous == null) require(dao.memoryCount(profileId) < 256) { "Memory limit reached" }
        if (pinned && previous?.pinned != true) require(dao.pinnedMemoryCount(profileId) < MemoryRecall.PIN_LIMIT)
        val entry = if (previous == null) ProfileMemoryEntry(profileId = profileId, title = cleanTitle, normalizedTitle = key, content = cleanContent, pinned = pinned)
            else previous.copy(title = cleanTitle, normalizedTitle = key, content = cleanContent, updatedAt = System.currentTimeMillis(), pinned = pinned)
        dao.saveMemory(entry)
        return entry
    }

    suspend fun forget(profileId: String, previous: ProfileMemoryEntry, requireApprovalScope: Boolean) = database.withTransaction {
        if (requireApprovalScope) requireEnabled(profileId)
        require(dao.memory(profileId, previous.id) == previous) { "Memory changed" }
        dao.deleteMemory(profileId, previous.id)
    }
}
