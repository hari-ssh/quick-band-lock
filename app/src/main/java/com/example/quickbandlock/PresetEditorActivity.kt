package com.example.quickbandlock

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.telephony.SubscriptionManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.UUID

class PresetEditorActivity : Activity() {
    private var editingId: String? = null
    private var selectedSim: Int = 1

    private lateinit var nameInput: EditText
    private lateinit var labelInput: EditText
    private lateinit var ratBoxes: Map<String, CheckBox>
    private lateinit var bandsContainer: LinearLayout
    private lateinit var cycleBox: CheckBox

    private val supportedBands by lazy { PresetStore.loadSupportedBands(this) }
    private val selectedBands = mutableMapOf<String, MutableSet<Int>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val existing = PresetStore.findPreset(this, intent.getStringExtra("preset_id"))
        editingId = existing?.id
        existing?.bands?.forEach { (k, v) -> selectedBands[k] = v.toMutableSet() }

        buildUi(existing)
    }

    @SuppressLint("MissingPermission")
    private fun installedSims(): List<Pair<Int, String>> {
        val subMgr = getSystemService(SubscriptionManager::class.java)
        val active = runCatching { subMgr?.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())
        return active.sortedBy { it.simSlotIndex }.map {
            val slot1 = it.simSlotIndex + 1
            val carrier = it.displayName?.toString()?.takeIf { n -> n.isNotBlank() } ?: "SIM $slot1"
            slot1 to "SIM $slot1 ($carrier)"
        }
    }

    private fun buildUi(existing: BandPreset?) {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#11131A"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }

        root.addView(TextView(this).apply {
            text = if (existing == null) "New Preset" else "Edit Preset"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(12))
        })

        nameInput = EditText(this).apply {
            hint = "Preset Name (e.g. Jio n78 Only)"
            setText(existing?.name ?: "")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#8A94A8"))
        }
        root.addView(nameInput)

        labelInput = EditText(this).apply {
            hint = "Short Widget Label (e.g. n78)"
            setText(existing?.label ?: "")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#8A94A8"))
        }
        root.addView(labelInput)

        // SIM section: auto-skip when only 1 SIM is inserted!
        val sims = installedSims()
        selectedSim = existing?.sim ?: sims.firstOrNull()?.first ?: 1

        if (sims.size <= 1) {
            val singleLabel = sims.firstOrNull()?.second ?: "SIM 1"
            root.addView(TextView(this).apply {
                text = "SIM: $singleLabel (single SIM detected — auto-selected)"
                textSize = 13f
                setTextColor(Color.parseColor("#9CA3AF"))
                setPadding(0, dp(12), 0, dp(4))
            })
        } else {
            root.addView(sectionTitle("SIM Slot"))
            val simGroup = RadioGroup(this).apply {
                orientation = RadioGroup.HORIZONTAL
            }
            for ((slot, label) in sims) {
                val rb = RadioButton(this).apply {
                    id = View.generateViewId()
                    text = label
                    setTextColor(Color.WHITE)
                    isChecked = slot == selectedSim
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedSim = slot
                    }
                }
                simGroup.addView(rb)
            }
            root.addView(simGroup)
        }

        // RAT Lock checkboxes: 2G / 3G / 4G / 5G (multi-select!)
        root.addView(sectionTitle("RAT Lock (select one or more)"))
        val ratRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val initialRats = existing?.rats ?: setOf("4G", "5G")
        val map = linkedMapOf<String, CheckBox>()
        for (rat in listOf("2G", "3G", "4G", "5G")) {
            val cb = CheckBox(this).apply {
                text = rat
                setTextColor(Color.WHITE)
                isChecked = rat in initialRats
                setOnCheckedChangeListener { _, _ -> rebuildBandSection() }
            }
            map[rat] = cb
            ratRow.addView(cb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        ratBoxes = map
        root.addView(ratRow)

        // Dynamic Band Lock section (filtered by selected RATs + phone's supported bands)
        root.addView(sectionTitle("Band Lock (supported bands only)"))
        root.addView(TextView(this).apply {
            text = "Leave all unchecked in a group to allow all supported bands for that RAT."
            textSize = 12f
            setTextColor(Color.parseColor("#8A94A8"))
            setPadding(0, 0, 0, dp(8))
        })

        bandsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(bandsContainer)

        cycleBox = CheckBox(this).apply {
            text = "Include in Quick Cycle widget"
            setTextColor(Color.WHITE)
            isChecked = existing?.inCycle ?: false
            setPadding(0, dp(10), 0, dp(4))
        }
        root.addView(cycleBox)

        val saveBtn = Button(this).apply {
            text = "Save Preset"
            setOnClickListener { savePreset(pinAfter = false) }
        }
        val saveAndPinBtn = Button(this).apply {
            text = "Save & Add to Home Screen"
            setOnClickListener { savePreset(pinAfter = true) }
        }
        root.addView(saveBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })

        root.addView(saveAndPinBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        scroll.addView(root)
        setContentView(scroll)

        rebuildBandSection()
    }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.WHITE)
        setPadding(0, dp(16), 0, dp(6))
    }

    private fun rebuildBandSection() {
        bandsContainer.removeAllViews()

        var shownAny = false
        for (meta in PresetStore.ALL_GROUPS) {
            if (ratBoxes[meta.rat]?.isChecked != true) continue
            val bands = supportedBands[meta.key].orEmpty()
            // Skip NR sub-variants that aren't reported by this phone's modem
            if (meta.rat == "5G" && bands.isEmpty() && PresetStore.ALL_GROUPS.any {
                    it.rat == "5G" && supportedBands[it.key].orEmpty().isNotEmpty()
                }
            ) {
                continue
            }
            shownAny = true

            val groupCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#1B202C"))
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }

            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            headerRow.addView(TextView(this).apply {
                text = "${meta.title} — ${bands.size} supported"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val clearBtn = Button(this).apply {
                text = "Clear"
                textSize = 11f
                setOnClickListener {
                    selectedBands[meta.key]?.clear()
                    rebuildBandSection()
                }
            }
            headerRow.addView(clearBtn)
            groupCard.addView(headerRow)

            if (bands.isEmpty()) {
                groupCard.addView(TextView(this).apply {
                    text = "No supported bands reported by your phone for ${meta.title}."
                    textSize = 12f
                    setTextColor(Color.parseColor("#8A94A8"))
                })
            } else {
                val chosen = selectedBands.getOrPut(meta.key) { mutableSetOf() }
                // Render checkboxes in clean 2-column rows with MHz labels
                val chunked = bands.chunked(2)
                for (rowBands in chunked) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    for (band in rowBands) {
                        val cb = CheckBox(this).apply {
                            text = PresetStore.bandDisplayLabel(meta, band)
                            setTextColor(Color.WHITE)
                            textSize = 13f
                            isChecked = band in chosen
                            setOnCheckedChangeListener { _, checked ->
                                if (checked) chosen.add(band) else chosen.remove(band)
                            }
                        }
                        row.addView(cb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                    repeat(2 - rowBands.size) {
                        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    }
                    groupCard.addView(row)
                }
            }

            bandsContainer.addView(groupCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })
        }

        if (!shownAny) {
            bandsContainer.addView(TextView(this).apply {
                text = "Select at least one network type (2G, 3G, 4G, or 5G) above to see supported bands."
                setTextColor(Color.parseColor("#F59E0B"))
                textSize = 13f
            })
        }
    }

    private fun savePreset(pinAfter: Boolean) {
        val rats = ratBoxes.filterValues { it.isChecked }.keys
        if (rats.isEmpty()) {
            Toast.makeText(this, "Select at least one network type (2G, 3G, 4G, or 5G)", Toast.LENGTH_SHORT).show()
            return
        }

        val name = nameInput.text.toString().trim().ifEmpty {
            rats.joinToString("+") + " Lock"
        }
        val label = labelInput.text.toString().trim().ifEmpty {
            name.take(6).uppercase()
        }

        val filteredBands = mutableMapOf<String, List<Int>>()
        for (meta in PresetStore.ALL_GROUPS) {
            if (meta.rat !in rats) continue
            val chosen = selectedBands[meta.key].orEmpty().sorted()
            if (chosen.isNotEmpty()) filteredBands[meta.key] = chosen
        }

        val preset = BandPreset(
            id = editingId ?: UUID.randomUUID().toString(),
            name = name,
            label = label,
            sim = selectedSim,
            rats = rats.toSet(),
            bands = filteredBands,
            isUnlockAll = false,
            inCycle = cycleBox.isChecked,
        )

        PresetStore.upsertPreset(this, preset)
        PresetWidgetProvider.updateAllWidgets(this)
        CycleWidgetProvider.updateAllWidgets(this)
        BandCycleTileService.requestTileRefresh(this)
        Toast.makeText(this, "Saved: ${preset.name}", Toast.LENGTH_SHORT).show()

        if (pinAfter) {
            val ok = PresetWidgetProvider.requestPinWidget(this, preset)
            if (!ok) {
                Toast.makeText(this, "Add manually: long-press home screen → Widgets → Quick Band Lock", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
