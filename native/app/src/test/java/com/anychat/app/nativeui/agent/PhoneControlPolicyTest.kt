package com.anychat.app.nativeui.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlPolicyTest {
    @Test fun passiveActionsNeverNeedApproval() {
        assertFalse(PhoneControlPolicy.needsApproval("read_screen", confirmPhoneActions = true, autoApproveOpenApp = false))
        assertFalse(PhoneControlPolicy.needsApproval("wait_for", confirmPhoneActions = true, autoApproveOpenApp = false))
    }

    @Test fun openAppCanBeTrustedSeparately() {
        assertTrue(PhoneControlPolicy.needsApproval("open_app", confirmPhoneActions = true, autoApproveOpenApp = false))
        assertFalse(PhoneControlPolicy.needsApproval("open_app", confirmPhoneActions = true, autoApproveOpenApp = true))
        assertTrue(PhoneControlPolicy.needsApproval("tap", confirmPhoneActions = true, autoApproveOpenApp = true))
    }

    @Test fun disablingConfirmSkipsEveryPhoneAction() {
        assertFalse(PhoneControlPolicy.needsApproval("tap", confirmPhoneActions = false, autoApproveOpenApp = false))
        assertFalse(PhoneControlPolicy.needsApproval("open_app", confirmPhoneActions = false, autoApproveOpenApp = false))
    }
}
