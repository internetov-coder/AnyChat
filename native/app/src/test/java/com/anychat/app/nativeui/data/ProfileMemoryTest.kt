package com.anychat.app.nativeui.data

import org.junit.Assert.*
import org.junit.Test

class ProfileMemoryTest {
    @Test fun cosineRejectsIncompatibleAndZeroVectors() {
        assertNull(SemanticMemory.cosine(listOf(0.0, 0.0), listOf(1.0, 1.0)))
        assertNull(SemanticMemory.cosine(listOf(1.0), listOf(1.0, 2.0)))
        assertEquals(1.0, requireNotNull(SemanticMemory.cosine(listOf(2.0, 0.0), listOf(4.0, 0.0))), .00001)
        assertEquals(0.0, requireNotNull(SemanticMemory.cosine(listOf(2.0, 0.0), listOf(0.0, 1.0))), .00001)
    }
    @Test fun pinnedNotesAreIncludedWithoutAKeywordMatchAndDoNotDuplicateMatches() {
        val pinned = ProfileMemoryEntry(profileId = "profile", title = "Routine", normalizedTitle = "routine", content = "Compose", pinned = true)
        val matched = pinned.copy(id = "other", title = "Compose", normalizedTitle = "compose", pinned = false)
        assertEquals(listOf(pinned), MemoryRecall.forPrompt(listOf(matched, pinned), "unrelated"))
        assertEquals(listOf(pinned, matched), MemoryRecall.forPrompt(listOf(matched, pinned), "Compose"))
    }

    @Test fun recallRanksTitlesAndSupportsUnicode() {
        val entries = listOf(
            ProfileMemoryEntry(profileId = "profile", title = "Routine", normalizedTitle = "routine", content = "Пишу Kotlin", updatedAt = 1),
            ProfileMemoryEntry(profileId = "profile", title = "Kotlin", normalizedTitle = "kotlin", content = "Android project", updatedAt = 2),
            ProfileMemoryEntry(profileId = "profile", title = "Music", normalizedTitle = "music", content = "Piano", updatedAt = 3),
        )
        assertEquals(listOf("Kotlin", "Routine"), MemoryRecall.select(entries, "KOTLIN", 4).map { it.title })
        assertEquals(listOf("Routine"), MemoryRecall.select(entries, "пишу", 4).map { it.title })
        assertTrue(MemoryRecall.select(entries, "unrelated", 4).isEmpty())
        assertEquals("Music", MemoryRecall.select(entries, "", 1, includeRecent = true).single().title)
    }

    @Test fun toolPolicyIsIndependentForEveryProfile() {
        val profile = AssistantProfile(name = "Test", toolMask = ProfileTool.WEB.bit or ProfileTool.MEMORY.bit)
        assertTrue(profile.allows(ProfileTool.WEB))
        assertTrue(profile.allows(ProfileTool.MEMORY))
        assertFalse(profile.allows(ProfileTool.SHELL))
        assertFalse(profile.allows(ProfileTool.ROOT))
    }
}
