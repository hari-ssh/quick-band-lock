package com.example.quickbandlock

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.telephony.SubscriptionManager
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : Activity() {
    private val REQ_PERMS = 101
    private val REQ_IMPORT_FIRST_OPEN = 301
    private val uiScope = CoroutineScope(Dispatchers.Main + Job())

    private lateinit var statusView: TextView
    private lateinit var presetListContainer: LinearLayout
    private lateinit var refetchBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        ensurePermissionsAndLoad()
    }

    override fun onResume() {
        super.onResume()
        renderPresets()
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#11131A"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Quick Band Lock"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        headerRow.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(Button(this).apply {
            text = "Settings"
            textSize = 12f
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            }
        })
        root.addView(headerRow)

        statusView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#B0B8C8"))
            setPadding(0, dp(6), 0, dp(14))
        }
        root.addView(statusView)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(16))
        }

        val newBtn = Button(this).apply {
            text = "+ New Preset"
            setOnClickListener {
                if (!PresetStore.hasSupportedBands(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Wait for supported bands to load first", Toast.LENGTH_SHORT).show()
                    fetchBands()
                } else {
                    startActivity(Intent(this@MainActivity, PresetEditorActivity::class.java))
                }
            }
        }
        btnRow.addView(newBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })

        refetchBtn = Button(this).apply {
            text = "Re-fetch Bands"
            setOnClickListener { fetchBands() }
        }
        btnRow.addView(refetchBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(btnRow)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12))
        }

        val cycleWidgetBtn = Button(this).apply {
            text = "⇄ Cycle Widget"
            setOnClickListener {
                val count = PresetStore.loadCyclePresets(this@MainActivity).size
                if (count == 0) {
                    Toast.makeText(this@MainActivity, "Tap \"Cycle\" on 2+ presets below first to add them to the rotation", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val ok = CycleWidgetProvider.requestPinWidget(this@MainActivity)
                if (!ok) {
                    Toast.makeText(this@MainActivity, "Add manually: long-press home screen → Widgets → Quick Band Cycle", Toast.LENGTH_LONG).show()
                }
            }
        }
        actionRow.addView(cycleWidgetBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })

        val testBandBtn = Button(this).apply {
            text = "Test Band"
            setOnClickListener { testCurrentBand() }
        }
        actionRow.addView(testBandBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(actionRow)

        val header = TextView(this).apply {
            text = "Saved Presets"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(header)

        presetListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(presetListContainer)

        val hint = TextView(this).apply {
            text = "Tip: Tap \"+ Widget\" on any preset, or long-press your home screen → Widgets → Quick Band Lock."
            textSize = 12f
            setTextColor(Color.parseColor("#8A94A8"))
            setPadding(0, dp(18), 0, 0)
        }
        root.addView(hint)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun ensurePermissionsAndLoad() {
        val needed = listOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQ_PERMS)
        } else {
            onPermissionsReady()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        onPermissionsReady()
    }

    private fun onPermissionsReady() {
        PresetStore.ensureDefaultPresets(this, detectDefaultSim())
        if (!PresetStore.hasSupportedBands(this)) {
            fetchBands()
        } else {
            updateStatusFromCache()
        }
        renderPresets()
        maybePromptRestore()
    }

    private fun maybePromptRestore() {
        if (PresetStore.hasPromptedRestore(this) || PresetStore.hasCustomPresets(this)) return
        PresetStore.markRestorePrompted(this)
        AlertDialog.Builder(this)
            .setTitle("Restore from a backup?")
            .setMessage("If you saved a Quick Band Lock backup file before, you can restore your presets and Quick Cycle list now.")
            .setPositiveButton("Restore Backup") { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
                }
                runCatching {
                    startActivityForResult(intent, REQ_IMPORT_FIRST_OPEN)
                }.onFailure {
                    Toast.makeText(this, "Could not open file picker", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Start Fresh", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT_FIRST_OPEN || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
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
            updateStatusFromCache()
            renderPresets()
            Toast.makeText(this, "Restored ${res.getOrNull()} presets", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Restore failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
        }
    }

    @SuppressLint("MissingPermission")
    private fun detectDefaultSim(): Int {
        val subMgr = getSystemService(SubscriptionManager::class.java)
        val list = runCatching { subMgr?.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())
        return list.firstOrNull()?.let { it.simSlotIndex + 1 } ?: 1
    }

    private fun fetchBands() {
        refetchBtn.isEnabled = false
        statusView.text = "Fetching supported bands from modem (root)..."
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                ModemRunner.fetchSupportedBands(this@MainActivity)
            }
            refetchBtn.isEnabled = true
            if (result.isSuccess) {
                updateStatusFromCache()
                renderPresets()
                Toast.makeText(this@MainActivity, "Supported bands saved!", Toast.LENGTH_SHORT).show()
            } else {
                val err = result.exceptionOrNull()?.message ?: "Unknown error"
                statusView.text = "Could not fetch bands: $err"
                Toast.makeText(this@MainActivity, err, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateStatusFromCache() {
        val map = PresetStore.loadSupportedBands(this)
        val backend = PresetStore.loadBackendName(this)?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Modem"
        val counts = PresetStore.ALL_GROUPS
            .mapNotNull { meta -> map[meta.key]?.size?.let { "${meta.title}: $it" } }
            .joinToString(" · ")
        statusView.text = "Ready ($backend) · ${counts.ifEmpty { "No bands loaded yet" }}"
    }

    private fun renderPresets() {
        presetListContainer.removeAllViews()
        val presets = PresetStore.loadPresets(this)
        if (presets.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No presets yet. Tap \"+ New Preset\" to create one."
                setTextColor(Color.parseColor("#8A94A8"))
                setPadding(0, dp(8), 0, dp(8))
            }
            presetListContainer.addView(empty)
            return
        }

        for (preset in presets) {
            val isActive = PresetStore.getActivePreset(this, preset.sim) == preset.id
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor(if (isActive) "#19382A" else "#1B202C"))
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }

            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val nameView = TextView(this).apply {
                text = if (isActive) "${preset.name}  [ACTIVE]" else preset.name
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            }
            titleRow.addView(nameView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val badge = TextView(this).apply {
                text = preset.label
                textSize = 11f
                setTextColor(Color.parseColor("#A7F3D0"))
            }
            titleRow.addView(badge)
            card.addView(titleRow)

            val sub = TextView(this).apply {
                text = preset.summary()
                textSize = 12f
                setTextColor(Color.parseColor("#B0B8C8"))
                setPadding(0, dp(4), 0, dp(8))
            }
            card.addView(sub)

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            actions.addView(Button(this).apply {
                text = "Apply"
                textSize = 12f
                setOnClickListener { applyNow(preset) }
            })

            actions.addView(Button(this).apply {
                text = "+ Widget"
                textSize = 12f
                setOnClickListener {
                    val ok = PresetWidgetProvider.requestPinWidget(this@MainActivity, preset)
                    if (!ok) {
                        Toast.makeText(this@MainActivity, "Add manually: long-press home screen → Widgets → Quick Band Lock", Toast.LENGTH_LONG).show()
                    }
                }
            })

            actions.addView(Button(this).apply {
                text = if (preset.inCycle) "⇄ On" else "Cycle"
                textSize = 11f
                setTextColor(Color.parseColor(if (preset.inCycle) "#34D399" else "#E5E7EB"))
                setOnClickListener {
                    val nowInCycle = PresetStore.toggleInCycle(this@MainActivity, preset.id)
                    CycleWidgetProvider.updateAllWidgets(this@MainActivity)
                    BandCycleTileService.requestTileRefresh(this@MainActivity)
                    renderPresets()
                    val msg = if (nowInCycle) "Added ${preset.name} to Quick Cycle" else "Removed ${preset.name} from Quick Cycle"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            })

            if (!preset.isUnlockAll) {
                actions.addView(Button(this).apply {
                    text = "Edit"
                    textSize = 12f
                    setOnClickListener {
                        startActivity(Intent(this@MainActivity, PresetEditorActivity::class.java).apply {
                            putExtra("preset_id", preset.id)
                        })
                    }
                })
                actions.addView(Button(this).apply {
                    text = "Del"
                    textSize = 12f
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Delete ${preset.name}?")
                            .setPositiveButton("Delete") { _, _ ->
                                PresetStore.deletePreset(this@MainActivity, preset.id)
                                PresetWidgetProvider.updateAllWidgets(this@MainActivity)
                                CycleWidgetProvider.updateAllWidgets(this@MainActivity)
                                BandCycleTileService.requestTileRefresh(this@MainActivity)
                                renderPresets()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                })
            }

            card.addView(actions)
            presetListContainer.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            })
        }
    }

    private fun applyNow(preset: BandPreset) {
        statusView.text = "Applying ${preset.name}..."
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                ModemRunner.applyPreset(this@MainActivity, preset)
            }
            if (result.isSuccess) {
                statusView.text = result.getOrNull()
                PresetWidgetProvider.updateAllWidgets(this@MainActivity)
                CycleWidgetProvider.updateAllWidgets(this@MainActivity)
                BandCycleTileService.requestTileRefresh(this@MainActivity)
                renderPresets()
            } else {
                val err = result.exceptionOrNull()?.message ?: "Failed"
                statusView.text = "Error: $err"
                Toast.makeText(this@MainActivity, err, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun testCurrentBand() {
        statusView.text = "Checking active band from modem..."
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                ModemRunner.readCurrentBandStatus(this@MainActivity)
            }
            if (result.isSuccess) {
                val report = result.getOrThrow()
                statusView.text = report.summary
                PresetWidgetProvider.updateAllWidgets(this@MainActivity)
                CycleWidgetProvider.updateAllWidgets(this@MainActivity)
                BandCycleTileService.requestTileRefresh(this@MainActivity)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Current Active Band")
                    .setMessage(report.details)
                    .setPositiveButton("OK", null)
                    .show()
            } else {
                val err = result.exceptionOrNull()?.message ?: "Could not read current band"
                statusView.text = "Error: $err"
                Toast.makeText(this@MainActivity, err, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
