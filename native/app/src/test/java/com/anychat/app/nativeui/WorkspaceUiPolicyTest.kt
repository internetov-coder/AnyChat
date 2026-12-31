package com.anychat.app.nativeui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceUiPolicyTest {
    @Test fun chatChromeSwitchesImmediately() {
        assertTrue(WorkspaceUiPolicy.chromeFollowsImmediately("chat"))
        assertFalse(WorkspaceUiPolicy.chromeFollowsImmediately("settings"))
        assertFalse(WorkspaceUiPolicy.chromeFollowsImmediately("home"))
    }

    @Test fun undoSnackbarStaysOnTheChatList() {
        assertTrue(WorkspaceUiPolicy.undoSnackbarVisible("home"))
        assertFalse(WorkspaceUiPolicy.undoSnackbarVisible("files"))
        assertFalse(WorkspaceUiPolicy.undoSnackbarVisible("settings"))
        assertFalse(WorkspaceUiPolicy.undoSnackbarVisible("chat"))
    }

    @Test fun catalogLoadIsNotRestartedForTheSameProvider() {
        assertTrue(WorkspaceUiPolicy.reuseCatalogLoad(force = false, loading = true, catalogProviderId = "kilo", requestedProviderId = "kilo"))
        assertFalse(WorkspaceUiPolicy.reuseCatalogLoad(force = true, loading = true, catalogProviderId = "kilo", requestedProviderId = "kilo"))
        assertFalse(WorkspaceUiPolicy.reuseCatalogLoad(force = false, loading = true, catalogProviderId = "kilo", requestedProviderId = "other"))
        assertTrue(WorkspaceUiPolicy.catalogBelongsTo("kilo", "kilo"))
        assertFalse(WorkspaceUiPolicy.catalogBelongsTo("kilo", null))
    }
}
