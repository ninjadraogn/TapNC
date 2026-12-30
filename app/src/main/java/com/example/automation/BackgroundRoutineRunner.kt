package com.example.automation

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.widget.Toast
import com.example.data.ExecutionStatus
import com.example.data.LocalTapFlowRepository
import com.example.data.RoutineActionData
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
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates immediate background execution via [TapNcExecutionService] (Android `shortService`
 * Foreground Service) with an automatic process-scoped coroutine fallback if the OS defers
 * foreground service startup.
 *
 * Security invariants:
 * - Stores pending jobs strictly in process memory behind cryptographically random UUID tokens;
 *   zero URLs, LAN IPs, credentials, or tag payloads ever cross Binder IPC in Service Intents.
 * - Only executes pre-verified NFC routines or saved routines loaded by allowlisted ID from the
 *   user's own [LocalTapFlowRepository] / authenticated [TapFlowRepository].
 * - Enforces per-key overlap & cooldown deduplication to prevent rapid duplicate triggers.
 */
object BackgroundRoutineRunner {

    internal sealed interface PendingBackgroundJob {
        val dedupeKey: String
        val displayTitle: String

        data class NfcRoutineJob(
            override val dedupeKey: String,
            val routineName: String,
            val actions: List<RoutineActionData>,
            val routineId: String?,
            val tagUid: String,
            val logToStore: Boolean,
            val repository: TapFlowDataStore?,
            val muteFeedback: Boolean
        ) : PendingBackgroundJob {
            override val displayTitle: String get() = routineName
        }

        data class SavedRoutineJob(
            override val dedupeKey: String,
            val routineId: String,
            val triggerSource: TriggerSource,
            val onComplete: ((ExecutionStatus, String) -> Unit)?
        ) : PendingBackgroundJob {
            override val displayTitle: String get() = "Saved Scene"
        }
    }

    private val runnerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val activeRunKeys = ConcurrentHashMap.newKeySet<String>()
    private val lastRunFinishedAtMs = ConcurrentHashMap<String, Long>()
    private val pendingJobs = ConcurrentHashMap<String, PendingBackgroundJob>()

    private const val NFC_COOLDOWN_MS = 900L
    private const val SHORTCUT_COOLDOWN_MS = 800L
    private val UUID_TOKEN_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    /**
     * Pure-Kotlin validator for opaque in-memory job tokens passed to [TapNcExecutionService].
     */
    internal fun isValidJobToken(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        return UUID_TOKEN_REGEX.matches(token.trim())
    }

    /**
     * Pure-Kotlin deduplication check (unit-tested) that blocks overlapping or rapid duplicate
     * background triggers for the same tag UID or routine ID.
     */
    internal fun shouldSkipDuplicate(
        key: String,
        nowMs: Long,
        cooldownMs: Long,
        activeKeys: Set<String>,
        lastFinishedMap: Map<String, Long>
    ): Boolean {
        if (key.isBlank()) return false
        if (key in activeKeys) return true
        val lastDone = lastFinishedMap[key] ?: return false
        return (nowMs - lastDone) in 0 until cooldownMs
    }

    fun isNfcTagBusyOrCoolingDown(tagUid: String): Boolean {
        if (tagUid.isBlank()) return false
        return shouldSkipDuplicate(
            key = "nfc:$tagUid",
            nowMs = System.currentTimeMillis(),
            cooldownMs = NFC_COOLDOWN_MS,
            activeKeys = activeRunKeys,
            lastFinishedMap = lastRunFinishedAtMs
        )
    }

    internal fun claimPendingJob(jobId: String): PendingBackgroundJob? {
        if (!isValidJobToken(jobId)) return null
        return pendingJobs.remove(jobId)
    }

    private fun tryAcquireRun(key: String, cooldownMs: Long): Boolean {
        if (key.isBlank()) return true
        val now = System.currentTimeMillis()
        if (shouldSkipDuplicate(key, now, cooldownMs, activeRunKeys, lastRunFinishedAtMs)) {
            return false
        }
        return activeRunKeys.add(key)
    }

    private fun releaseRun(key: String) {
        if (key.isBlank()) return
        activeRunKeys.remove(key)
        lastRunFinishedAtMs[key] = System.currentTimeMillis()
    }

    private fun dispatchViaForegroundServiceOrFallback(
        context: Context,
        job: PendingBackgroundJob
    ) {
        val appCtx = context.applicationContext
        val jobId = UUID.randomUUID().toString()
        pendingJobs[jobId] = job

        val startedFgs = TapNcExecutionService.startForJob(appCtx, jobId, job.displayTitle)
        if (!startedFgs) {
            val fallbackJob = pendingJobs.remove(jobId) ?: return
            runnerScope.launch {
                executePendingJob(appCtx, fallbackJob, onStatusUpdate = null)
            }
        }
    }

    /**
     * Enqueues a verified NFC tag routine to execute immediately in [TapNcExecutionService]
     * (Foreground Service) so the trampoline Activity can exit instantly without getting killed.
     */
    fun enqueueNfcRoutine(
        context: Context,
        routineName: String,
        actions: List<RoutineActionData>,
        routineId: String?,
        tagUid: String,
        logToStore: Boolean,
        repository: TapFlowDataStore? = null,
        muteFeedback: Boolean = false
    ): Boolean {
        val dedupeKey = if (tagUid.isNotBlank()) "nfc:$tagUid" else "nfc:${routineId ?: routineName}"
        if (!tryAcquireRun(dedupeKey, NFC_COOLDOWN_MS)) {
            DebugLogStore.d(LogCategory.NFC, "Ignored overlapping background NFC run for $tagUid")
            return false
        }

        val job = PendingBackgroundJob.NfcRoutineJob(
            dedupeKey = dedupeKey,
            routineName = routineName,
            actions = actions,
            routineId = routineId,
            tagUid = tagUid,
            logToStore = logToStore,
            repository = repository,
            muteFeedback = muteFeedback
        )
        dispatchViaForegroundServiceOrFallback(context, job)
        return true
    }

    /**
     * Enqueues a saved routine triggered from a Home Screen shortcut, Home Screen widget, or
     * Quick Settings tile to run immediately in [TapNcExecutionService].
     */
    fun enqueueSavedRoutine(
        context: Context,
        routineId: String,
        triggerSource: TriggerSource = TriggerSource.HOME_SHORTCUT,
        onComplete: ((ExecutionStatus, String) -> Unit)? = null
    ): Boolean {
        val cleanId = routineId.trim()
        if (!RoutineShortcutManager.isValidRoutineId(cleanId)) {
            DebugLogStore.security("Rejected invalid routine ID on BackgroundRoutineRunner")
            return false
        }

        val dedupeKey = "routine:$cleanId"
        if (!tryAcquireRun(dedupeKey, SHORTCUT_COOLDOWN_MS)) {
            return false
        }

        val job = PendingBackgroundJob.SavedRoutineJob(
            dedupeKey = dedupeKey,
            routineId = cleanId,
            triggerSource = triggerSource,
            onComplete = onComplete
        )
        dispatchViaForegroundServiceOrFallback(context, job)
        return true
    }

    internal suspend fun executePendingJob(
        appCtx: Context,
        job: PendingBackgroundJob,
        onStatusUpdate: ((String) -> Unit)?
    ) {
        try {
            when (job) {
                is PendingBackgroundJob.NfcRoutineJob -> executeNfcJob(appCtx, job, onStatusUpdate)
                is PendingBackgroundJob.SavedRoutineJob -> executeSavedJob(appCtx, job, onStatusUpdate)
            }
        } catch (e: Exception) {
            DebugLogStore.e(
                LogCategory.EXECUTOR,
                "Background runner failed for '${job.displayTitle}'",
                throwable = e
            )
            showBriefToast(appCtx, "TapNC • ${job.displayTitle} failed")
            if (job is PendingBackgroundJob.SavedRoutineJob) {
                job.onComplete?.invoke(ExecutionStatus.FAILED, e.localizedMessage ?: "Routine failed")
            }
        } finally {
            releaseRun(job.dedupeKey)
        }
    }

    private suspend fun executeNfcJob(
        appCtx: Context,
        job: PendingBackgroundJob.NfcRoutineJob,
        onStatusUpdate: ((String) -> Unit)?
    ) {
        DebugLogStore.i(
            LogCategory.EXECUTOR,
            "Background NFC service executing '${job.routineName}' (${job.actions.size} actions)",
            "tagUid=${job.tagUid}, guest=${!job.logToStore}"
        )
        onStatusUpdate?.invoke("Running '${job.routineName}'…")

        val report = RoutineExecutor(appCtx).executeRoutine(
            routineName = job.routineName,
            actions = job.actions,
            routineId = job.routineId,
            tagUid = job.tagUid,
            showRetryToasts = true,
            onProgress = onStatusUpdate
        )

        if (!job.muteFeedback) {
            vibrateQuietly(appCtx, success = report.status != ExecutionStatus.FAILED)
        }

        showBriefToast(appCtx, "TapNC • ${report.routineName}: ${report.summary}")

        if (job.logToStore && job.repository != null) {
            runCatching {
                job.repository.recordTagTapped(job.tagUid)
                if (!job.routineId.isNullOrBlank()) {
                    job.repository.recordRoutineTriggered(job.routineId)
                }
                job.repository.addExecutionLog(
                    routineName = report.routineName,
                    routineId = report.routineId,
                    tagUid = report.tagUid,
                    triggerSource = TriggerSource.NFC_TAP,
                    status = report.status,
                    stepSummary = report.summary,
                    errorDetail = report.errorDetail
                )
            }
        }
    }

    private suspend fun executeSavedJob(
        appCtx: Context,
        job: PendingBackgroundJob.SavedRoutineJob,
        onStatusUpdate: ((String) -> Unit)?
    ) {
        val (repository, routine) = loadSavedRoutine(appCtx, job.routineId)
        if (routine == null) {
            showBriefToast(appCtx, "TapNC • Saved routine not found")
            job.onComplete?.invoke(ExecutionStatus.FAILED, "Saved routine not found")
            return
        }

        val actions = routine.parsedActions()
        if (actions.isEmpty()) {
            showBriefToast(appCtx, "TapNC • '${routine.name}' has no actions")
            job.onComplete?.invoke(ExecutionStatus.FAILED, "No actions")
            return
        }

        DebugLogStore.i(
            LogCategory.EXECUTOR,
            "Background service executing '${routine.name}' (${actions.size} steps)",
            "source=${job.triggerSource.name}"
        )
        onStatusUpdate?.invoke("Running '${routine.name}'…")

        val report = RoutineExecutor(appCtx).executeRoutine(
            routineName = routine.name,
            actions = actions,
            routineId = routine.id,
            tagUid = null,
            showRetryToasts = true,
            onProgress = onStatusUpdate
        )

        runCatching {
            repository.recordRoutineTriggered(routine.id)
            repository.addExecutionLog(
                routineName = report.routineName,
                routineId = report.routineId,
                tagUid = null,
                triggerSource = job.triggerSource,
                status = report.status,
                stepSummary = report.summary,
                errorDetail = report.errorDetail
            )
        }

        val prefs = TagRuntimePrefs(appCtx)
        if (!prefs.isMuteTapFeedback()) {
            vibrateQuietly(appCtx, success = report.status != ExecutionStatus.FAILED)
        }

        val toastMsg = when (report.status) {
            ExecutionStatus.SUCCESS -> "TapNC • ${routine.name} ✓"
            ExecutionStatus.PARTIAL -> "TapNC • ${routine.name} (partial)"
            ExecutionStatus.FAILED -> {
                val firstErr = report.steps.firstOrNull { !it.succeeded }?.message?.take(60).orEmpty()
                if (firstErr.isNotBlank()) "TapNC • $firstErr" else "TapNC • ${routine.name} failed"
            }
        }
        showBriefToast(appCtx, toastMsg)
        job.onComplete?.invoke(report.status, report.summary)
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

    fun showBriefToast(appCtx: Context, message: String) {
        mainHandler.post {
            runCatching {
                Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun vibrateQuietly(appCtx: Context, success: Boolean) {
        try {
            val timings = if (success) longArrayOf(0L, 40L) else longArrayOf(0L, 35L, 45L, 35L)
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(timings, -1)
            }
        } catch (_: Exception) {
        }
    }
}
