package com.example

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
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
import com.example.firebase.configureAppCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Transparent, no-history Activity that executes a user's saved TapNC routine from a
 * pinned Home Screen shortcut without flashing the full UI.
 *
 * Security invariants:
 * - Strictly validates [Intent.getAction] == [RoutineShortcutManager.ACTION_RUN_ROUTINE_SHORTCUT].
 * - Validates [RoutineShortcutManager.EXTRA_ROUTINE_ID] against an allowlisted ID regex.
 * - Executes ONLY routines loaded from the user's own [LocalTapFlowRepository] or authenticated
 *   [TapFlowRepository] — never runs arbitrary URLs, LAN IPs, or action payloads from Intent extras.
 */
class RoutineShortcutActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableWindowTransitions()
        configureAppCheck(this, intent)
        handleShortcutIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    private fun handleShortcutIntent(incoming: Intent?) {
        if (incoming?.action != RoutineShortcutManager.ACTION_RUN_ROUTINE_SHORTCUT) {
            DebugLogStore.security(
                "Ignored unexpected action on Home Shortcut runner",
                "action=${incoming?.action}"
            )
            finishSilently()
            return
        }

        val routineId = incoming.getStringExtra(RoutineShortcutManager.EXTRA_ROUTINE_ID)?.trim().orEmpty()
        if (!RoutineShortcutManager.isValidRoutineId(routineId)) {
            DebugLogStore.security("Ignored malformed routine ID on Home Shortcut runner")
            finishSilently()
            return
        }

        val now = System.currentTimeMillis()
        val lastDone = lastRunFinishedAtMs[routineId] ?: 0L
        if (now - lastDone < 800L || !activeRoutineIds.add(routineId)) {
            finishSilently()
            return
        }

        lifecycleScope.launch {
            try {
                val appCtx = applicationContext
                val (repository, routine) = withContext(Dispatchers.IO) {
                    loadSavedRoutine(appCtx, routineId)
                }

                if (routine == null) {
                    showToast(appCtx, "TapNC • Saved routine not found")
                    finishSilently()
                    return@launch
                }

                val actions = routine.parsedActions()
                if (actions.isEmpty()) {
                    showToast(appCtx, "TapNC • '${routine.name}' has no actions")
                    finishSilently()
                    return@launch
                }

                DebugLogStore.i(
                    LogCategory.EXECUTOR,
                    "Running Home Screen shortcut '${routine.name}' (${actions.size} steps)"
                )

                val executor = RoutineExecutor(appCtx)
                val report = executor.executeRoutine(
                    routineName = routine.name,
                    actions = actions,
                    routineId = routine.id,
                    tagUid = null,
                    showRetryToasts = true
                )

                withContext(Dispatchers.IO) {
                    repository.recordRoutineTriggered(routine.id)
                    repository.addExecutionLog(
                        routineName = report.routineName,
                        routineId = report.routineId,
                        tagUid = null,
                        triggerSource = TriggerSource.HOME_SHORTCUT,
                        status = report.status,
                        stepSummary = report.summary,
                        errorDetail = report.errorDetail
                    )
                }

                val toastMsg = when (report.status) {
                    ExecutionStatus.SUCCESS -> "TapNC • ${routine.name} ✓"
                    ExecutionStatus.PARTIAL -> "TapNC • ${routine.name} (partial)"
                    ExecutionStatus.FAILED -> {
                        val firstErr = report.steps.firstOrNull { !it.succeeded }?.message?.take(60).orEmpty()
                        if (firstErr.isNotBlank()) "TapNC • $firstErr" else "TapNC • ${routine.name} failed"
                    }
                }
                showToast(appCtx, toastMsg)
            } finally {
                activeRoutineIds.remove(routineId)
                lastRunFinishedAtMs[routineId] = System.currentTimeMillis()
                finishSilently()
            }
        }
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
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    private fun disableWindowTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun finishSilently() {
        finish()
        disableWindowTransitions()
    }

    companion object {
        private val activeRoutineIds = ConcurrentHashMap.newKeySet<String>()
        private val lastRunFinishedAtMs = ConcurrentHashMap<String, Long>()
    }
}
