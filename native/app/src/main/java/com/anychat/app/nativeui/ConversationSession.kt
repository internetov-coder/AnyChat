package com.anychat.app.nativeui

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore

/** Ordinary chats survive Activity recreation or dismissal while the app process remains alive. */
internal object ConversationSession {
    private val store = ViewModelStore()

    fun model(application: Application): ConversationViewModel = ViewModelProvider(
        store, ViewModelProvider.AndroidViewModelFactory.getInstance(application),
    )[ConversationViewModel::class.java]
}
