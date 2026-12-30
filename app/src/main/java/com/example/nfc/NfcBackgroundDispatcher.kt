package com.example.nfc

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Build
import com.example.automation.BackgroundRoutineRunner
import com.example.automation.TagBehaviorMode
import com.example.automation.TagRuntimePrefs
import com.example.automation.TapoCredentialStore
import com.example.data.LocalTapFlowRepository
import com.example.data.RoutineActionData
import com.example.data.TapFlowDataStore
import com.example.data.TapFlowRepository
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.example.firebase.FirebaseAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

sealed interface NfcDispatchOutcome {
    data class DispatchedToForegroundService(
        val routineName: String,
        val tagUid: String
    ) : NfcDispatchOutcome

    data class RequiresInteractiveUi(
        val tag: Tag,
        val ndefMessage: NdefMessage?,
        val reason: String
    ) : NfcDispatchOutcome

    data class Ignored(val toastMessage: String? = null) : NfcDispatchOutcome
}

/**
 * Background NFC Intent Filter Dispatcher that validates incoming NDEF tag intents
 * (including while TapNC is minimized or on the lock screen when Android's "Require device unlock
 * for NFC" setting is off), enforces cryptographic/catalog trust checks, resolves Toggle &
 * Time-of-Day plans, and dispatches execution immediately to [com.example.automation.TapNcExecutionService].
 *
 * Security invariants:
 * - Strictly accepts only allowlisted NFC discovery actions (never arbitrary external intents).
 * - Unrecognized, tampered, or untrusted tags ALWAYS return [NfcDispatchOutcome.RequiresInteractiveUi]
 *   and NEVER auto-execute in the background or on the lock screen.
 * - Tapo actions without local on-device credentials ALWAYS pause for interactive unlock.
 */
object NfcBackgroundDispatcher {

    internal fun isSupportedBackgroundNfcAction(action: String?): Boolean {
        return action == NfcAdapter.ACTION_NDEF_DISCOVERED
    }

    suspend fun dispatch(appCtx: Context, incomingIntent: Intent?): NfcDispatchOutcome {
        val action = incomingIntent?.action
        if (!isSupportedBackgroundNfcAction(action)) {
            DebugLogStore.security(
                "Ignored unexpected intent action on background NFC dispatcher",
                "action=$action"
            )
            return NfcDispatchOutcome.Ignored()
        }

        val tag = extractTagFromIntent(incomingIntent)
        val ndefMsg = extractFirstNdefMessage(incomingIntent)
        // Allow tags where Android pre-read EXTRA_NDEF_MESSAGES even if user lifted the phone quickly.
        if (tag == null || tag.id == null || tag.id.isEmpty() ||
            (ndefMsg == null && Ndef.get(tag) == null)
        ) {
            DebugLogStore.security("Ignored invalid or non-NDEF tag payload on background NFC dispatcher")
            return NfcDispatchOutcome.Ignored()
        }

        val rawUid = Ntag215PayloadCodec.formatUidHex(tag.id)
        if (BackgroundRoutineRunner.isNfcTagBusyOrCoolingDown(rawUid)) {
            DebugLogStore.d(LogCategory.NFC, "Ignored overlapping background tap for $rawUid")
            return NfcDispatchOutcome.Ignored()
        }

        val isLocked = runCatching {
            appCtx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrDefault(false)

        DebugLogStore.i(
            LogCategory.NFC,
            "Background NFC dispatcher received tag ($action)",
            "hasNdefExtra=${ndefMsg != null}, tagUid=$rawUid, keyguardLocked=$isLocked"
        )

        val prefs = TagRuntimePrefs(appCtx)
        val signedInUser = FirebaseAvailability.currentUserOrNull()
        val isLocalMode = prefs.isLocalOfflineMode()
        val hasFullMode = signedInUser != null || isLocalMode

        // If user explicitly turned Background Mode OFF (and phone isn't locked), open MainActivity.
        if (hasFullMode && !prefs.isSilentTapMode()) {
            DebugLogStore.i(LogCategory.NFC, "Background Mode OFF — opening MainActivity for full report")
            return NfcDispatchOutcome.RequiresInteractiveUi(tag, ndefMsg, "background_mode_off")
        }

        val inspectResult = withContext(Dispatchers.IO) {
            Ntag215Manager.inspectTag(
                tag = tag,
                includeMemoryDump = false,
                preReadMessage = ndefMsg
            )
        }

        if (inspectResult !is Ntag215OperationResult.InspectSuccess) {
            DebugLogStore.w(LogCategory.NFC, "Background tag inspection failed — opening MainActivity")
            return NfcDispatchOutcome.RequiresInteractiveUi(tag, ndefMsg, "inspect_failed")
        }

        val inspection = inspectResult.inspection
        val parsed = inspection.parsedPayload
        val rawPayload = inspection.decodedJson.orEmpty()

        if (!hasFullMode) {
            // Guest Tap Mode (no Google Sign-In, not in Local Mode — zero database access)
            if (parsed == null || (parsed.actions.isEmpty() && parsed.secondaryActions.isEmpty())) {
                return NfcDispatchOutcome.Ignored("TapNC • No routine found on this tag")
            }

            // Security: unrecognized or tampered stickers MUST open MainActivity for confirmation.
            if (!prefs.isGuestTagTrusted(inspection.tagUid, rawPayload)) {
                DebugLogStore.security(
                    "Paused unfamiliar guest sticker ${inspection.tagUid} for user approval"
                )
                return NfcDispatchOutcome.RequiresInteractiveUi(tag, ndefMsg, "untrusted_guest_tag")
            }

            val candidateActions = parsed.actions + parsed.secondaryActions
            if (needsTapoUnlock(appCtx, candidateActions)) {
                DebugLogStore.i(LogCategory.EXECUTOR, "Tapo login needed on this phone — opening unlock dialog")
                return NfcDispatchOutcome.RequiresInteractiveUi(tag, ndefMsg, "tapo_unlock_required")
            }

            val (resolvedName, resolvedActions) = resolveEmbeddedPlan(prefs, inspection.tagUid, parsed)
            BackgroundRoutineRunner.enqueueNfcRoutine(
                context = appCtx,
                routineName = resolvedName,
                actions = resolvedActions,
                routineId = null,
                tagUid = inspection.tagUid,
                logToStore = false,
                muteFeedback = prefs.isMuteTapFeedback()
            )
            return NfcDispatchOutcome.DispatchedToForegroundService(resolvedName, inspection.tagUid)
        }

        // Full Background Execution via Foreground Service (Local Mode or Signed-in Cloud Sync)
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
        // tag catalog (or has a user-defined UID Smart Rule) before background/lock-screen execution.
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
            return NfcDispatchOutcome.RequiresInteractiveUi(tag, ndefMsg, "untrusted_tag")
        }

        val resolved = resolveSignedInPlan(prefs, repository, inspection.tagUid, parsed)
            ?: return NfcDispatchOutcome.Ignored("TapNC • Scanned ${inspection.chipType} (no routine payload)")

        if (needsTapoUnlock(appCtx, resolved.actions)) {
            DebugLogStore.i(LogCategory.EXECUTOR, "Tapo login needed on this phone — opening unlock dialog")
            return NfcDispatchOutcome.RequiresInteractiveUi(tag, ndefMsg, "tapo_unlock_required")
        }

        BackgroundRoutineRunner.enqueueNfcRoutine(
            context = appCtx,
            routineName = resolved.routineName,
            actions = resolved.actions,
            routineId = resolved.routineId,
            tagUid = inspection.tagUid,
            logToStore = true,
            repository = repository,
            muteFeedback = prefs.isMuteTapFeedback()
        )
        return NfcDispatchOutcome.DispatchedToForegroundService(resolved.routineName, inspection.tagUid)
    }

    private data class ResolvedBackgroundPlan(
        val routineName: String,
        val routineId: String?,
        val actions: List<RoutineActionData>
    )

    private suspend fun resolveSignedInPlan(
        prefs: TagRuntimePrefs,
        repository: TapFlowDataStore,
        tagUid: String,
        parsed: ParsedRoutinePayload?
    ): ResolvedBackgroundPlan? {
        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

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
                            ResolvedBackgroundPlan("${doc.name} ($suffix)", doc.id, doc.parsedActions())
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
                            ResolvedBackgroundPlan("${doc.name} ($suffix)", doc.id, doc.parsedActions())
                        } else null
                    }
                    TagBehaviorMode.STANDARD -> null
                }
            }
            if (chosenPair != null) return chosenPair
        }

        if (parsed == null) return null
        val (name, actions) = resolveEmbeddedPlan(prefs, tagUid, parsed)
        return ResolvedBackgroundPlan(name, parsed.routineId, actions)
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

    private fun needsTapoUnlock(appCtx: Context, actions: List<RoutineActionData>): Boolean {
        val hasTapoAction = actions.any { it.target.trim().startsWith("tapo://", ignoreCase = true) }
        return hasTapoAction && !TapoCredentialStore(appCtx).hasCredentials()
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
