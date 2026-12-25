package com.anychat.app.nativeui

import androidx.compose.runtime.saveable.listSaver
import com.anychat.app.nativeui.data.AssistantProfile

internal enum class SetupPreset(val title: Int, val caption: Int, val agentEnabled: Boolean) {
    CHAT(R.string.setup_chat_mode, R.string.setup_chat_detail, false),
    ASSISTANT(R.string.setup_agent_mode, R.string.setup_agent_detail, true),
    BOTH(R.string.setup_both_mode, R.string.setup_both_detail, false),
}

internal enum class SetupStep(val title: Int) {
    WELCOME(R.string.setup_welcome),
    ABOUT(R.string.anychat_about),
    GOALS(R.string.setup_goals),
    EXPERIENCE(R.string.setup_experience),
    PLACES(R.string.setup_places),
    MODE(R.string.setup_mode_title),
    AGENTS(R.string.assistant_profiles),
    ABILITIES(R.string.agent_tools),
    PROVIDER(R.string.setup_provider_title),
    ASSISTANT(R.string.system_assistant),
    PERMISSIONS(R.string.setup_permissions_title),
    FIRST_PROFILE(R.string.setup_first_profile),
    DONE(R.string.setup_done),
}

internal enum class SetupGoal(val label: Int, val advanced: Boolean = false) {
    ASK(R.string.setup_goal_ask), SCREEN(R.string.setup_goal_screen), REMINDERS(R.string.tasks), VOICE(R.string.voice_conversation),
    FILES(R.string.setup_goal_files, advanced = true), AUTOMATE(R.string.setup_goal_automate, advanced = true),
}

internal enum class SetupExperience(val label: Int) {
    KEY(R.string.setup_experience_key), TERMINAL(R.string.setup_experience_terminal),
    PROVIDER(R.string.setup_experience_provider), NONE(R.string.setup_experience_none),
}

internal enum class SetupPlace(val label: Int) {
    CHAT(R.string.setup_place_chat), ASSIST(R.string.system_assistant), VOICE(R.string.voice_conversation),
}

internal data class SetupDraft(
    val goals: Int = 0,
    val experience: Int = 0,
    val places: Int = 0,
    val chosen: SetupPreset? = null,
    val profileName: String = "",
    val shape: ProfileBadgeShape = ProfileBadgeShape.DEFAULT,
    val tone: ProfileBadgeTone = ProfileBadgeTone.DEFAULT,
    val fallbackPreset: SetupPreset = SetupPreset.CHAT,
) {
    val recommendation: SetupPreset?
        get() {
            if (goals == 0 && experience == 0) return null
            val advanced = SetupGoal.entries.any { it.advanced && hasGoal(it) } ||
                SetupExperience.entries.any { it != SetupExperience.NONE && hasExperience(it) }
            return when {
                !advanced -> SetupPreset.CHAT
                goals != 0 && SetupGoal.entries.none { !it.advanced && hasGoal(it) } -> SetupPreset.ASSISTANT
                else -> SetupPreset.BOTH
            }
        }
    val preset get() = chosen ?: recommendation ?: fallbackPreset
    val wantsAssistant get() = hasGoal(SetupGoal.SCREEN) || hasPlace(SetupPlace.ASSIST)
    val wantsMicrophone get() = hasGoal(SetupGoal.VOICE) || hasPlace(SetupPlace.VOICE)

    fun hasGoal(value: SetupGoal) = goals and value.bit != 0
    fun hasExperience(value: SetupExperience) = experience and value.bit != 0
    fun hasPlace(value: SetupPlace) = places and value.bit != 0

    fun toggle(value: SetupGoal) = copy(goals = goals xor value.bit)
    fun toggle(value: SetupPlace) = copy(places = places xor value.bit)
    fun toggle(value: SetupExperience) = copy(experience = if (value == SetupExperience.NONE) {
        if (hasExperience(value)) 0 else value.bit
    } else (experience xor value.bit) and SetupExperience.NONE.bit.inv())

    fun profile(id: String) = AssistantProfile(id = id, name = profileName.trim().ifBlank { "Pebble" }, memoryEnabled = true,
        badgeShape = shape.name, badgeTone = tone.name)

    companion object {
        val Saver = listSaver<SetupDraft, Any>(
            save = { listOf(it.goals, it.experience, it.places, it.chosen?.name.orEmpty(), it.profileName, it.shape.name, it.tone.name, it.fallbackPreset.name) },
            restore = { values ->
                SetupDraft(values[0] as Int, values[1] as Int, values[2] as Int,
                    SetupPreset.entries.firstOrNull { it.name == values[3] }, values[4] as String,
                    ProfileBadgeShape.entries.firstOrNull { it.name == values[5] } ?: ProfileBadgeShape.DEFAULT,
                    ProfileBadgeTone.entries.firstOrNull { it.name == values[6] } ?: ProfileBadgeTone.DEFAULT,
                    SetupPreset.entries.firstOrNull { it.name == values.getOrNull(7) } ?: SetupPreset.CHAT)
            },
        )
    }
}

internal fun setupSteps(draft: SetupDraft, retake: Boolean): List<SetupStep> = buildList {
    if (!retake) addAll(listOf(SetupStep.WELCOME, SetupStep.ABOUT))
    addAll(listOf(SetupStep.GOALS, SetupStep.EXPERIENCE, SetupStep.PLACES, SetupStep.MODE))
    if (retake) return@buildList
    val profiles = draft.preset != SetupPreset.CHAT
    if (profiles) addAll(listOf(SetupStep.AGENTS, SetupStep.ABILITIES))
    add(SetupStep.PROVIDER)
    if (draft.wantsAssistant) add(SetupStep.ASSISTANT)
    add(SetupStep.PERMISSIONS)
    if (profiles) add(SetupStep.FIRST_PROFILE)
    add(SetupStep.DONE)
}

private val Enum<*>.bit get() = 1 shl ordinal
