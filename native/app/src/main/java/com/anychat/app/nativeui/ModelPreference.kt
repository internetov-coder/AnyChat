package com.anychat.app.nativeui

import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ChatProject

internal data class ModelPreference(val providerId: String, val model: String?)

internal fun newChatModelPreference(project: ChatProject?, profile: AssistantProfile?): ModelPreference? =
    project?.preferredProviderId?.let { ModelPreference(it, project.preferredModel) }
        ?: profile?.preferredProviderId?.let { ModelPreference(it, profile.preferredModel) }
