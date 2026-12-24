package com.anychat.app.nativeui.data

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

internal object ProfilePrompt {
    private val marker = Regex("\\{(agent_name|date|time|weekday|timezone|locale|android|device|battery)\\}")

    fun expand(template: String, name: String, now: ZonedDateTime, locale: Locale, android: String, device: String, battery: Int?): String {
        val values = mapOf(
            "agent_name" to name,
            "date" to now.toLocalDate().toString(),
            "time" to now.format(DateTimeFormatter.ofPattern("HH:mm", locale)),
            "weekday" to now.dayOfWeek.getDisplayName(TextStyle.FULL, locale),
            "timezone" to now.zone.id,
            "locale" to locale.toLanguageTag(),
            "android" to android,
            "device" to device,
            "battery" to battery?.takeIf { it in 0..100 }?.let { "$it%" },
        )
        return marker.replace(template) { values[it.groupValues[1]] ?: it.value }
    }
}
