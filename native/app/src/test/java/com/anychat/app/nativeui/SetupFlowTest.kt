package com.anychat.app.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupFlowTest {
    @Test
    fun recommendsFromAnswersButKeepsAnExplicitMode() {
        val advanced = SetupDraft().toggle(SetupGoal.FILES)
        assertEquals(SetupPreset.ASSISTANT, advanced.preset)
        assertEquals(SetupPreset.BOTH, advanced.toggle(SetupGoal.ASK).preset)
        val chosen = advanced.copy(chosen = SetupPreset.CHAT).toggle(SetupExperience.TERMINAL)
        assertEquals(SetupPreset.ASSISTANT, chosen.recommendation)
        assertEquals(SetupPreset.CHAT, chosen.preset)
    }

    @Test
    fun noExperienceIsExclusiveAndCanBeCleared() {
        val noExperience = SetupDraft().toggle(SetupExperience.KEY).toggle(SetupExperience.NONE)
        assertFalse(noExperience.hasExperience(SetupExperience.KEY))
        assertTrue(noExperience.hasExperience(SetupExperience.NONE))
        assertEquals(0, noExperience.toggle(SetupExperience.NONE).experience)
        assertFalse(noExperience.toggle(SetupExperience.TERMINAL).hasExperience(SetupExperience.NONE))
    }

    @Test
    fun conditionalPagesDoNotLeakIntoTheSurveyRetake() {
        val draft = SetupDraft().toggle(SetupGoal.AUTOMATE).toggle(SetupPlace.ASSIST)
        val full = setupSteps(draft, retake = false)
        assertEquals(13, full.size)
        assertTrue(full.indexOf(SetupStep.ASSISTANT) < full.indexOf(SetupStep.PERMISSIONS))
        assertTrue(SetupStep.FIRST_PROFILE in full)
        assertFalse(SetupStep.FIRST_PROFILE in setupSteps(SetupDraft(), retake = false))
        assertEquals(listOf(SetupStep.GOALS, SetupStep.EXPERIENCE, SetupStep.PLACES, SetupStep.MODE), setupSteps(draft, retake = true))
    }
}
