package com.anychat.app.nativeui

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

abstract class AnyChatTileService(private val entry: String) : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }

    override fun onClick() {
        super.onClick()
        unlockAndRun {
            val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .setData(Uri.parse("anychat://quick-entry/$entry")).putExtra(ENTRY_EXTRA, entry)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else launchBeforeAndroid14(intent)
        }
    }

    // The PendingIntent overload does not exist until API 34.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun launchBeforeAndroid14(intent: Intent) = startActivityAndCollapse(intent)

    companion object { const val ENTRY_EXTRA = "anychat_quick_entry" }
}

class NewChatTileService : AnyChatTileService("new_chat")
class PrivateChatTileService : AnyChatTileService("private_chat")
class VoiceChatTileService : AnyChatTileService("voice_chat")
