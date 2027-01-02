package com.anychat.app.nativeui.agent

internal object PhoneControlPolicy {
    private val passive = setOf("read_screen", "phone_screen", "wait", "wait_for")

    fun needsApproval(action: String, confirmPhoneActions: Boolean, autoApproveOpenApp: Boolean): Boolean {
        if (action in passive) return false
        if (!confirmPhoneActions) return false
        if (action == "open_app" && autoApproveOpenApp) return false
        return true
    }
}
