package com.example

import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.automation.RoutineExecutor
import com.example.automation.TagBehaviorMode
import com.example.automation.TagRuntimePrefs
import com.example.automation.TapoCredentialStore
import com.example.data.ExecutionStatus
import com.example.data.LocalTapFlowRepository
import com.example.data.RoutineActionData
import com.example.data.TapFlowDataStore
import com.example.data.TapFlowRepository
import com.example.data.TriggerSource
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.example.firebase.FirebaseAvailability
import com.example.firebase.configureAppCheck
import com.example.nfc.Ntag215Manager
import com.example.nfc.Ntag215OperationResult
import com.example.nfc.Ntag215PayloadCodec
import com.example.nfc.ParsedRoutinePayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * Invisible, zero-animation NFC trampoline Activity that handles external NDEF_DISCOVERED
 * sticker taps in the background WITHOUT opening TapNC's UI.
 *
 * Only forwards to [MainActivity] when interactive UI is genuinely required:
 * - Guest Tap Mode encounters an unrecognized or modified sticker (requires trust confirmation)
 * - A Tapo smart light action needs local TP-Link credentials unlocked on this phone
 * - Silent Background Tap Mode is explicitly switched OFF by a signed-in user
 */
class NfcTapTrampolineActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableWindowTransitions()
        configureAppCheck(this, intent)
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incomingIntent: Intent?) {
        if (incomingIntent?.action != NfcAdapter.ACTION_NDEF_DISCOVERED) {
            DebugLogStore.security(
                "Ignored unexpected intent action on background NFC runner",
                "action=${incomingIntent?.action}"
            )
            finishSilently()
            return
        }
        val tag = extractTagFromIntent(incomingIntent)
        val ndefMsg = extractFirstNdefMessage(incomingIntent)
        if (tag == null || tag.id == null || tag.id.isEmpty() || android.nfc.tech.Ndef.get(tag) == null) {
            DebugLogStore.security("Ignored invalid or non-NDEF tag payload on background NFC runner")
            finishSilently()
            return
        }

        val rawUid = Ntag215PayloadCodec.formatUidHex(tag.id)
        if (rawUid.isNotBlank()) {
            val now = System.currentTimeMillis()
            val lastDone = lastBackgroundTapFinishedAtMs[rawUid] ?: 0L
            if (now - lastDone < 900L || !activeBackgroundTagUids.add(rawUid)) {
                DebugLogStore.d(LogCategory.NFC, "Ignored overlapping background tap for $rawUid")
                finishSilently()
                return
            }
        }

        DebugLogStore.i(
            LogCategory.NFC,
            "Background NFC trampoline received tag (${incomingIntent.action})",
            "hasNdefExtra=${ndefMsg != null}"
        )

        lifecycleScope.launch {
            try {
            val appCtx = applicationContext
            val prefs = TagRuntimePrefs(appCtx)
            val signedInUser = FirebaseAvailability.currentUserOrNull()
            val isLocalMode = prefs.isLocalOfflineMode()
            val hasFullMode = signedInUser != null || isLocalMode

            // If in full mode (signed-in or local) and user explicitly turned Background Tap OFF, open MainActivity.
            if (hasFullMode && !prefs.isSilentTapMode()) {
                DebugLogStore.i(LogCategory.NFC, "Silent Background Mode OFF — opening MainActivity for full report")
                forwardToMainActivity(tag, ndefMsg)
                return@launch
            }

            val inspectResult = withContext(Dispatchers.IO) {
                Ntag215Manager.inspectTag(
                    tag = tag,
                    includeMemoryDump = false,
                    preReadMessage = ndefMsg
                )
            }

            if (inspectResult !is Ntag215OperationResult.InspectSuccess) {
                DebugLogStore.w(LogCategory.NFC, "Background trampoline tag inspection failed — opening MainActivity")
                forwardToMainActivity(tag, ndefMsg)
                return@launch
            }

            val inspection = inspectResult.inspection
            val parsed = inspection.parsedPayload
            val rawPayload = inspection.decodedJson.orEmpty()

            if (!hasFullMode) {
                // Guest Tap Mode (no Google Sign-In, not in Local Mode — zero database access)
                if (parsed == null || (parsed.actions.isEmpty() && parsed.secondaryActions.isEmpty())) {
                    showBriefToast(appCtx, "TapNC • No routine found on this tag")
                    finishSilently()
                    return@launch
                }

                // Security: unrecognized or tampered stickers MUST open MainActivity for confirmation.
                if (!prefs.isGuestTagTrusted(inspection.tagUid, rawPayload)) {
                    DebugLogStore.security(
                        "Paused unfamiliar guest sticker ${inspection.tagUid} for user approval"
                    )
                    forwardToMainActivity(tag, ndefMsg)
                    return@launch
                }

                val candidateActions = parsed.actions + parsed.secondaryActions
                if (needsTapoUnlock(appCtx, candidateActions)) {
                    DebugLogStore.i(LogCategory.EXECUTOR, "Tapo login needed on this phone — opening unlock dialog")
                    forwardToMainActivity(tag, ndefMsg)
                    return@launch
                }

                val (resolvedName, resolvedActions) = resolveEmbeddedPlan(prefs, inspection.tagUid, parsed)
                executeSilently(
                    appCtx = appCtx,
                    prefs = prefs,
                    routineName = resolvedName,
                    actions = resolvedActions,
                    routineId = null,
                    tagUid = inspection.tagUid,
                    logToStore = false
                )
                finishSilently()
                return@launch
            }

            // Full Silent Background Execution (either Local On-Device Mode or Signed-in Cloud Sync)
            val repository: TapFlowDataStore = if (isLocalMode || signedInUser == null) {
                LocalTapFlowRepository.getInstance(appCtx)
            } else {
                try {
                    TapFlowRepository(appCtx)
                } catch (_: Throwable) {
                    LocalTapFlowRepository.getInstance(appCtx)
                }
            }

            // Security: verify the tapped sticker is trusted locally OR matches the user's own
            // Firestore tag catalog (or has a user-defined UID Smart Rule) before silent execution.
            val hasSmartRule = prefs.getSmartRule(inspection.tagUid)?.let { it.mode != TagBehaviorMode.STANDARD } == true
            val isLocallyTrusted = prefs.isGuestTagTrusted(inspection.tagUid, rawPayload)
            val isCatalogTrusted = if (!isLocallyTrusted && !hasSmartRule && rawPayload.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    repository.isKnownUserTagPayload(inspection.tagUid, rawPayload)
                }.also { matched ->
                    if (matched) prefs.trustGuestTag(inspection.tagUid, rawPayload)
                }
            } else {
                false
            }

            if (!hasSmartRule && !isLocallyTrusted && !isCatalogTrusted) {
                DebugLogStore.security(
                    "Paused unrecognized or modified sticker ${inspection.tagUid} for user confirmation"
                )
                forwardToMainActivity(tag, ndefMsg)
                return@launch
            }

            val resolved = resolveSignedInPlan(prefs, repository, inspection.tagUid, parsed)
            if (resolved == null) {
                showBriefToast(appCtx, "TapNC • Scanned ${inspection.chipType} (no routine payload)")
                finishSilently()
                return@launch
            }

            if (needsTapoUnlock(appCtx, resolved.actions)) {
                DebugLogStore.i(LogCategory.EXECUTOR, "Tapo login needed on this phone — opening unlock dialog")
                forwardToMainActivity(tag, ndefMsg)
                return@launch
            }

            executeSilently(
                appCtx = appCtx,
                prefs = prefs,
                routineName = resolved.routineName,
                actions = resolved.actions,
                routineId = resolved.routineId,
                tagUid = inspection.tagUid,
                logToStore = true,
                repository = repository
            )
            finishSilently()
            } finally {
                if (rawUid.isNotBlank()) {
                    activeBackgroundTagUids.remove(rawUid)
                    lastBackgroundTapFinishedAtMs[rawUid] = System.currentTimeMillis()
                }
            }
        }
    }

    companion object {
        private val activeBackgroundTagUids = ConcurrentHashMap.newKeySet<String>()
        private val lastBackgroundTapFinishedAtMs = ConcurrentHashMap<String, Long>()
    }

    private data class BackgroundPlan(
        val routineName: String,
        val routineId: String?,
        val actions: List<RoutineActionData>
    )

    private suspend fun resolveSignedInPlan(
        prefs: TagRuntimePrefs,
        repository: TapFlowDataStore,
        tagUid: String,
        parsed: ParsedRoutinePayload?
    ): BackgroundPlan? {
        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

        // 1. Per-UID Smart Rule override bound to cloud routines
        val rule = prefs.getSmartRule(tagUid)
        if (rule != null && rule.mode != TagBehaviorMode.STANDARD) {
            val chosenPair = withContext(Dispatchers.IO) {
                when (rule.mode) {
                    TagBehaviorMode.TOGGLE -> {
                        val useSecondary = prefs.consumeAndFlipToggleState(tagUid)
                        val targetId = if (useSecondary) {
                            rule.secondaryRoutineId.ifBlank { rule.primaryRoutineId }
                        } else {
                            rule.primaryRoutineId.ifBlank { rule.secondaryRoutineId }
                        }
                        val doc = repository.getRoutineOnce(targetId)
                        if (doc != null) {
                            val suffix = if (useSecondary) "Toggle B" else "Toggle A"
                            BackgroundPlan("${doc.name} ($suffix)", doc.id, doc.parsedActions())
                        } else null
                    }
                    TagBehaviorMode.TIME_OF_DAY -> {
                        val inWindow = TagRuntimePrefs.isHourInWindow(currentHour, rule.startHour, rule.endHour)
                        val targetId = if (inWindow) {
                            rule.primaryRoutineId.ifBlank { rule.secondaryRoutineId }
                        } else {
                            rule.secondaryRoutineId.ifBlank { rule.primaryRoutineId }
                        }
                        val doc = repository.getRoutineOnce(targetId)
                        if (doc != null) {
                            val suffix = if (inWindow) "${rule.startHour}:00–${rule.endHour}:00" else "Alt Hours"
                            BackgroundPlan("${doc.name} ($suffix)", doc.id, doc.parsedActions())
                        } else null
                    }
                    TagBehaviorMode.STANDARD -> null
                }
            }
            if (chosenPair != null) return chosenPair
        }

        // 2. Embedded NTAG215 payload
        if (parsed == null) return null
        val (name, actions) = resolveEmbeddedPlan(prefs, tagUid, parsed)
        return BackgroundPlan(name, parsed.routineId, actions)
    }

    private fun resolveEmbeddedPlan(
        prefs: TagRuntimePrefs,
        tagUid: String,
        parsed: ParsedRoutinePayload
    ): Pair<String, List<RoutineActionData>> {
        return when (parsed.behaviorMode) {
            TagBehaviorMode.TOGGLE -> {
                if (parsed.secondaryActions.isEmpty()) {
                    parsed.routineName to parsed.actions
                } else {
                    val useSecondary = prefs.consumeAndFlipToggleState(tagUid)
                    val chosen = if (useSecondary) parsed.secondaryActions else parsed.actions
                    val suffix = if (useSecondary) "Toggle B" else "Toggle A"
                    "${parsed.routineName} ($suffix)" to chosen
                }
            }
            TagBehaviorMode.TIME_OF_DAY -> {
                if (parsed.secondaryActions.isEmpty()) {
                    parsed.routineName to parsed.actions
                } else {
                    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                    val inWin = TagRuntimePrefs.isHourInWindow(hour, parsed.scheduleStartHour, parsed.scheduleEndHour)
                    val chosen = if (inWin) parsed.actions else parsed.secondaryActions
                    val suffix = if (inWin) "${parsed.scheduleStartHour}:00–${parsed.scheduleEndHour}:00" else "Alt Hours"
                    "${parsed.routineName} ($suffix)" to chosen
                }
            }
            TagBehaviorMode.STANDARD -> parsed.routineName to parsed.actions
        }
    }

    private suspend fun executeSilently(
        appCtx: Context,
        prefs: TagRuntimePrefs,
        routineName: String,
        actions: List<RoutineActionData>,
        routineId: String?,
        tagUid: String,
        logToStore: Boolean,
        repository: TapFlowDataStore? = null
    ) {
        DebugLogStore.i(
            LogCategory.EXECUTOR,
            "Invisible background tap running '$routineName' (${actions.size} actions)",
            "tagUid=$tagUid, guest=${!logToStore}"
        )
        val report = RoutineExecutor(appCtx).executeRoutine(
            routineName = routineName,
            actions = actions,
            routineId = routineId,
            tagUid = tagUid
        )

        if (!prefs.isMuteTapFeedback()) {
            vibrateQuietly(appCtx, success = report.status != ExecutionStatus.FAILED)
        }

        showBriefToast(appCtx, "TapNC • ${report.routineName}: ${report.summary}")

        if (logToStore && repository != null) {
            try {
                repository.recordTagTapped(tagUid)
                if (!routineId.isNullOrBlank()) {
                    repository.recordRoutineTriggered(routineId)
                }
                repository.addExecutionLog(
                    routineName = report.routineName,
                    routineId = report.routineId,
                    tagUid = report.tagUid,
                    triggerSource = TriggerSource.NFC_TAP,
                    status = report.status,
                    stepSummary = report.summary,
                    errorDetail = report.errorDetail
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun needsTapoUnlock(appCtx: Context, actions: List<RoutineActionData>): Boolean {
        val hasTapoAction = actions.any { it.target.trim().startsWith("tapo://", ignoreCase = true) }
        return hasTapoAction && !TapoCredentialStore(appCtx).hasCredentials()
    }

    private fun forwardToMainActivity(tag: Tag, ndefMessage: NdefMessage?) {
        val forward = Intent(this, MainActivity::class.java).apply {
            action = NfcAdapter.ACTION_NDEF_DISCOVERED
            putExtra(NfcAdapter.EXTRA_TAG, tag)
            if (ndefMessage != null) {
                putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(ndefMessage))
            }
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        startActivity(forward)
        finishSilently()
    }

    private fun showBriefToast(appCtx: Context, message: String) {
        runOnUiThread {
            Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun extractTagFromIntent(intent: Intent?): Tag? {
        if (intent == null) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        }
    }

    private fun extractFirstNdefMessage(intent: Intent?): NdefMessage? {
        if (intent == null) return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)?.firstOrNull()
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)?.firstOrNull() as? NdefMessage
            }
        } catch (_: Exception) {
            null
        }
    }
}
