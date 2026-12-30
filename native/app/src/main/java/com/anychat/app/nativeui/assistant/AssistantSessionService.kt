package com.anychat.app.nativeui.assistant

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.anychat.app.nativeui.ConversationSession
import com.anychat.app.nativeui.MainActivity

class AssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = LiveAssistantSession(this)
}

private class LiveAssistantSession(private val appContext: Context) : VoiceInteractionSession(appContext),
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private var host: FrameLayout? = null
    private var activation = 0
    private var currentChatId: String? = null
    private var backHandler: (() -> Boolean)? = null

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore = ViewModelStore()
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onCreateContentView(): View {
        configureWindow()
        return FrameLayout(context).also { host = it }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        AssistantScreenContext.clear()
        AssistantScreenContext.captureAccessibility()
        activation++
        mountContent()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onHide() {
        host?.removeAllViews()
        backHandler = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onHide()
    }

    override fun onHandleAssist(state: AssistState) {
        if (Build.VERSION.SDK_INT >= 29) {
            AssistantScreenContext.recordStructure(state.assistStructure)
        }
        val application = appContext.applicationContext as android.app.Application
        ConversationSession.model(application).setAssistantScreenNote(AssistantScreenContext.openedOverNote(appContext))
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        AssistantScreenContext.recordScreenshot(screenshot)
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (backHandler?.invoke() != true) hide()
    }

    private fun configureWindow() {
        window.window?.let { sessionWindow ->
            sessionWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            WindowCompat.setDecorFitsSystemWindows(sessionWindow, false)
            sessionWindow.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            sessionWindow.setGravity(Gravity.FILL)
            sessionWindow.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            sessionWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            sessionWindow.decorView.let { decor ->
                decor.setViewTreeLifecycleOwner(this)
                decor.setViewTreeViewModelStoreOwner(this)
                decor.setViewTreeSavedStateRegistryOwner(this)
            }
        }
    }

    private fun mountContent() {
        val host = host ?: return
        host.removeAllViews()
        val application = appContext.applicationContext as android.app.Application
        val model = ConversationSession.model(application)
        val resultOwner = AssistantResultRegistryOwner(context)
        val view = ComposeView(context).apply {
            setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides resultOwner) {
                    LiveAssistantChat(
                        model = model,
                        activation = activation,
                        onDismiss = { hide() },
                        onOpenApp = {
                            currentChatId = model.conversationId.value
                            openInApp()
                        },
                        onBackHandler = { backHandler = it },
                    )
                }
            }
        }
        host.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun openInApp() {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            currentChatId?.let { putExtra("open_chat", it) }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching { startAssistantActivity(intent) }
                .onFailure { runCatching { appContext.startActivity(intent) } }
        } else runCatching { appContext.startActivity(intent) }
        hide()
    }
}
