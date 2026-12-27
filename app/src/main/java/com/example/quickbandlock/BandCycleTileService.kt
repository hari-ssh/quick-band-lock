package com.example.quickbandlock

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BandCycleTileService : TileService() {

    companion object {
        fun requestTileRefresh(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, BandCycleTileService::class.java),
                )
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        renderTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        renderTile()
    }

    private fun renderTile(overrideLabel: String? = null, overrideSubtitle: String? = null) {
        val tile = qsTile ?: return
        val cycle = PresetStore.loadCyclePresets(this)
        val activeIdx = cycle.indexOfFirst { PresetStore.getActivePreset(this, it.sim) == it.id }
        val active = cycle.getOrNull(activeIdx)
        val display = active ?: cycle.firstOrNull()

        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_band)
        tile.label = overrideLabel ?: display?.label?.ifBlank { display.name } ?: "Band Lock"

        val liveBand = PresetStore.loadLastLiveBand(this)
        val subtitle = overrideSubtitle ?: when {
            cycle.isEmpty() -> "No presets"
            active != null && liveBand != null -> "$liveBand · ${activeIdx + 1}/${cycle.size}"
            active != null -> "${activeIdx + 1}/${cycle.size} · Tap"
            liveBand != null -> "$liveBand · Tap"
            else -> "Tap to cycle"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }

        tile.state = when {
            overrideLabel != null -> Tile.STATE_ACTIVE
            active != null && !active.isUnlockAll -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val appContext = applicationContext
        val next = PresetStore.nextCyclePreset(appContext)
        if (next == null) {
            val openApp = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    0,
                    openApp,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(openApp)
            }
            return
        }

        renderTile(overrideLabel = "...", overrideSubtitle = "Applying")
        CoroutineScope(Dispatchers.IO).launch {
            val result = ModemRunner.applyPreset(appContext, next)
            Handler(Looper.getMainLooper()).post {
                if (result.isSuccess) {
                    PresetWidgetProvider.updateAllWidgets(appContext)
                    CycleWidgetProvider.updateAllWidgets(appContext)
                    renderTile()
                    Toast.makeText(appContext, result.getOrNull(), Toast.LENGTH_SHORT).show()
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Failed to switch bands"
                    renderTile()
                    Toast.makeText(appContext, err, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
