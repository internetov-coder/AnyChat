package com.anychat.app.nativeui

internal object WorkspaceUiPolicy {
    fun chromeFollowsImmediately(target: String): Boolean = target == "chat" || target == "private"

    fun undoSnackbarVisible(screen: String): Boolean = screen == "home"

    fun catalogBelongsTo(providerId: String?, catalogProviderId: String?): Boolean =
        providerId != null && providerId == catalogProviderId

    fun reuseCatalogLoad(force: Boolean, loading: Boolean, catalogProviderId: String?, requestedProviderId: String): Boolean =
        !force && loading && catalogProviderId == requestedProviderId
}
