package com.anychat.app.nativeui.assistant

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import com.anychat.app.nativeui.R

class DeviceAuthActivity : Activity() {
    private var signal: CancellationSignal? = null
    private var concluded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        runCatching {
            if (intent.getBooleanExtra(EXTRA_UNLOCK, false)) requestUnlock() else confirm()
        }.onFailure { conclude(false) }
    }

    override fun onDestroy() {
        signal?.cancel()
        if (!concluded) AssistantLockGate.report(false)
        super.onDestroy()
    }

    private fun confirm() {
        if (Build.VERSION.SDK_INT < 28) {
            @Suppress("DEPRECATION")
            val unlock = getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(
                getString(R.string.lock_auth_title), getString(R.string.lock_auth_subtitle),
            )
            if (unlock == null) conclusion(false) else startActivityForResult(unlock, REQUEST_CREDENTIAL)
            return
        }
        val builder = BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.lock_auth_title))
            .setSubtitle(getString(R.string.lock_auth_subtitle))
        if (Build.VERSION.SDK_INT >= 29) {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        val cancellation = CancellationSignal().also { signal = it }
        builder.build().authenticate(
            cancellation,
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = conclusion(true)
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = conclusion(false)
            },
        )
    }

    private fun requestUnlock() {
        val manager = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT < 26 || manager == null) {
            conclusion(false)
            return
        }
        manager.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = conclusion(true)
            override fun onDismissCancelled() = conclusion(false)
            override fun onDismissError() = conclusion(false)
        })
    }

    @Deprecated("Used for API 24-27 credential confirmation")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CREDENTIAL) conclusion(resultCode == RESULT_OK)
    }

    private fun conclude(confirmed: Boolean) {
        if (concluded) return
        concluded = true
        AssistantLockGate.report(confirmed)
        finish()
    }

    private fun conclusion(confirmed: Boolean) = runOnUiThread { conclude(confirmed) }

    companion object {
        private const val EXTRA_UNLOCK = "unlock"
        private const val REQUEST_CREDENTIAL = 4401

        fun intent(context: Context, unlock: Boolean): Intent =
            Intent(context, DeviceAuthActivity::class.java)
                .putExtra(EXTRA_UNLOCK, unlock)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
