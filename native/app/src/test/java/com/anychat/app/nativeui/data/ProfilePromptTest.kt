package com.anychat.app.nativeui.data

import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfilePromptTest {
    @Test fun resolvesKnownVariablesWithoutRecursivelyExpandingValues() {
        val now = ZonedDateTime.parse("2026-12-24T08:03:00+02:00[Europe/Kyiv]")
        assertEquals("{time} 2026-12-24 08:03 Thursday Europe/Kyiv, UTC+02:00 82% {unknown}",
            ProfilePrompt.expand("{agent_name} {date} {time} {weekday} {timezone} {battery} {unknown}",
                "{time}", now, Locale.ENGLISH, "16", "Fixture", 82))
        assertEquals("{battery}", ProfilePrompt.expand("{battery}", "Fixture", now, Locale.ENGLISH, "16", "Fixture", -1))
    }
}
