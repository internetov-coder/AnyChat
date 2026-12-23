package com.anychat.app.nativeui.agent

import org.junit.Assert.*
import org.junit.Test

class SkillMarkdownTest {
    @Test fun parsesMarkdownAndFrontmatter() {
        val source = "---\nname: translator\ndescription: Translate text\ntriggers: [translate, translation]\n---\n# Instructions\nKeep meaning."
        val skill = SkillMarkdown.parse(source, "fallback.md")
        assertEquals("translator", skill.name)
        assertEquals("Translate text", skill.description)
        assertEquals(source, skill.markdown)
        assertTrue(SkillMarkdown.matches(source, skill.name, "Please translate this"))
        assertFalse(SkillMarkdown.matches(source, skill.name, "retranslator"))
    }
}
