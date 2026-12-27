package com.example.quickbandlock

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class WidgetConfigActivity : Activity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        PresetStore.ensureDefaultPresets(this, 1)
        val presets = PresetStore.loadPresets(this)

        val scroll = UiStyle.darkScroll(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        root.addView(TextView(this).apply {
            text = "Pick Preset for Widget"
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(UiStyle.TEXT_PRIMARY))
            setPadding(0, 0, 0, dp(14))
        })

        for (preset in presets) {
            val btn = UiStyle.styledButton(this, "${preset.name}\n${preset.summary()}") {
                PresetStore.bindWidget(this@WidgetConfigActivity, appWidgetId, preset.id)
                PresetWidgetProvider.updateWidget(
                    this@WidgetConfigActivity,
                    AppWidgetManager.getInstance(this@WidgetConfigActivity),
                    appWidgetId,
                )
                val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                setResult(RESULT_OK, result)
                finish()
            }
            root.addView(btn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })
        }

        scroll.addView(root)
        setContentView(scroll)
        UiStyle.applyEdgeToEdge(this, scroll, root)
    }

    private fun dp(value: Int): Int = UiStyle.dp(this, value)
}
