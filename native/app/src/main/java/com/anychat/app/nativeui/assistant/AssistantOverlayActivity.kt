package com.anychat.app.nativeui.assistant

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.anychat.app.nativeui.ConversationSession
import com.anychat.app.nativeui.MainActivity

class AssistantOverlayActivity : ComponentActivity() {
    private val model by lazy { ConversationSession.model(application) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        enableEdgeToEdge()
        setContent {
            BackHandler { finish() }
            LiveAssistantChat(
                model = model,
                activation = 1,
                onDismiss = { finish() },
                onOpenApp = {
                    val chatId = model.conversationId.value
                    val intent = Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        chatId?.let { putExtra("open_chat", it) }
                    }
                    startActivity(intent)
                    finish()
                },
                onBackHandler = {},
            )
        }
    }
}
