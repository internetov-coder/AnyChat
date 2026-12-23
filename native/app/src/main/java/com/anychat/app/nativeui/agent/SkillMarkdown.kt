package com.anychat.app.nativeui.agent

object SkillMarkdown {
    const val MAX_CHARS = 64 * 1024

    fun matches(markdown: String, name: String, prompt: String): Boolean {
        fun normalize(value: String) = value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        val normalized = " " + normalize(prompt) + " "
        val triggers = mutableListOf(name)
        val lines = markdown.lines()
        if (lines.firstOrNull()?.trim() == "---") {
            var reading = false
            for (line in lines.drop(1).take(80)) {
                if (line.trim() == "---") break
                if (line.trimStart().startsWith("triggers:")) {
                    reading = true
                    triggers.addAll(line.substringAfter(':').trim().removeSurrounding("[", "]").split(','))
                } else if (reading && line.trimStart().startsWith("- ")) triggers.add(line.trimStart().removePrefix("- "))
                else reading = false
            }
        }
        return triggers.map { normalize(it.trim().removeSurrounding("\"").removeSurrounding("'")) }
            .filter { it.isNotBlank() && it.length >= 3 }.take(13).any { normalized.contains(" $it ") }
    }

    fun parse(source: String, fallbackName: String): Skill {
        require(source.length <= MAX_CHARS)
        val normalized = source.removePrefix("\uFEFF").replace("\r\n", "\n")
        val lines = normalized.lines()
        var title = fallbackName.substringBeforeLast('.').trim().take(80)
        var description = ""
        if (lines.firstOrNull()?.trim() == "---") {
            val end = (1 until minOf(lines.size, 80)).firstOrNull { lines[it].trim() == "---" } ?: error("Open frontmatter")
            for (line in lines.subList(1, end)) {
                val key = line.substringBefore(':').trim()
                val value = line.substringAfter(':', "").trim().removeSurrounding("\"").removeSurrounding("'")
                when (key) {
                    "name" -> if (value.isNotBlank()) title = value.take(80)
                    "description" -> description = value.take(300)
                }
            }
        }
        require(title.isNotBlank())
        return Skill(name = title, description = description, markdown = normalized)
    }
}
