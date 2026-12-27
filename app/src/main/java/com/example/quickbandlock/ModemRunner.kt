package com.example.quickbandlock

import android.content.Context
import dev.ririxi.bunnylock.data.RootClient
import dev.ririxi.bunnylock.modem.Access
import dev.ririxi.bunnylock.modem.Group
import dev.ririxi.bunnylock.modem.Masks
import dev.ririxi.bunnylock.data.Rat
import dev.ririxi.bunnylock.modem.ModemController
import dev.ririxi.bunnylock.modem.NetMode
import dev.ririxi.bunnylock.modem.NrMode
import dev.ririxi.bunnylock.modem.RootState
import dev.ririxi.bunnylock.modem.StartedHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

data class CurrentBandReport(
    val shortLabel: String,
    val summary: String,
    val details: String,
)

object ModemRunner {
    private const val IDLE_SHUTDOWN_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var controller: ModemController? = null
    private var idleJob: Job? = null

    private fun getOrCreateController(context: Context): ModemController {
        val appContext = context.applicationContext
        return controller ?: ModemController(
            context = appContext,
            scope = scope,
            starter = { showStep ->
                showStep("Starting root helper...")
                val client = RootClient(appContext)
                StartedHelper(client, client.start(), Access.ROOT)
            },
        ).also { controller = it }
    }

    private fun scheduleIdleShutdown() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(IDLE_SHUTDOWN_MS)
            mutex.withLock {
                controller?.close()
            }
        }
    }

    private suspend fun ensureConnected(context: Context, sim: Int? = null): ModemController {
        val ctrl = getOrCreateController(context)
        if (ctrl.state.value.root != RootState.Granted || !ctrl.helperRunning) {
            ctrl.connect()
            val settled = withTimeout(60_000L) {
                ctrl.state.first { it.root is RootState.Granted || it.root is RootState.Denied }
            }
            if (settled.root is RootState.Denied) {
                throw IllegalStateException((settled.root as RootState.Denied).reason)
            }
        }
        // Wait until first refresh finishes populating groups
        withTimeout(30_000L) {
            ctrl.state.first { !it.refreshing && it.groups.isNotEmpty() }
        }
        if (sim != null && ctrl.state.value.sim != sim) {
            ctrl.setSim(sim)
            delay(300)
            ctrl.refreshNow()
        }
        return ctrl
    }

    private fun groupToRat(group: Group): String? = when (group) {
        Group.GSM -> "2G"
        Group.WCDMA -> "3G"
        Group.LTE -> "4G"
        Group.NR, Group.NR_SA, Group.NR_NSA -> "5G"
        else -> null
    }

    private fun buildBandReport(context: Context, ctrl: ModemController): CurrentBandReport {
        val st = ctrl.state.value
        val serving = st.cells.filter { it.registered }
        val nrExtras = st.cells.filter { !it.registered && it.rat == Rat.NR && it.band != null && it.source == "modem" }
        val activeCells = (serving + nrExtras).distinctBy { "${it.rat}:${it.band}" }

        val shortParts = activeCells.mapNotNull { it.bandLabel.takeIf { l -> l.isNotBlank() && l != "?" } }.distinct()
        val shortLabel = if (shortParts.isNotEmpty()) shortParts.joinToString("+") else "No sig"

        val servingSummary = activeCells.joinToString(" + ") { cell ->
            val mhz = cell.frequencyName?.let { "$it MHz" }
            val sig = cell.rsrp?.let { "$it dBm" }
            val extra = listOfNotNull(mhz, sig).joinToString(", ")
            val ratName = when (cell.rat) {
                Rat.NR -> "5G"
                Rat.LTE -> "4G"
                Rat.WCDMA -> "3G"
                Rat.GSM -> "2G"
            }
            if (extra.isNotEmpty()) "$ratName ${cell.bandLabel} ($extra)" else "$ratName ${cell.bandLabel}"
        }.ifEmpty { "No active band detected" }

        val details = buildString {
            appendLine("SIM ${st.sim} · Active: $servingSummary")
            st.nrMode?.let { appendLine("5G Mode: ${it.name}") }
            appendLine()
            appendLine("Band masks reported by modem:")
            for (g in st.groups) {
                val allowed = g.current?.sorted()
                val label = when {
                    allowed == null -> "Unlocked (all ${g.supported.size} bands)"
                    g.locked -> "Locked to: ${allowed.joinToString(", ") { g.group.bandLabel(it) }}"
                    else -> "All ${g.supported.size} bands allowed"
                }
                appendLine("• ${g.group.label}: $label")
            }
        }.trim()

        PresetStore.saveLastLiveBand(context, shortLabel)
        return CurrentBandReport(
            shortLabel = shortLabel,
            summary = "Current: $servingSummary",
            details = details,
        )
    }

    suspend fun readCurrentBandStatus(context: Context, sim: Int? = null): Result<CurrentBandReport> =
        mutex.withLock {
            runCatching {
                val ctrl = ensureConnected(context, sim = sim)
                ctrl.refreshNow()
                val report = buildBandReport(context, ctrl)
                scheduleIdleShutdown()
                report
            }.onFailure {
                scheduleIdleShutdown()
            }
        }

    suspend fun fetchSupportedBands(context: Context): Result<Map<String, List<Int>>> =
        mutex.withLock {
            runCatching {
                val ctrl = ensureConnected(context)
                val map = linkedMapOf<Group, List<Int>>()
                for (groupState in ctrl.state.value.groups) {
                    if (groupToRat(groupState.group) != null && groupState.supported.isNotEmpty()) {
                        map[groupState.group] = groupState.supported.distinct().sorted()
                    }
                }
                val backendName = ctrl.state.value.backend?.name
                PresetStore.saveSupportedBands(context, map, backendName)
                PresetStore.ensureDefaultPresets(context, ctrl.state.value.sim)
                buildBandReport(context, ctrl)
                scheduleIdleShutdown()
                PresetStore.loadSupportedBands(context)
            }.onFailure {
                scheduleIdleShutdown()
            }
        }

    suspend fun applyPreset(context: Context, preset: BandPreset): Result<String> =
        mutex.withLock {
            runCatching {
                val ctrl = ensureConnected(context, sim = preset.sim)

                // Always clear previous band locks first so stale bands never remain active.
                // Safe settling delays prevent hammering the modem firmware (QMI / RIL).
                ctrl.unlockEverything(exclusive = false)
                runCatching { ctrl.setNrMode(NrMode.BOTH) }
                delay(800L)

                if (preset.isUnlockAll) {
                    ctrl.setNetMode(NetMode.AUTO)
                    delay(500L)
                    ctrl.refreshNow()
                    val report = buildBandReport(context, ctrl)
                    PresetStore.setActivePreset(context, preset.sim, preset.id)
                    scheduleIdleShutdown()
                    return@runCatching "All bands unlocked · ${report.shortLabel}"
                }

                // 1. Apply RAT mode from checkboxes (prefer exact NetMode constants for reliability)
                val modeNote: String? = when (preset.rats) {
                    setOf("5G") -> ctrl.setNetMode(NetMode.NR_ONLY)
                    setOf("4G") -> ctrl.setNetMode(NetMode.LTE_ONLY)
                    setOf("4G", "5G") -> ctrl.setNetMode(NetMode.NR_LTE)
                    setOf("3G") -> ctrl.setNetMode(NetMode.WCDMA_ONLY)
                    setOf("2G") -> ctrl.setNetMode(NetMode.GSM_ONLY)
                    else -> {
                        var mask = 0L
                        if ("2G" in preset.rats) mask = mask or Masks.G2
                        if ("3G" in preset.rats) mask = mask or Masks.G3
                        if ("4G" in preset.rats) mask = mask or Masks.G4
                        if ("5G" in preset.rats) mask = mask or Masks.G5
                        if (mask == 0L) {
                            throw IllegalArgumentException("Select at least one network type (2G, 3G, 4G, or 5G)")
                        }
                        ctrl.setNetworkMask(mask)
                    }
                }
                delay(500L)

                // If user checked ONLY 5G and narrowed only SA or only NSA, hint the modem's NR mode too
                if (preset.rats == setOf("5G")) {
                    val hasSaBands = !preset.bands["NR_SA"].isNullOrEmpty()
                    val hasNsaBands = !preset.bands["NR_NSA"].isNullOrEmpty()
                    when {
                        hasSaBands && !hasNsaBands -> {
                            runCatching { ctrl.setNrMode(NrMode.SA) }
                            delay(300L)
                        }
                        hasNsaBands && !hasSaBands -> {
                            runCatching { ctrl.setNrMode(NrMode.NSA) }
                            delay(300L)
                        }
                    }
                }

                // 2. Apply band locks dynamically for every group reported by the modem
                //    (handles both unified NR and split NR_SA / NR_NSA groups)
                val lockTogether = mutableMapOf<Group, Collection<Int>>()
                val keepOn = mutableListOf<Group>()

                for (state in ctrl.state.value.groups) {
                    val ratLabel = groupToRat(state.group) ?: continue
                    if (ratLabel !in preset.rats) continue
                    keepOn.add(state.group)

                    val selected = preset.bands[state.group.name].orEmpty().distinct().sorted()
                    if (selected.isNotEmpty() && !selected.containsAll(state.supported)) {
                        lockTogether[state.group] = selected
                    }
                }

                // Lock narrowed groups together when supported by the backend, else one by one
                if (lockTogether.isNotEmpty()) {
                    if (ctrl.locksBandsTogether && lockTogether.size > 1) {
                        ctrl.lockBands(lockTogether, exclusive = false, keepOn = keepOn)
                    } else {
                        for ((group, bands) in lockTogether) {
                            ctrl.lockBands(group, bands, exclusive = false, keepOn = keepOn)
                        }
                    }
                }

                delay(400L)
                ctrl.refreshNow()
                val report = buildBandReport(context, ctrl)
                PresetStore.setActivePreset(context, preset.sim, preset.id)
                scheduleIdleShutdown()
                val baseMsg = "Applied: ${preset.name} (${report.shortLabel})"
                if (!modeNote.isNullOrBlank()) "$baseMsg — $modeNote" else baseMsg
            }.onFailure {
                scheduleIdleShutdown()
            }
        }
}
