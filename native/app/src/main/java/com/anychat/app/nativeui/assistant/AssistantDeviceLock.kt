package com.anychat.app.nativeui.assistant

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

internal object AssistantLockGate {
    private val prompting = Mutex()
    private val answer = AtomicReference<CompletableDeferred<Boolean>?>(null)
    private val registered = AtomicReference<Context?>(null)
    @Volatile private var confirmedUntil = 0L

    private val readOnly = setOf(
        "ask_user", "show_ui", "update_todo", "memory_search", "load_skill", "get_weather", "web_search",
        "read_webpage", "list_chats", "read_chat", "search_messages", "list_files", "read_file",
        "read_screen", "phone_screen", "list_reminders",
    )

    suspend fun admit(context: Context, mode: LockGuard, toolName: String): Boolean {
        if (mode == LockGuard.OFF || toolName in readOnly) return true
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return true
        if (!keyguard.isDeviceSecure || !keyguard.isKeyguardLocked) return true
        if (confirmed()) return true
        return prompting.withLock {
            if (confirmed()) return@withLock true
            val pending = CompletableDeferred<Boolean>()
            answer.set(pending)
            register(context)
            try {
                val unlock = mode == LockGuard.UNLOCK
                val launched = runCatching {
                    context.startActivity(DeviceAuthActivity.intent(context, unlock))
                }.isSuccess
                if (!launched) return@withLock false
                val granted = withTimeoutOrNull(PROMPT_TIMEOUT_MS) { pending.await() } == true
                if (granted && !unlock) confirmedUntil = SystemClock.elapsedRealtime() + CONFIRMED_FOR_MS
                granted
            } finally {
                answer.set(null)
            }
        }
    }

    fun report(confirmed: Boolean) {
        answer.get()?.complete(confirmed)
    }

    private fun confirmed(): Boolean = SystemClock.elapsedRealtime() < confirmedUntil

    private fun register(context: Context) {
        val application = context.applicationContext
        if (registered.get() === application) return
        synchronized(this) {
            if (registered.get() === application) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    confirmedUntil = 0L
                }
            }
            ContextCompat.registerReceiver(application, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
            registered.set(application)
        }
    }

    private const val PROMPT_TIMEOUT_MS = 120_000L
    private const val CONFIRMED_FOR_MS = 5 * 60_000L
}
