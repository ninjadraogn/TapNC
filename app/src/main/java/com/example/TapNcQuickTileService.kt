package com.example

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.automation.RoutineExecutor
import com.example.automation.RoutineShortcutManager
import com.example.automation.TagRuntimePrefs
import com.example.data.ExecutionStatus
import com.example.data.LocalTapFlowRepository
import com.example.data.RoutineDocument
import com.example.data.TapFlowDataStore
import com.example.data.TapFlowRepository
import com.example.data.TriggerSource
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.example.firebase.FirebaseAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android Quick Settings Tile that runs the user's pinned TapNC routine directly from the
 * notification shade without needing a physical NFC sticker nearby.
 *
 * Uses only the standard system-bound [android.Manifest.permission.BIND_QUICK_SETTINGS_TILE]
 * and loads routines exclusively from the user's own saved store.
 */
class TapNcQuickTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isRunning = AtomicBoolean(false)

    override fun onStartListening() {
        super.onStartListening()
        refreshTileVisuals(running = isRunning.get())
    }

    override fun onClick() {
        super.onClick()
        val appCtx = applicationContext
        val prefs = TagRuntimePrefs(appCtx)
        val routineId = prefs.getQuickTileRoutineId()

        if (!RoutineShortcutManager.isValidRoutineId(routineId)) {
            showToast(appCtx, "Open TapNC and tap the Quick Tile icon on any scene to pin it.")
            refreshTileVisuals(running = false)
            return
        }

        if (!isRunning.compareAndSet(false, true)) {
            return
        }

        refreshTileVisuals(running = true)

        serviceScope.launch {
            try {
                val (repository, routine) = loadSavedRoutine(appCtx, routineId!!)
                if (routine == null) {
                    showToast(appCtx, "TapNC • Pinned routine was removed. Pick a new one in TapNC.")
                    return@launch
                }

                val actions = routine.parsedActions()
                if (actions.isEmpty()) {
                    showToast(appCtx, "TapNC • '${routine.name}' has no actions")
                    return@launch
                }

                DebugLogStore.i(
                    LogCategory.EXECUTOR,
                    "Running Quick Settings Tile routine '${routine.name}' (${actions.size} steps)"
                )

                val executor = RoutineExecutor(appCtx)
                val report = executor.executeRoutine(
                    routineName = routine.name,
                    actions = actions,
                    routineId = routine.id,
                    tagUid = null,
                    showRetryToasts = true
                )

                repository.recordRoutineTriggered(routine.id)
                repository.addExecutionLog(
                    routineName = report.routineName,
                    routineId = report.routineId,
                    tagUid = null,
                    triggerSource = TriggerSource.QUICK_TILE,
                    status = report.status,
                    stepSummary = report.summary,
                    errorDetail = report.errorDetail
                )

                val msg = when (report.status) {
                    ExecutionStatus.SUCCESS -> "TapNC • ${routine.name} ✓"
                    ExecutionStatus.PARTIAL -> "TapNC • ${routine.name} (partial)"
                    ExecutionStatus.FAILED -> {
                        val err = report.steps.firstOrNull { !it.succeeded }?.message?.take(60).orEmpty()
                        if (err.isNotBlank()) "TapNC • $err" else "TapNC • ${routine.name} failed"
                    }
                }
                showToast(appCtx, msg)
            } catch (e: Exception) {
                DebugLogStore.e(LogCategory.EXECUTOR, "Quick Settings Tile execution error", throwable = e)
                showToast(appCtx, "TapNC • Could not run pinned routine")
            } finally {
                isRunning.set(false)
                withContext(Dispatchers.Main) {
                    refreshTileVisuals(running = false)
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun refreshTileVisuals(running: Boolean) {
        val tile = qsTile ?: return
        val prefs = TagRuntimePrefs(applicationContext)
        val routineId = prefs.getQuickTileRoutineId()
        val routineName = prefs.getQuickTileRoutineName().orEmpty().ifBlank { "TapNC Scene" }

        tile.label = if (routineId != null) routineName.take(24) else "TapNC"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                routineId == null -> "Pin a scene"
                running -> "Running…"
                else -> "Tap to run"
            }
        }
        tile.state = when {
            routineId == null -> Tile.STATE_INACTIVE
            running -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    private suspend fun loadSavedRoutine(
        appCtx: Context,
        routineId: String
    ): Pair<TapFlowDataStore, RoutineDocument?> {
        val prefs = TagRuntimePrefs(appCtx)
        val localRepo = LocalTapFlowRepository.getInstance(appCtx)
        val signedInUser = FirebaseAvailability.currentUserOrNull()
        val useCloud = !prefs.isLocalOfflineMode() && signedInUser != null

        if (useCloud) {
            val cloudRepo = runCatching { TapFlowRepository(appCtx) }.getOrNull()
            if (cloudRepo != null) {
                val cloudDoc = runCatching { cloudRepo.getRoutineOnce(routineId) }.getOrNull()
                if (cloudDoc != null) return cloudRepo to cloudDoc
            }
        }
        return localRepo to localRepo.getRoutineOnce(routineId)
    }

    private fun showToast(context: Context, text: String) {
        mainHandler.post {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }
}
