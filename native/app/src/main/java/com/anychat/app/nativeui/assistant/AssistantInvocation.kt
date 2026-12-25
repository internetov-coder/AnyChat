package com.anychat.app.nativeui.assistant

import android.content.Context

enum class AssistantLayout { PANEL, COMPACT }
enum class AssistantGlow { OFF, ACCENT, RAINBOW }
enum class LockGuard { OFF, BIOMETRIC, UNLOCK }

data class AssistantInvocation(
    val layout: AssistantLayout = AssistantLayout.PANEL,
    val showOrb: Boolean = true,
    val glow: AssistantGlow = AssistantGlow.ACCENT,
    val glowGrid: Boolean = false,
    val glowThickness: Float = DEFAULT_GLOW_THICKNESS,
    val glowSeconds: Float = DEFAULT_GLOW_SECONDS,
    val lockGuard: LockGuard = LockGuard.BIOMETRIC,
) {
    companion object {
        const val MIN_GLOW_THICKNESS = 0.3f
        const val MAX_GLOW_THICKNESS = 1.5f
        const val DEFAULT_GLOW_THICKNESS = 0.75f
        const val MIN_GLOW_SECONDS = 1f
        const val MAX_GLOW_SECONDS = 6f
        const val DEFAULT_GLOW_SECONDS = 2.4f
    }
}

internal object AssistantInvocationStore {
    private const val PREFS = "assistant_invocation"

    fun load(context: Context): AssistantInvocation {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AssistantInvocation(
            layout = enumValue(prefs.getString("layout", null), AssistantLayout.PANEL),
            showOrb = prefs.getBoolean("show_orb", true),
            glow = enumValue(prefs.getString("glow", null), AssistantGlow.ACCENT),
            glowGrid = prefs.getBoolean("glow_grid", false),
            glowThickness = prefs.getFloat("glow_thickness", AssistantInvocation.DEFAULT_GLOW_THICKNESS)
                .coerceIn(AssistantInvocation.MIN_GLOW_THICKNESS, AssistantInvocation.MAX_GLOW_THICKNESS),
            glowSeconds = prefs.getFloat("glow_seconds", AssistantInvocation.DEFAULT_GLOW_SECONDS)
                .coerceIn(AssistantInvocation.MIN_GLOW_SECONDS, AssistantInvocation.MAX_GLOW_SECONDS),
            lockGuard = enumValue(prefs.getString("lock_guard", null), LockGuard.BIOMETRIC),
        )
    }

    fun save(context: Context, value: AssistantInvocation) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("layout", value.layout.name)
            .putBoolean("show_orb", value.showOrb)
            .putString("glow", value.glow.name)
            .putBoolean("glow_grid", value.glowGrid)
            .putFloat("glow_thickness", value.glowThickness)
            .putFloat("glow_seconds", value.glowSeconds)
            .putString("lock_guard", value.lockGuard.name)
            .apply()
    }

    private inline fun <reified T : Enum<T>> enumValue(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback
}
