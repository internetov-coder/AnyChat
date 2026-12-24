package com.anychat.app.nativeui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.anychat.app.nativeui.data.Appearance
import com.anychat.app.nativeui.data.AccentPreference
import com.anychat.app.nativeui.data.AppearancePreferences
import com.anychat.app.nativeui.data.LegacyBackupReader
import com.anychat.app.nativeui.data.PreviewDatabase
import com.anychat.app.nativeui.data.PreviewRepository
import com.anychat.app.nativeui.data.ThemePreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ImportState { IDLE, LOADING, SUCCESS, DUPLICATE, FAILED }

class PreviewViewModel(application: Application) : AndroidViewModel(application) {
    private val database = PreviewDatabase.open(application)
    private val repository = PreviewRepository(database)
    private val preferences = AppearancePreferences(application)
    private val setupPreferences = application.getSharedPreferences("native_onboarding", Application.MODE_PRIVATE)
    private val mutableSetupFinished = MutableStateFlow(setupPreferences.getBoolean("finished", false))
    internal val setupFinished = mutableSetupFinished.asStateFlow()

    internal fun finishSetup() {
        setupPreferences.edit().putBoolean("finished", true).apply()
        mutableSetupFinished.value = true
    }
    val chats = repository.dao.observeChats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val appearance = preferences.appearance
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Appearance())
    private val mutableImportState = MutableStateFlow(ImportState.IDLE)
    val importState = mutableImportState.asStateFlow()
    private val mutableIncomingShare = MutableStateFlow<IncomingShare?>(null)
    internal val incomingShare = mutableIncomingShare.asStateFlow()
    private val mutableNavigationRequest = MutableStateFlow<String?>(null)
    internal val navigationRequest = mutableNavigationRequest.asStateFlow()
    internal fun offerShare(share: IncomingShare) { mutableIncomingShare.value = share }
    internal fun dismissShare(id: String) { if (mutableIncomingShare.value?.id == id) mutableIncomingShare.value = null }
    internal fun navigateToTasks() { mutableNavigationRequest.value = "tasks" }
    internal fun navigateToChat(id: String) { mutableNavigationRequest.value = "chat:$id" }
    internal fun clearNavigationRequest() { mutableNavigationRequest.value = null }
    internal fun navigateToQuickEntry(entry: String) { mutableNavigationRequest.value = entry }

    fun branches(archive: String, chat: Long) = repository.dao.observeBranches(archive, chat)
    fun messages(archive: String, branch: Long, limit: Int) = repository.dao.observeMessages(archive, branch, limit)

    fun importArchive(uri: Uri) {
        if (mutableImportState.value == ImportState.LOADING) return
        mutableImportState.value = ImportState.LOADING
        viewModelScope.launch {
            mutableImportState.value = try {
                val inserted = withContext(Dispatchers.IO) {
                    val snapshot = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?.use { LegacyBackupReader().read(it) }
                        ?: error("Archive cannot be opened")
                    repository.importSnapshot(snapshot)
                }
                if (inserted) ImportState.SUCCESS else ImportState.DUPLICATE
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ImportState.FAILED
            }
        }
    }

    fun dismissImportStatus() {
        if (mutableImportState.value != ImportState.LOADING) {
            mutableImportState.value = ImportState.IDLE
        }
    }

    fun setTheme(theme: ThemePreference) {
        viewModelScope.launch { preferences.setTheme(theme) }
    }

    fun setHaptics(enabled: Boolean) { viewModelScope.launch { preferences.setHaptics(enabled) } }

    fun setAccent(accent: AccentPreference) {
        viewModelScope.launch { preferences.setAccent(accent) }
    }

    fun setDynamicColors(enabled: Boolean) {
        viewModelScope.launch { preferences.setDynamicColors(enabled) }
    }

    override fun onCleared() {
        database.close()
        super.onCleared()
    }
}
