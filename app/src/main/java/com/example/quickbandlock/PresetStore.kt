package com.example.quickbandlock

import android.content.Context
import dev.ririxi.bunnylock.core.Bands
import dev.ririxi.bunnylock.modem.Group
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class BandPreset(
    val id: String,
    val name: String,
    val label: String,
    val sim: Int, // 1-based modem SIM slot
    val rats: Set<String>, // subset of {"2G", "3G", "4G", "5G"}
    val bands: Map<String, List<Int>>, // keys: Group.name ("NR", "NR_SA", "NR_NSA", "LTE", "WCDMA", "GSM")
    val isUnlockAll: Boolean = false,
    val inCycle: Boolean = false,
) {
    fun summary(): String {
        if (isUnlockAll) return "SIM $sim · Auto / Unlock all bands"
        val ratStr = listOf("2G", "3G", "4G", "5G").filter { it in rats }.joinToString("+").ifEmpty { "Auto" }
        val bandParts = buildList {
            for (meta in PresetStore.ALL_GROUPS) {
                val list = bands[meta.key].orEmpty()
                if (list.isNotEmpty()) {
                    val joined = list.joinToString(",") { "${meta.prefix}$it" }
                    add(if (meta.shortTag.isNotEmpty()) "${meta.shortTag} $joined" else joined)
                }
            }
        }
        val bandStr = if (bandParts.isEmpty()) "All supported bands" else bandParts.joinToString(" · ")
        return "SIM $sim · $ratStr · $bandStr"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("label", label)
        put("sim", sim)
        put("rats", JSONArray(rats.toList()))
        put("isUnlockAll", isUnlockAll)
        put("inCycle", inCycle)
        val bObj = JSONObject()
        bands.forEach { (k, v) -> bObj.put(k, JSONArray(v)) }
        put("bands", bObj)
    }

    companion object {
        fun fromJson(obj: JSONObject): BandPreset {
            val rats = mutableSetOf<String>()
            obj.optJSONArray("rats")?.let { arr ->
                for (i in 0 until arr.length()) rats.add(arr.getString(i))
            }
            val bands = mutableMapOf<String, List<Int>>()
            obj.optJSONObject("bands")?.let { bObj ->
                val keys = bObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val arr = bObj.optJSONArray(key) ?: continue
                    val list = mutableListOf<Int>()
                    for (i in 0 until arr.length()) list.add(arr.getInt(i))
                    if (list.isNotEmpty()) bands[key] = list.sorted()
                }
            }
            val name = obj.optString("name", "Preset")
            return BandPreset(
                id = obj.optString("id", UUID.randomUUID().toString()),
                name = name,
                label = obj.optString("label", name.take(6)),
                sim = obj.optInt("sim", 1).coerceAtLeast(1),
                rats = rats,
                bands = bands,
                isUnlockAll = obj.optBoolean("isUnlockAll", false),
                inCycle = obj.optBoolean("inCycle", false),
            )
        }

        fun unlockAll(sim: Int = 1): BandPreset = BandPreset(
            id = "unlock_all_sim_$sim",
            name = "Unlock All (SIM $sim)",
            label = "AUTO",
            sim = sim,
            rats = setOf("2G", "3G", "4G", "5G"),
            bands = emptyMap(),
            isUnlockAll = true,
        )
    }
}

data class BandGroupMeta(
    val key: String,
    val rat: String,
    val title: String,
    val prefix: String,
    val shortTag: String = "",
)

object PresetStore {
    val ALL_GROUPS = listOf(
        BandGroupMeta("NR", "5G", "5G NR", "n"),
        BandGroupMeta("NR_SA", "5G", "5G SA", "n", "SA"),
        BandGroupMeta("NR_NSA", "5G", "5G NSA", "n", "NSA"),
        BandGroupMeta("LTE", "4G", "4G LTE", "B"),
        BandGroupMeta("WCDMA", "3G", "3G WCDMA", "B"),
        BandGroupMeta("GSM", "2G", "2G GSM", "G"),
    )

    private const val PREFS = "quick_band_lock_prefs"
    private const val KEY_PRESETS = "presets"
    private const val KEY_SUPPORTED = "supported_bands_v2"
    private const val KEY_BACKEND_NAME = "last_backend"
    private const val KEY_WIDGET_PREFIX = "widget_"
    private const val KEY_ACTIVE_PREFIX = "active_sim_"
    private const val KEY_PENDING_PIN_PRESET = "pending_pin_preset"
    private const val KEY_RESTORE_PROMPTED = "restore_prompted"
    private const val KEY_LAST_LIVE_BAND = "last_live_band"

    fun saveLastLiveBand(context: Context, shortLabel: String?) {
        prefs(context).edit().putString(KEY_LAST_LIVE_BAND, shortLabel).apply()
    }

    fun loadLastLiveBand(context: Context): String? =
        prefs(context).getString(KEY_LAST_LIVE_BAND, null)?.takeIf { it.isNotBlank() }

    fun bandDisplayLabel(meta: BandGroupMeta, band: Int): String {
        val mhz = when (meta.key) {
            "NR", "NR_SA", "NR_NSA" -> Bands.NR_FREQUENCY_NAMES[band]
            "LTE" -> Bands.LTE_FREQUENCY_NAMES[band]
            "WCDMA" -> Bands.WCDMA_FREQUENCY_NAMES[band]
            else -> null
        }
        return if (mhz != null) "${meta.prefix}$band ($mhz MHz)" else "${meta.prefix}$band"
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveSupportedBands(context: Context, groups: Map<Group, List<Int>>, backendName: String?) {
        val obj = JSONObject()
        groups.forEach { (group, list) ->
            if (list.isNotEmpty()) {
                obj.put(group.name, JSONArray(list.distinct().sorted()))
            }
        }
        prefs(context).edit()
            .putString(KEY_SUPPORTED, obj.toString())
            .putString(KEY_BACKEND_NAME, backendName)
            .apply()
    }

    fun hasSupportedBands(context: Context): Boolean =
        loadSupportedBands(context).isNotEmpty()

    fun loadSupportedBands(context: Context): Map<String, List<Int>> {
        val raw = prefs(context).getString(KEY_SUPPORTED, null) ?: return emptyMap()
        val result = linkedMapOf<String, List<Int>>()
        runCatching {
            val obj = JSONObject(raw)
            for (meta in ALL_GROUPS) {
                val arr = obj.optJSONArray(meta.key) ?: continue
                val list = mutableListOf<Int>()
                for (i in 0 until arr.length()) list.add(arr.getInt(i))
                if (list.isNotEmpty()) result[meta.key] = list.sorted()
            }
        }
        return result
    }

    fun loadBackendName(context: Context): String? =
        prefs(context).getString(KEY_BACKEND_NAME, null)

    fun ensureDefaultPresets(context: Context, defaultSim: Int) {
        val current = loadPresets(context)
        if (current.none { it.isUnlockAll }) {
            savePresets(context, current + BandPreset.unlockAll(defaultSim))
        }
    }

    fun loadPresets(context: Context): List<BandPreset> {
        val raw = prefs(context).getString(KEY_PRESETS, null) ?: return emptyList()
        val list = mutableListOf<BandPreset>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(BandPreset.fromJson(arr.getJSONObject(i)))
            }
        }
        return list
    }

    fun savePresets(context: Context, presets: List<BandPreset>) {
        val arr = JSONArray()
        presets.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(KEY_PRESETS, arr.toString()).apply()
    }

    fun upsertPreset(context: Context, preset: BandPreset) {
        val list = loadPresets(context).toMutableList()
        val idx = list.indexOfFirst { it.id == preset.id }
        if (idx >= 0) list[idx] = preset else list.add(0, preset)
        savePresets(context, list)
    }

    fun deletePreset(context: Context, presetId: String) {
        val list = loadPresets(context).filterNot { it.id == presetId }
        savePresets(context, list)
    }

    fun toggleInCycle(context: Context, presetId: String): Boolean {
        val list = loadPresets(context).toMutableList()
        val idx = list.indexOfFirst { it.id == presetId }
        if (idx < 0) return false
        val updated = list[idx].copy(inCycle = !list[idx].inCycle)
        list[idx] = updated
        savePresets(context, list)
        return updated.inCycle
    }

    fun loadCyclePresets(context: Context): List<BandPreset> =
        loadPresets(context).filter { it.inCycle }

    fun nextCyclePreset(context: Context): BandPreset? {
        val cycle = loadCyclePresets(context)
        if (cycle.isEmpty()) return null
        if (cycle.size == 1) return cycle[0]
        val activeIdx = cycle.indexOfFirst { getActivePreset(context, it.sim) == it.id }
        return if (activeIdx < 0) cycle[0] else cycle[(activeIdx + 1) % cycle.size]
    }

    fun findPreset(context: Context, presetId: String?): BandPreset? {
        if (presetId == null) return null
        return loadPresets(context).firstOrNull { it.id == presetId }
    }

    fun bindWidget(context: Context, appWidgetId: Int, presetId: String) {
        prefs(context).edit().putString(KEY_WIDGET_PREFIX + appWidgetId, presetId).apply()
    }

    fun getWidgetPresetId(context: Context, appWidgetId: Int): String? =
        prefs(context).getString(KEY_WIDGET_PREFIX + appWidgetId, null)

    fun unbindWidget(context: Context, appWidgetId: Int) {
        prefs(context).edit().remove(KEY_WIDGET_PREFIX + appWidgetId).apply()
    }

    fun setActivePreset(context: Context, sim: Int, presetId: String) {
        prefs(context).edit().putString(KEY_ACTIVE_PREFIX + sim, presetId).apply()
    }

    fun getActivePreset(context: Context, sim: Int): String? =
        prefs(context).getString(KEY_ACTIVE_PREFIX + sim, null)

    fun setPendingPinPreset(context: Context, presetId: String?) {
        prefs(context).edit().putString(KEY_PENDING_PIN_PRESET, presetId).apply()
    }

    fun consumePendingPinPreset(context: Context): String? {
        val id = prefs(context).getString(KEY_PENDING_PIN_PRESET, null)
        if (id != null) prefs(context).edit().remove(KEY_PENDING_PIN_PRESET).apply()
        return id
    }

    fun hasCustomPresets(context: Context): Boolean =
        loadPresets(context).any { !it.isUnlockAll }

    fun hasPromptedRestore(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RESTORE_PROMPTED, false)

    fun markRestorePrompted(context: Context) {
        prefs(context).edit().putBoolean(KEY_RESTORE_PROMPTED, true).apply()
    }

    fun exportBackupJson(context: Context): String {
        val p = prefs(context)
        val presetsArr = JSONArray()
        loadPresets(context).forEach { presetsArr.put(it.toJson()) }

        val activeObj = JSONObject()
        p.all.forEach { (key, value) ->
            if (key.startsWith(KEY_ACTIVE_PREFIX) && value is String) {
                activeObj.put(key.removePrefix(KEY_ACTIVE_PREFIX), value)
            }
        }

        val root = JSONObject().apply {
            put("version", 1)
            put("exportedAt", System.currentTimeMillis())
            put("presets", presetsArr)
            put("activeBySim", activeObj)
            p.getString(KEY_SUPPORTED, null)?.let { raw ->
                runCatching { put("supportedBands", JSONObject(raw)) }
            }
            p.getString(KEY_BACKEND_NAME, null)?.let { put("backend", it) }
        }
        return root.toString(2)
    }

    fun importBackupJson(context: Context, jsonText: String): Result<Int> = runCatching {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("presets")
            ?: throw IllegalArgumentException("Backup file does not contain presets")

        val restored = mutableListOf<BandPreset>()
        for (i in 0 until arr.length()) {
            restored.add(BandPreset.fromJson(arr.getJSONObject(i)))
        }
        if (restored.isEmpty()) {
            throw IllegalArgumentException("No presets found in backup file")
        }

        savePresets(context, restored)

        val editor = prefs(context).edit()
        root.optJSONObject("activeBySim")?.let { activeObj ->
            val keys = activeObj.keys()
            while (keys.hasNext()) {
                val simKey = keys.next()
                editor.putString(KEY_ACTIVE_PREFIX + simKey, activeObj.optString(simKey))
            }
        }
        root.optJSONObject("supportedBands")?.let {
            editor.putString(KEY_SUPPORTED, it.toString())
        }
        root.optString("backend", "").takeIf { it.isNotBlank() }?.let {
            editor.putString(KEY_BACKEND_NAME, it)
        }
        editor.putBoolean(KEY_RESTORE_PROMPTED, true).apply()

        restored.size
    }
}
