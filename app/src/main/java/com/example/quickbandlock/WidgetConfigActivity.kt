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

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#11131A"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "Pick Preset for Widget"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(12))
        })

        for (preset in presets) {
            val btn = Button(this).apply {
                text = "${preset.name}\n${preset.summary()}"
                isAllCaps = false
                setOnClickListener {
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
            }
            root.addView(btn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
