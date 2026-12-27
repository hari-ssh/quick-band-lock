package com.example.quickbandlock

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    companion object {
        private const val REQ_EXPORT_BACKUP = 201
        private const val REQ_IMPORT_BACKUP = 202
    }

    private lateinit var summaryView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshSummary()
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#11131A"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }

        root.addView(TextView(this).apply {
            text = "Settings"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        })

        summaryView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#B0B8C8"))
            setPadding(0, 0, 0, dp(16))
        }
        root.addView(summaryView)

        val backupCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1B202C"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        backupCard.addView(TextView(this).apply {
            text = "Backup & Restore"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        backupCard.addView(TextView(this).apply {
            text = "Your presets are kept automatically when updating the app. Export a backup file to restore after reinstalling or switching phones."
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, dp(6), 0, dp(12))
        })

        backupCard.addView(Button(this).apply {
            text = "Backup Config (Export JSON)"
            setOnClickListener { startExportBackup() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        backupCard.addView(Button(this).apply {
            text = "Restore Config (Import JSON)"
            setOnClickListener { startImportBackup() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        root.addView(backupCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        val qsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1B202C"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        qsCard.addView(TextView(this).apply {
            text = "Notification Bar Quick Tile"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        qsCard.addView(TextView(this).apply {
            text = "Swipe down twice on your phone, tap the Edit (pencil) button, and drag \"Band Lock\" into your active Quick Settings tiles.\n\n• Tap the tile to cycle through presets marked with \"Cycle\".\n• Press and hold the tile to open this app."
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, dp(6), 0, 0)
        })

        root.addView(qsCard)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun refreshSummary() {
        val presets = PresetStore.loadPresets(this)
        val cycleCount = presets.count { it.inCycle }
        val bandTotal = PresetStore.loadSupportedBands(this).values.sumOf { it.size }
        summaryView.text = "${presets.size} presets saved · $cycleCount in Quick Cycle · $bandTotal supported bands cached"
    }

    private fun startExportBackup() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "quick-band-lock-backup.json")
        }
        runCatching {
            startActivityForResult(intent, REQ_EXPORT_BACKUP)
        }.onFailure {
            Toast.makeText(this, "Could not open file picker", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startImportBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        runCatching {
            startActivityForResult(intent, REQ_IMPORT_BACKUP)
        }.onFailure {
            Toast.makeText(this, "Could not open file picker", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return

        when (requestCode) {
            REQ_EXPORT_BACKUP -> {
                val ok = runCatching {
                    val json = PresetStore.exportBackupJson(this)
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Cannot write file")
                }
                if (ok.isSuccess) {
                    Toast.makeText(this, "Backup saved successfully", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Backup failed: ${ok.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                }
            }

            REQ_IMPORT_BACKUP -> {
                val res = runCatching {
                    val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("Cannot read file")
                    PresetStore.importBackupJson(this, text).getOrThrow()
                }
                if (res.isSuccess) {
                    PresetWidgetProvider.updateAllWidgets(this)
                    CycleWidgetProvider.updateAllWidgets(this)
                    BandCycleTileService.requestTileRefresh(this)
                    refreshSummary()
                    Toast.makeText(this, "Restored ${res.getOrNull()} presets", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Restore failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
