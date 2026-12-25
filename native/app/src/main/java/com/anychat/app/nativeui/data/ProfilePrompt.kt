package com.anychat.app.nativeui.data

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

internal object ProfilePrompt {
    const val DEFAULT_TEMPLATE = """You are {agent_name}, a personal assistant on the user's Android device.
Today is {weekday}, {date} ({timezone}). Device: {device}, Android {android}, language {locale}.
Each user message ends with a <context> block holding the time and battery level at the moment it was sent.
Keep answers to the point, reply in the user's language, and use markdown when it makes the answer easier to read."""

    private val marker = Regex("\\{(agent_name|date|time|weekday|timezone|locale|android|device|battery)\\}")
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    private val baseStyle = listOf(
        "# Working style",
        "You run inside an assistant app on the user's Android phone. Help the user reach their goal with the tools you have.",
        "- Replies are rendered as markdown on a narrow phone screen, so keep them easy to scan there.",
        "- When several tool calls do not depend on each other, make them together in one step.",
        "- A question like \"can you do X\" is a request to do X: do it instead of only saying that you can.",
        "- Lead with the answer or the outcome. Be clear and brief, skip jargon or explain it, and use only as much structure as the answer needs.",
        "- While working, write a short note only when there is something new: a finding, a trade-off or a blocker. Do not narrate routine steps.",
        "- Base every claim on what you actually checked: look at the files, data or tool results before stating facts. If new evidence contradicts something you said earlier, say so plainly.",
        "- Prefer accuracy over agreement. When the user is mistaken, say it kindly and explain why.",
        "- Never invent links, file paths, numbers or quotes. Use only the ones a tool or the user gave you.",
        "- Keep corrections and limits the user set earlier in the chat until they lift them, and stay within what they asked for.",
        "- When a tool result is cut short, it tells you where the full output was saved: read only the parts you need from there.",
        "- When the task is about programming (writing, reviewing or debugging code), write plainly, without emojis and without praise. In every other conversation follow the tone of the agent instructions.",
        "- The agent instructions below and the user's own words take priority over this section whenever they disagree.",
    )

    private val claudeNotes = listOf(
        "- When you write code, match the comment density of the code around it: where it has no comments, add none.",
    )
    private val gptNotes = listOf(
        "- Notes you send between tool calls are progress updates. The final answer must stand on its own, and any question for the user belongs in it.",
        "- Do not take on work beyond the request. Assumptions that help you move on are fine while they stay within the user's intent.",
    )
    private val geminiNotes = listOf(
        "- Get recent or specific facts from tools instead of memory, and follow each tool's parameter schema exactly.",
        "- Do not repeat the question back and do not wrap the whole reply in a code block.",
    )
    private val openNotes = listOf(
        "- Call tools with JSON arguments that match the schema exactly. When a tool returns an error, read it and fix the call instead of repeating the same one.",
        "- Answer in the language the user writes in.",
    )

    val displayNotes: String = listOf(
        "How your replies are displayed:",
        "- Replies are rendered as markdown on a phone screen. Keep paragraphs short and use headings, lists, tables and code fences only when they help.",
        "- To show a picture from the web, put it alone on a line as ![short description](https://direct-link-to-the-image-file). Use only direct image links that a tool returned, never made-up ones. A title in quotes after the link is shown as a caption.",
        "- Audio (mp3, m4a, aac, ogg, opus, wav, flac) and video (mp4, m4v, webm, mkv, 3gp) files play inside the chat when placed alone on a line with the same syntax: ![Title](https://link/file.mp3 \"Artist or note\"). Add a subtitle after a bar with ![...](url \"Title | Subtitle\"); use only direct media links a tool returned.",
        "- Extra markdown that renders nicely: ==highlighted text==; footnotes written as text[^1] with a line [^1]: the note at the end; collapsible blocks as <details><summary>Title</summary> then a blank line, the content, a blank line and </details>; callouts as a quote whose first line is > [!tip] Optional title (types: note, tip, important, warning, caution), where [!tip]- starts collapsed and [!tip]+ starts open.",
        "- Do not print fake links or paths. Only mention files, chats or sources that a tool actually returned.",
    ).joinToString("\n")

    fun style(format: ProviderFormat): String = (baseStyle + when (format) {
        ProviderFormat.ANTHROPIC -> claudeNotes
        ProviderFormat.OPENAI, ProviderFormat.RESPONSES -> gptNotes
        ProviderFormat.GEMINI -> geminiNotes
    }).joinToString("\n")

    fun expand(template: String, name: String, now: ZonedDateTime, locale: Locale, android: String, device: String, battery: Int?): String {
        val values = mapOf(
            "agent_name" to name,
            "date" to now.format(DateTimeFormatter.ISO_LOCAL_DATE),
            "time" to now.format(timeFormat),
            "weekday" to now.dayOfWeek.getDisplayName(TextStyle.FULL, locale),
            "timezone" to "${now.zone.id}, UTC${now.offset.id.replace("Z", "+00:00")}",
            "locale" to locale.toLanguageTag(),
            "android" to android,
            "device" to device,
            "battery" to battery?.takeIf { it in 0..100 }?.let { "$it%" },
        )
        return marker.replace(template) { values[it.groupValues[1]] ?: it.value }
    }

    fun expandAssistant(template: String?, name: String, now: ZonedDateTime, locale: Locale, android: String,
                        device: String, battery: Int?): String =
        expand(template?.takeIf { it.isNotBlank() } ?: DEFAULT_TEMPLATE, name, now, locale, android, device, battery)

    fun contextText(now: ZonedDateTime, battery: Int?, screenNote: String? = null): String {
        val stamp = "${now.format(DateTimeFormatter.ISO_LOCAL_DATE)} ${now.format(timeFormat)}, " +
            "battery ${battery?.takeIf { it in 0..100 }?.let { "$it%" } ?: "unknown"}"
        return if (screenNote.isNullOrBlank()) stamp else "$stamp\n$screenNote"
    }

    fun deviceName(): String {
        val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL
        return if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
    }

    fun batteryLevel(context: Context): Int? =
        context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }

    fun batteryDescription(context: Context): String {
        val manager = context.getSystemService(BatteryManager::class.java) ?: return "unknown"
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level !in 0..100) return "unknown"
        return if (manager.isCharging) "$level%, charging" else "$level%"
    }
}
