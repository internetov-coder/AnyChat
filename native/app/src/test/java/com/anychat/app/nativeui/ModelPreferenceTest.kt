package com.anychat.app.nativeui

import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ChatProject
import org.junit.Assert.*
import org.junit.Test

class ModelPreferenceTest {
    @Test fun projectModelOverridesProfileForNewChats() {
        val project = ChatProject(name = "Project", preferredProviderId = "project-provider", preferredModel = "project-model")
        val profile = AssistantProfile(name = "Profile", preferredProviderId = "profile-provider", preferredModel = "profile-model")
        assertEquals(ModelPreference("project-provider", "project-model"), newChatModelPreference(project, profile))
        assertEquals(ModelPreference("profile-provider", "profile-model"), newChatModelPreference(project.copy(preferredProviderId = null), profile))
    }

    @Test fun importedModelWithoutProviderDoesNotChangeSelectedProvider() {
        val project = ChatProject(name = "Imported", preferredModel = "old-model")
        assertNull(newChatModelPreference(project, null))
        assertEquals(ModelPreference("provider", null), newChatModelPreference(project.copy(preferredProviderId = "provider", preferredModel = null), null))
    }
}
