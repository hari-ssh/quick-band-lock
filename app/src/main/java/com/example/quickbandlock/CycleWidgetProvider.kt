package com.example.quickbandlock

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class CycleWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_CYCLE_PRESET = "com.example.quickbandlock.ACTION_CYCLE_PRESET"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, CycleWidgetProvider::class.java))
            for (id in ids) {
                updateWidget(context, manager, id)
            }
        }

        fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            overrideLabel: String? = null,
            overrideSub: String? = null,
            isError: Boolean = false,
        ) {
            val cycle = PresetStore.loadCyclePresets(context)
            val activeIdx = cycle.indexOfFirst { PresetStore.getActivePreset(context, it.sim) == it.id }
            val active = cycle.getOrNull(activeIdx)
            val displayPreset = active ?: cycle.firstOrNull()

            val views = RemoteViews(context.packageName, R.layout.widget_preset)
            val label = overrideLabel ?: displayPreset?.label ?: "CYCLE"
            val liveBand = PresetStore.loadLastLiveBand(context)
            val sub = overrideSub ?: when {
                cycle.isEmpty() -> "setup"
                active != null && liveBand != null -> "$liveBand · ${activeIdx + 1}/${cycle.size}"
                active != null -> "⇄ ${activeIdx + 1}/${cycle.size}"
                liveBand != null -> "$liveBand · tap"
                else -> "⇄ tap"
            }

            views.setTextViewText(R.id.widget_label, label)
            views.setTextViewText(R.id.widget_sub, sub)

            val bgRes = when {
                isError -> R.drawable.widget_bg_error
                active != null -> R.drawable.widget_bg_active
                else -> R.drawable.widget_bg_idle
            }
            views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)

            val pendingIntent = if (cycle.isEmpty()) {
                val openApp = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                PendingIntent.getActivity(
                    context,
                    appWidgetId + 10_000,
                    openApp,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                val cycleIntent = Intent(context, CycleWidgetProvider::class.java).apply {
                    action = ACTION_CYCLE_PRESET
                }
                PendingIntent.getBroadcast(
                    context,
                    appWidgetId + 10_000,
                    cycleIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }

            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            views.setOnClickPendingIntent(R.id.widget_label, pendingIntent)
            views.setOnClickPendingIntent(R.id.widget_sub, pendingIntent)

            manager.updateAppWidget(appWidgetId, views)
        }

        fun requestPinWidget(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported) return false
            val provider = ComponentName(context, CycleWidgetProvider::class.java)
            return manager.requestPinAppWidget(provider, null, null)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateWidget(context, appWidgetManager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_CYCLE_PRESET) return

        val appContext = context.applicationContext
        val next = PresetStore.nextCyclePreset(appContext)
        val manager = AppWidgetManager.getInstance(appContext)
        val ids = manager.getAppWidgetIds(ComponentName(appContext, CycleWidgetProvider::class.java))

        if (next == null) {
            updateAllWidgets(appContext)
            Toast.makeText(appContext, "Mark presets for Quick Cycle in the app first", Toast.LENGTH_SHORT).show()
            return
        }

        val pendingResult = goAsync()
        for (id in ids) {
            updateWidget(appContext, manager, id, overrideLabel = "...", overrideSub = "")
        }

        CoroutineScope(Dispatchers.IO).launch {
            val result = ModemRunner.applyPreset(appContext, next)
            Handler(Looper.getMainLooper()).post {
                if (result.isSuccess) {
                    PresetWidgetProvider.updateAllWidgets(appContext)
                    updateAllWidgets(appContext)
                    BandCycleTileService.requestTileRefresh(appContext)
                    Toast.makeText(appContext, result.getOrNull(), Toast.LENGTH_SHORT).show()
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Error"
                    val shortErr = if (err.contains("root", true) || err.contains("su", true)) "NO ROOT" else "ERR"
                    for (id in ids) {
                        updateWidget(appContext, manager, id, overrideLabel = shortErr, overrideSub = "tap", isError = true)
                    }
                    Toast.makeText(appContext, err, Toast.LENGTH_LONG).show()
                }
                pendingResult.finish()
            }
        }
    }
}
