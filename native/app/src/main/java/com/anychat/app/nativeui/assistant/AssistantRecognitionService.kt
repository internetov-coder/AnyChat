package com.anychat.app.nativeui.assistant

import android.content.Intent
import android.speech.RecognitionService

class AssistantRecognitionService : RecognitionService() {
    override fun onStartListening(intent: Intent, callback: Callback) = Unit
    override fun onStopListening(callback: Callback) = Unit
    override fun onCancel(callback: Callback) = Unit
}
