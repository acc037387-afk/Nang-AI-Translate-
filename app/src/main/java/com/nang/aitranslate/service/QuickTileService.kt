package com.nang.aitranslate.service

import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.nang.aitranslate.NangApp
import com.nang.aitranslate.R
import com.nang.aitranslate.overlay.OverlayService

/**
 * Quick Settings tile: one tap from anywhere to turn the floating translator on/off.
 */
class QuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        tile.state = if (OverlayService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = getString(R.string.tile_label)
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val app = NangApp.instance
        if (OverlayService.running) {
            app.prefs.update { it.copy(bubbleEnabled = false) }
            OverlayService.stop(this)
        } else {
            app.prefs.update { it.copy(bubbleEnabled = true) }
            OverlayService.start(this)
        }
        refresh()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refresh()
    }
}
