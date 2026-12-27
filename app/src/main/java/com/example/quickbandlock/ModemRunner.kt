package com.example.quickbandlock

import android.content.Context
import dev.ririxi.bunnylock.data.RootClient
import dev.ririxi.bunnylock.modem.Access
import dev.ririxi.bunnylock.modem.Group
import dev.ririxi.bunnylock.modem.Masks
import dev.ririxi.bunnylock.modem.ModemController
import dev.ririxi.bunnylock.modem.NetMode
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

                if (preset.isUnlockAll) {
                    ctrl.unlockEverything(exclusive = false)
                    ctrl.setNetMode(NetMode.AUTO)
                    ctrl.refreshNow()
                    PresetStore.setActivePreset(context, preset.sim, preset.id)
                    scheduleIdleShutdown()
                    return@runCatching "All bands unlocked"
                }

                // 1. Apply RAT mask from checkboxes (2G/3G/4G/5G)
                var mask = 0L
                if ("2G" in preset.rats) mask = mask or Masks.G2
                if ("3G" in preset.rats) mask = mask or Masks.G3
                if ("4G" in preset.rats) mask = mask or Masks.G4
                if ("5G" in preset.rats) mask = mask or Masks.G5
                if (mask == 0L) {
                    throw IllegalArgumentException("Select at least one network type (2G, 3G, 4G, or 5G)")
                }
                ctrl.setNetworkMask(mask)

                // 2. Apply band locks dynamically for every group reported by the modem
                //    (handles both unified NR and split NR_SA / NR_NSA groups)
                val lockTogether = mutableMapOf<Group, Collection<Int>>()
                val groupsToUnlock = mutableListOf<Group>()
                val keepOn = mutableListOf<Group>()

                for (state in ctrl.state.value.groups) {
                    val ratLabel = groupToRat(state.group) ?: continue
                    if (ratLabel !in preset.rats) continue
                    keepOn.add(state.group)

                    val selected = preset.bands[state.group.name].orEmpty().distinct().sorted()
                    if (selected.isNotEmpty() && !selected.containsAll(state.supported)) {
                        lockTogether[state.group] = selected
                    } else {
                        groupsToUnlock.add(state.group)
                    }
                }

                // Unlock enabled groups where the user wants all supported bands
                for (group in groupsToUnlock) {
                    ctrl.unlockBands(group, exclusive = false)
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

                ctrl.refreshNow()
                PresetStore.setActivePreset(context, preset.sim, preset.id)
                scheduleIdleShutdown()
                "Applied: ${preset.name}"
            }.onFailure {
                scheduleIdleShutdown()
            }
        }
}
