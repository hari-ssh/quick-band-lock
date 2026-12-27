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

class PresetWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_APPLY_PRESET = "com.example.quickbandlock.ACTION_APPLY_PRESET"
        private const val EXTRA_WIDGET_ID = "extra_widget_id"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PresetWidgetProvider::class.java))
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
            var presetId = PresetStore.getWidgetPresetId(context, appWidgetId)
            if (presetId == null) {
                presetId = PresetStore.consumePendingPinPreset(context)
                if (presetId != null) {
                    PresetStore.bindWidget(context, appWidgetId, presetId)
                }
            }
            val preset = PresetStore.findPreset(context, presetId)
            val isActive = preset != null && PresetStore.getActivePreset(context, preset.sim) == preset.id

            val views = RemoteViews(context.packageName, R.layout.widget_preset)
            val label = overrideLabel ?: preset?.label ?: "SETUP"
            val liveBand = PresetStore.loadLastLiveBand(context)
            val sub = overrideSub ?: when {
                preset == null -> "tap"
                isActive && liveBand != null -> "$liveBand · ON"
                isActive -> "ON"
                preset.isUnlockAll -> "ALL"
                else -> "S${preset.sim}"
            }

            views.setTextViewText(R.id.widget_label, label)
            views.setTextViewText(R.id.widget_sub, sub)

            val bgRes = when {
                isError -> R.drawable.widget_bg_error
                isActive -> R.drawable.widget_bg_active
                else -> R.drawable.widget_bg_idle
            }
            views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)

            val clickIntent = if (preset == null) {
                Intent(context, WidgetConfigActivity::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            } else {
                Intent(context, PresetWidgetProvider::class.java).apply {
                    action = ACTION_APPLY_PRESET
                    putExtra(EXTRA_WIDGET_ID, appWidgetId)
                }
            }

            val pendingIntent = if (preset == null) {
                PendingIntent.getActivity(
                    context,
                    appWidgetId,
                    clickIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getBroadcast(
                    context,
                    appWidgetId,
                    clickIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }

            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            views.setOnClickPendingIntent(R.id.widget_label, pendingIntent)
            views.setOnClickPendingIntent(R.id.widget_sub, pendingIntent)

            manager.updateAppWidget(appWidgetId, views)
        }

        fun requestPinWidget(context: Context, preset: BandPreset): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported) return false
            PresetStore.setPendingPinPreset(context, preset.id)
            val provider = ComponentName(context, PresetWidgetProvider::class.java)
            return manager.requestPinAppWidget(provider, null, null)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateWidget(context, appWidgetManager, id)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            PresetStore.unbindWidget(context, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_APPLY_PRESET) return

        val appWidgetId = intent.getIntExtra(EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return

        val preset = PresetStore.findPreset(context, PresetStore.getWidgetPresetId(context, appWidgetId))
        if (preset == null) {
            updateWidget(context, AppWidgetManager.getInstance(context), appWidgetId)
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        updateWidget(appContext, manager, appWidgetId, overrideLabel = "...", overrideSub = "")

        CoroutineScope(Dispatchers.IO).launch {
            val result = ModemRunner.applyPreset(appContext, preset)
            Handler(Looper.getMainLooper()).post {
                if (result.isSuccess) {
                    updateAllWidgets(appContext)
                    CycleWidgetProvider.updateAllWidgets(appContext)
                    BandCycleTileService.requestTileRefresh(appContext)
                    Toast.makeText(appContext, result.getOrNull(), Toast.LENGTH_SHORT).show()
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Error"
                    val shortErr = if (err.contains("root", true) || err.contains("su", true)) "NO ROOT" else "ERR"
                    updateWidget(appContext, manager, appWidgetId, overrideLabel = shortErr, overrideSub = "tap", isError = true)
                    Toast.makeText(appContext, err, Toast.LENGTH_LONG).show()
                }
                pendingResult.finish()
            }
        }
    }
}
