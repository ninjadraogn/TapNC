package com.example.ui

import android.content.Context
import android.nfc.NdefMessage
import android.nfc.Tag
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.widget.Toast
import com.example.ai.GeminiSmartHomeService
import com.example.automation.BuiltPresetPair
import com.example.automation.RoutineExecutionReport
import com.example.automation.RoutineExecutor
import com.example.automation.TagBehaviorMode
import com.example.automation.TagRuntimePrefs
import com.example.automation.TagSmartRule
import com.example.data.ActionType
import com.example.data.ExecutionLogDocument
import com.example.data.ExecutionStatus
import com.example.data.NfcTagDocument
import com.example.data.RoutineActionData
import com.example.data.RoutineDocument
import com.example.data.TagLockState
import com.example.data.TapFlowRepository
import com.example.data.TriggerSource
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.example.nfc.Ntag215Constants
import com.example.nfc.Ntag215Inspection
import com.example.nfc.Ntag215Manager
import com.example.nfc.Ntag215OperationResult
import com.example.nfc.Ntag215PayloadCodec
import com.example.nfc.Ntag215WriteRequest
import com.example.nfc.PayloadValidationResult
import com.example.nfc.TagCompatibilityMode
import com.example.nfc.TagLockMode
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

sealed interface CloudListState<out T> {
    data object Loading : CloudListState<Nothing>
    data class Success<T>(val items: List<T>) : CloudListState<T>
    data class Error(val message: String) : CloudListState<Nothing>
}

sealed interface NfcArmedMode {
    data object Idle : NfcArmedMode
    data class ArmedWrite(val request: Ntag215WriteRequest) : NfcArmedMode
    data class ArmedBatchClone(
        val request: Ntag215WriteRequest,
        val clonedUids: List<String> = emptyList(),
        val lastStatus: String? = null
    ) : NfcArmedMode
    data object ArmedInspect : NfcArmedMode
    data class ArmedLockReadOnly(val unlockPassword: String) : NfcArmedMode
    data class ArmedPasswordConfig(val newPassword: String?, val currentPassword: String) : NfcArmedMode
    data class ArmedErase(val unlockPassword: String) : NfcArmedMode
}

data class WriterDraftState(
    val editingRoutineId: String? = null,
    val routineName: String = "Goodnight Home",
    val room: String = "Bedroom",
    val iconKey: String = "bedtime",
    val description: String = "Trigger smart light webhook and quiet phone at bedtime",
    val behaviorMode: TagBehaviorMode = TagBehaviorMode.STANDARD,
    val scheduleStartHour: Int = 21,
    val scheduleEndHour: Int = 6,
    val actions: List<RoutineActionData> = listOf(
        RoutineActionData(
            type = ActionType.WEBHOOK.name,
            label = "Lights Off",
            target = "https://homeassistant.local:8123/api/webhook/bedtime",
            method = "POST",
            payload = "{\"lights\":\"off\"}"
        ),
        RoutineActionData(
            type = ActionType.DEVICE_VOLUME.name,
            label = "Media Volume 15%",
            target = "media",
            valueInt = 15L
        )
    ),
    val secondaryActions: List<RoutineActionData> = emptyList(),
    val rawJsonMode: Boolean = false,
    val rawJsonText: String = "",
    val compatibilityMode: TagCompatibilityMode = TagCompatibilityMode.TAPFLOW_ANDROID,
    val universalUriCandidate: String? = null,
    val universalUriIssue: String? = null,
    val includeAar: Boolean = true,
    val lockMode: TagLockMode = TagLockMode.NONE,
    val newPassword: String = "",
    val unlockPassword: String = "",
    val permanentLockConfirmed: Boolean = false,
    val validation: PayloadValidationResult = Ntag215PayloadCodec.validateJsonPayload("{}"),
    val aiBusy: Boolean = false,
    val aiStatusMessage: String? = null,
    val aiErrorMessage: String? = null
)

data class ChatUiMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val extractedJson: String? = null,
    val streaming: Boolean = false
)

data class AiChatUiState(
    val messages: List<ChatUiMessage> = listOf(
        ChatUiMessage(
            id = 1L,
            fromUser = false,
            text = "Hello! I'm **TapNC Architect**. Describe any smart home scene you want on an NTAG215 tag, paste an oversized JSON payload to compress under 504 bytes, or ask about Google Home & webhook automations."
        )
    ),
    val sending: Boolean = false,
    val error: String? = null
)

class TapFlowViewModel(
    private val appContext: Context,
    private val repository: TapFlowRepository,
    private val executor: RoutineExecutor = RoutineExecutor(appContext),
    private val geminiService: GeminiSmartHomeService = GeminiSmartHomeService()
) : ViewModel() {

    private val appPackageName = appContext.packageName
    private val runtimePrefs = TagRuntimePrefs(appContext)

    private val _silentTapMode = MutableStateFlow(runtimePrefs.isSilentTapMode())
    val silentTapMode: StateFlow<Boolean> = _silentTapMode.asStateFlow()

    private val _muteTapFeedback = MutableStateFlow(runtimePrefs.isMuteTapFeedback())
    val muteTapFeedback: StateFlow<Boolean> = _muteTapFeedback.asStateFlow()

    private val _smartRules = MutableStateFlow(runtimePrefs.getAllSmartRules())
    val smartRules: StateFlow<Map<String, TagSmartRule>> = _smartRules.asStateFlow()

    // --- Cloud Synced Firestore Streams (Two-Tier Cancellation-Safe Flow Unwrapping) ---
    val routinesState: StateFlow<CloudListState<RoutineDocument>> = repository.observeRoutines()
        .map<List<RoutineDocument>, CloudListState<RoutineDocument>> { CloudListState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val root = fsError ?: error
            emit(CloudListState.Error(root.message ?: "Failed to sync routines from Firestore"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), CloudListState.Loading)

    val tagsState: StateFlow<CloudListState<NfcTagDocument>> = repository.observeTags()
        .map<List<NfcTagDocument>, CloudListState<NfcTagDocument>> { CloudListState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val root = fsError ?: error
            emit(CloudListState.Error(root.message ?: "Failed to sync NTAG215 catalog"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), CloudListState.Loading)

    val logsState: StateFlow<CloudListState<ExecutionLogDocument>> = repository.observeExecutionLogs()
        .map<List<ExecutionLogDocument>, CloudListState<ExecutionLogDocument>> { CloudListState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val root = fsError ?: error
            emit(CloudListState.Error(root.message ?: "Failed to load execution logs"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), CloudListState.Loading)

    // --- Writer & Custom JSON Editor State ---
    private val _writerState = MutableStateFlow(WriterDraftState())
    val writerState: StateFlow<WriterDraftState> = _writerState.asStateFlow()

    // --- NFC Armed & Inspection State ---
    private val _armedMode = MutableStateFlow<NfcArmedMode>(NfcArmedMode.Idle)
    val armedMode: StateFlow<NfcArmedMode> = _armedMode.asStateFlow()

    private val _lastNfcResult = MutableStateFlow<Ntag215OperationResult?>(null)
    val lastNfcResult: StateFlow<Ntag215OperationResult?> = _lastNfcResult.asStateFlow()

    private val _latestInspection = MutableStateFlow<Ntag215Inspection?>(null)
    val latestInspection: StateFlow<Ntag215Inspection?> = _latestInspection.asStateFlow()

    private val _executionReport = MutableStateFlow<RoutineExecutionReport?>(null)
    val executionReport: StateFlow<RoutineExecutionReport?> = _executionReport.asStateFlow()

    private val _isExecuting = MutableStateFlow(false)
    val isExecuting: StateFlow<Boolean> = _isExecuting.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _diagnosisText = MutableStateFlow<String?>(null)
    val diagnosisText: StateFlow<String?> = _diagnosisText.asStateFlow()

    private val _isDiagnosing = MutableStateFlow(false)
    val isDiagnosing: StateFlow<Boolean> = _isDiagnosing.asStateFlow()

    private var lastExecutedPlan: LastExecutedPlan? = null

    data class PendingTagTrustPrompt(
        val tagUid: String,
        val rawPayload: String,
        val routineName: String,
        val routineId: String?,
        val actionsToPreview: List<RoutineActionData>,
        val actionsToRun: List<RoutineActionData>,
        val fromExternalLaunch: Boolean
    )

    private val _pendingTagTrust = MutableStateFlow<PendingTagTrustPrompt?>(null)
    val pendingTagTrust: StateFlow<PendingTagTrustPrompt?> = _pendingTagTrust.asStateFlow()

    private data class LastExecutedPlan(
        val routineName: String,
        val actions: List<RoutineActionData>,
        val routineId: String?,
        val tagUid: String?,
        val source: TriggerSource
    )

    // --- Gemini Multi-turn Chat State ---
    private val chatHistory = mutableListOf<Content>()
    private var nextChatId = 2L
    private val _chatState = MutableStateFlow(AiChatUiState())
    val chatState: StateFlow<AiChatUiState> = _chatState.asStateFlow()

    init {
        recomputeDraftValidation()
    }

    fun setSilentTapMode(enabled: Boolean) {
        runtimePrefs.setSilentTapMode(enabled)
        _silentTapMode.value = enabled
        DebugLogStore.i(LogCategory.APP, "Silent Background Tap Mode set to $enabled")
        _snackbarMessage.value = if (enabled) {
            "Background Tap ON — stickers run invisibly without opening TapNC"
        } else {
            "Background Tap OFF — stickers open TapNC with full report"
        }
    }

    fun setMuteTapFeedback(enabled: Boolean) {
        runtimePrefs.setMuteTapFeedback(enabled)
        _muteTapFeedback.value = enabled
        DebugLogStore.i(LogCategory.APP, "Quiet Tap (mute sound/vibration) set to $enabled")
        _snackbarMessage.value = if (enabled) {
            "Quiet Tap ON — app vibration & in-app NFC chime muted"
        } else {
            "Quiet Tap OFF — haptic buzz & NFC sound enabled"
        }
    }

    fun dismissPendingTagTrust() {
        _pendingTagTrust.value = null
    }

    fun confirmPendingTagTrust(trustAlways: Boolean, onSilentComplete: () -> Unit = {}) {
        val pending = _pendingTagTrust.value ?: return
        _pendingTagTrust.value = null
        if (trustAlways) {
            runtimePrefs.trustGuestTag(pending.tagUid, pending.rawPayload)
        }
        viewModelScope.launch {
            repository.recordTagTapped(pending.tagUid)
            val silent = _silentTapMode.value
            val report = runActionsAndLog(
                routineName = pending.routineName,
                actions = pending.actionsToRun,
                routineId = pending.routineId,
                tagUid = pending.tagUid,
                source = TriggerSource.NFC_TAP,
                showModalReport = !silent
            )
            val ok = report.status != ExecutionStatus.FAILED
            vibrateTapFeedback(if (ok) HapticPattern.SUCCESS else HapticPattern.FAILURE)
            if (silent) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        appContext,
                        "TapNC • ${report.routineName}: ${report.summary}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                if (pending.fromExternalLaunch && ok) {
                    withContext(Dispatchers.Main) { onSilentComplete() }
                }
            }
        }
    }

    fun saveTagSmartRule(rule: TagSmartRule) {
        runtimePrefs.saveSmartRule(rule)
        _smartRules.value = runtimePrefs.getAllSmartRules()
        DebugLogStore.i(
            LogCategory.APP,
            "Saved smart rule for tag ${rule.tagUid}",
            "mode=${rule.mode.name}, primary=${rule.primaryRoutineId}, secondary=${rule.secondaryRoutineId}"
        )
        _snackbarMessage.value = if (rule.mode == TagBehaviorMode.STANDARD) {
            "Cleared smart rule for ${rule.tagUid}"
        } else {
            "Saved ${rule.mode.displayLabel} rule for tag ${rule.tagUid}"
        }
    }

    fun clearTagSmartRule(tagUid: String) {
        runtimePrefs.clearSmartRule(tagUid)
        _smartRules.value = runtimePrefs.getAllSmartRules()
        _snackbarMessage.value = "Smart rule cleared for $tagUid"
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun dismissLastNfcResult() {
        _lastNfcResult.value = null
        _diagnosisText.value = null
    }

    fun dismissExecutionReport() {
        _executionReport.value = null
    }

    // --- Writer State Mutations ---
    fun updateRoutineMeta(name: String? = null, room: String? = null, description: String? = null, iconKey: String? = null) {
        _writerState.update { current ->
            val updated = current.copy(
                routineName = name ?: current.routineName,
                room = room ?: current.room,
                description = description ?: current.description,
                iconKey = iconKey ?: current.iconKey
            )
            syncAndValidate(updated)
        }
    }

    fun addActionStep(action: RoutineActionData, isSecondary: Boolean = false) {
        _writerState.update { current ->
            val updated = if (isSecondary) {
                current.copy(
                    secondaryActions = (current.secondaryActions + action).take(8),
                    rawJsonMode = false
                )
            } else {
                current.copy(
                    actions = (current.actions + action).take(12),
                    rawJsonMode = false
                )
            }
            syncAndValidate(updated)
        }
    }

    fun removeActionStep(index: Int, isSecondary: Boolean = false) {
        _writerState.update { current ->
            if (isSecondary) {
                if (index !in current.secondaryActions.indices) return@update current
                val mutable = current.secondaryActions.toMutableList().apply { removeAt(index) }
                syncAndValidate(current.copy(secondaryActions = mutable))
            } else {
                if (index !in current.actions.indices) return@update current
                val mutable = current.actions.toMutableList().apply { removeAt(index) }
                syncAndValidate(current.copy(actions = mutable))
            }
        }
    }

    fun setBehaviorMode(mode: TagBehaviorMode) {
        _writerState.update { current ->
            syncAndValidate(current.copy(behaviorMode = mode, rawJsonMode = false))
        }
    }

    fun setScheduleWindow(startHour: Int, endHour: Int) {
        _writerState.update { current ->
            syncAndValidate(
                current.copy(
                    scheduleStartHour = startHour.coerceIn(0, 23),
                    scheduleEndHour = endHour.coerceIn(0, 23),
                    rawJsonMode = false
                )
            )
        }
    }

    fun applySmartLightPreset(
        preset: BuiltPresetPair,
        enableTogglePair: Boolean,
        appendToExisting: Boolean = false
    ) {
        _writerState.update { current ->
            val next = if (enableTogglePair && preset.secondaryAction != null) {
                val nextPrimary = if (appendToExisting) {
                    (current.actions + preset.primaryAction).take(12)
                } else {
                    listOf(preset.primaryAction)
                }
                val nextSecondary = if (appendToExisting) {
                    (current.secondaryActions + preset.secondaryAction).take(8)
                } else {
                    listOf(preset.secondaryAction)
                }
                current.copy(
                    routineName = if (current.routineName == "Goodnight Home") preset.primaryAction.label else current.routineName,
                    behaviorMode = TagBehaviorMode.TOGGLE,
                    actions = nextPrimary,
                    secondaryActions = nextSecondary,
                    rawJsonMode = false,
                    aiStatusMessage = if (appendToExisting) {
                        "Added ${preset.primaryAction.label} to Toggle scene (${nextPrimary.size} steps)"
                    } else {
                        "Ready: On ↔ Off Toggle (${preset.primaryAction.label} / ${preset.secondaryAction.label})"
                    }
                )
            } else {
                val nextPrimary = if (appendToExisting) {
                    (current.actions + preset.primaryAction).take(12)
                } else {
                    listOf(preset.primaryAction)
                }
                current.copy(
                    routineName = if (current.routineName == "Goodnight Home") preset.primaryAction.label else current.routineName,
                    behaviorMode = if (appendToExisting) current.behaviorMode else TagBehaviorMode.STANDARD,
                    actions = nextPrimary,
                    secondaryActions = if (appendToExisting) current.secondaryActions else emptyList(),
                    rawJsonMode = false,
                    aiStatusMessage = if (appendToExisting) {
                        "Added ${preset.primaryAction.label} (${nextPrimary.size} steps on this tag)"
                    } else {
                        "Ready: ${preset.primaryAction.label}"
                    }
                )
            }
            syncAndValidate(next)
        }
    }

    suspend fun testSingleAction(action: RoutineActionData): com.example.automation.StepExecutionResult {
        return executor.executeSingleAction(action)
    }

    fun setRawJsonMode(rawMode: Boolean) {
        _writerState.update { current ->
            val next = current.copy(rawJsonMode = rawMode)
            if (!rawMode) {
                val parsed = Ntag215PayloadCodec.parseRoutineJson(current.rawJsonText)
                if (parsed != null && !parsed.customGenericJson) {
                    syncAndValidate(
                        next.copy(
                            routineName = parsed.routineName,
                            actions = parsed.actions,
                            secondaryActions = parsed.secondaryActions,
                            behaviorMode = parsed.behaviorMode,
                            scheduleStartHour = parsed.scheduleStartHour,
                            scheduleEndHour = parsed.scheduleEndHour
                        )
                    )
                } else {
                    syncAndValidate(next)
                }
            } else {
                syncAndValidate(next)
            }
        }
    }

    fun updateRawJsonText(text: String) {
        _writerState.update { current ->
            val validation = Ntag215PayloadCodec.validateJsonPayload(
                rawJson = text,
                includeAar = current.includeAar,
                aarPackageName = appPackageName
            )
            current.copy(
                rawJsonMode = true,
                rawJsonText = text,
                validation = validation,
                aiErrorMessage = null
            )
        }
    }

    fun setCompatibilityMode(mode: TagCompatibilityMode) {
        _writerState.update { current ->
            val next = current.copy(
                compatibilityMode = mode,
                includeAar = if (mode == TagCompatibilityMode.TAPFLOW_ANDROID) true else current.includeAar,
                rawJsonMode = if (mode == TagCompatibilityMode.UNIVERSAL_WEB_LINK) false else current.rawJsonMode
            )
            syncAndValidate(next)
        }
    }

    fun setIncludeAar(include: Boolean) {
        _writerState.update { current ->
            syncAndValidate(current.copy(includeAar = include))
        }
    }

    fun setLockMode(mode: TagLockMode) {
        _writerState.update { current ->
            current.copy(
                lockMode = mode,
                permanentLockConfirmed = if (mode == TagLockMode.PERMANENT_READ_ONLY) false else current.permanentLockConfirmed
            )
        }
    }

    fun setPermanentLockConfirmed(confirmed: Boolean) {
        _writerState.update { it.copy(permanentLockConfirmed = confirmed) }
    }

    fun updatePasswords(newPassword: String? = null, unlockPassword: String? = null) {
        _writerState.update { current ->
            current.copy(
                newPassword = (newPassword ?: current.newPassword).take(4),
                unlockPassword = (unlockPassword ?: current.unlockPassword).take(4)
            )
        }
    }

    fun loadRoutineIntoWriter(routine: RoutineDocument) {
        _writerState.update { current ->
            val parsedActions = routine.parsedActions()
            val rawText = if (routine.compactJson.isNotBlank() && routine.compactJson != "{}") {
                routine.compactJson
            } else {
                Ntag215PayloadCodec.buildCompactRoutineJson(routine.name, parsedActions, routine.id)
            }
            val parsedPayload = Ntag215PayloadCodec.parseRoutineJson(rawText)
            val validation = Ntag215PayloadCodec.validateJsonPayload(
                rawJson = rawText,
                includeAar = current.includeAar,
                aarPackageName = appPackageName
            )
            current.copy(
                editingRoutineId = routine.id,
                routineName = routine.name,
                room = routine.room,
                iconKey = routine.iconKey,
                description = routine.description,
                behaviorMode = parsedPayload?.behaviorMode ?: TagBehaviorMode.STANDARD,
                scheduleStartHour = parsedPayload?.scheduleStartHour ?: 21,
                scheduleEndHour = parsedPayload?.scheduleEndHour ?: 6,
                actions = parsedPayload?.actions?.takeIf { it.isNotEmpty() } ?: parsedActions,
                secondaryActions = parsedPayload?.secondaryActions.orEmpty(),
                rawJsonMode = parsedActions.isEmpty(),
                rawJsonText = rawText,
                validation = validation,
                aiStatusMessage = "Loaded '${routine.name}' into Writer (${validation.totalNdefBytes}B)",
                aiErrorMessage = null
            )
        }
    }

    fun loadRawJsonIntoWriter(jsonText: String, label: String = "Custom AI Payload") {
        val parsed = Ntag215PayloadCodec.parseRoutineJson(jsonText)
        _writerState.update { current ->
            val next = if (parsed != null && !parsed.customGenericJson) {
                current.copy(
                    editingRoutineId = null,
                    routineName = parsed.routineName,
                    behaviorMode = parsed.behaviorMode,
                    scheduleStartHour = parsed.scheduleStartHour,
                    scheduleEndHour = parsed.scheduleEndHour,
                    actions = parsed.actions,
                    secondaryActions = parsed.secondaryActions,
                    rawJsonMode = true,
                    rawJsonText = jsonText.trim(),
                    aiStatusMessage = "Loaded JSON into Writer",
                    aiErrorMessage = null
                )
            } else {
                current.copy(
                    editingRoutineId = null,
                    routineName = label,
                    rawJsonMode = true,
                    rawJsonText = jsonText.trim(),
                    aiStatusMessage = "Loaded custom JSON into Writer",
                    aiErrorMessage = null
                )
            }
            val validation = Ntag215PayloadCodec.validateJsonPayload(
                rawJson = next.rawJsonText,
                includeAar = next.includeAar,
                aarPackageName = appPackageName
            )
            next.copy(validation = validation)
        }
    }

    private fun recomputeDraftValidation() {
        _writerState.update { syncAndValidate(it) }
    }

    private fun syncAndValidate(state: WriterDraftState): WriterDraftState {
        val json = if (state.rawJsonMode && state.rawJsonText.isNotBlank()) {
            state.rawJsonText
        } else {
            Ntag215PayloadCodec.buildCompactRoutineJson(
                routineName = state.routineName,
                actions = state.actions,
                routineId = state.editingRoutineId,
                behaviorMode = state.behaviorMode,
                secondaryActions = state.secondaryActions,
                scheduleStartHour = state.scheduleStartHour,
                scheduleEndHour = state.scheduleEndHour
            )
        }

        if (state.compatibilityMode == TagCompatibilityMode.UNIVERSAL_WEB_LINK) {
            val (candidateUrl, issueMsg) = resolveUniversalWebLinkCandidate(state.actions)
            val validation = if (candidateUrl != null && issueMsg == null) {
                Ntag215PayloadCodec.validateUniversalUriPayload(url = candidateUrl)
            } else {
                PayloadValidationResult(
                    validJson = false,
                    withinCapacity = true,
                    minifiedJson = candidateUrl ?: "",
                    jsonPayloadBytes = 0,
                    mimeHeaderBytes = 0,
                    aarBytes = 0,
                    tlvOverheadBytes = 0,
                    totalNdefBytes = 0,
                    errorCode = com.example.nfc.Ntag215ErrorCode.UNIVERSAL_URI_UNSUPPORTED,
                    errorMessage = issueMsg
                        ?: "Add an IFTTT Webhook or GET URL (or switch to Android TapNC mode)."
                )
            }
            return state.copy(
                rawJsonText = json,
                universalUriCandidate = candidateUrl,
                universalUriIssue = issueMsg,
                validation = validation
            )
        }

        val validation = Ntag215PayloadCodec.validateJsonPayload(
            rawJson = json,
            includeAar = state.includeAar,
            aarPackageName = appPackageName
        )
        return state.copy(
            rawJsonText = json,
            universalUriCandidate = null,
            universalUriIssue = null,
            validation = validation
        )
    }

    private fun resolveUniversalWebLinkCandidate(actions: List<RoutineActionData>): Pair<String?, String?> {
        if (actions.isEmpty()) {
            return null to "Add an IFTTT Webhook or Shelly GET step using Light Wizard to create a zero-app web link tag."
        }
        val getCompatible = actions.firstOrNull { act ->
            val url = act.target.trim()
            val lower = url.lowercase()
            val isHttp = lower.startsWith("https://") || lower.startsWith("http://")
            if (!isHttp) return@firstOrNull false
            val isIfttt = lower.contains("maker.ifttt.com/trigger/")
            val isGet = act.method.equals("GET", ignoreCase = true) || (isIfttt && act.payload.isBlank())
            isGet
        }
        if (getCompatible != null) {
            val url = getCompatible.target.trim()
            val secErr = RoutineExecutor.validateWebhookUrl(url)
            if (secErr != null) return null to secErr
            return url to null
        }

        val hasLocalSmartBulb = actions.any { act ->
            val t = act.target.trim().lowercase()
            t.startsWith("kasa://") || t.startsWith("tapo://")
        }
        if (hasLocalSmartBulb) {
            return null to "Direct Kasa & Tapo Wi-Fi lights use encrypted local packets that a phone's built-in browser can't send. For other Android phones, use 'Android (TapNC)' (Guest Mode needs no sign-in). For iPhones or zero-app taps, open Light Wizard and pick IFTTT Webhook (linked to Kasa, Tapo, or Aqara)."
        }

        return null to "Your current steps use a POST JSON body or app action that a phone browser can't open directly. Use 'Android (TapNC)' mode, or add an IFTTT Webhook / Shelly GET step via Light Wizard."
    }

    // --- Cloud Routine Save / Delete ---
    fun saveDraftRoutineToCloud() {
        val draft = _writerState.value
        if (!draft.validation.validJson) {
            _snackbarMessage.value = "Fix JSON errors before saving to cloud."
            return
        }
        viewModelScope.launch {
            val result = if (draft.editingRoutineId != null) {
                repository.updateRoutine(
                    routineId = draft.editingRoutineId,
                    name = draft.routineName,
                    room = draft.room,
                    iconKey = draft.iconKey,
                    description = draft.description,
                    actions = draft.actions,
                    compactJson = draft.validation.minifiedJson,
                    estimatedBytes = draft.validation.totalNdefBytes
                ).map { draft.editingRoutineId }
            } else {
                repository.createRoutine(
                    name = draft.routineName,
                    room = draft.room,
                    iconKey = draft.iconKey,
                    description = draft.description,
                    actions = draft.actions,
                    compactJson = draft.validation.minifiedJson,
                    estimatedBytes = draft.validation.totalNdefBytes
                )
            }
            result.onSuccess { savedId ->
                _writerState.update { it.copy(editingRoutineId = savedId) }
                _snackbarMessage.value = "Routine '${draft.routineName}' synced to cloud."
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Failed to save routine."
            }
        }
    }

    fun deleteRoutine(routineId: String) {
        viewModelScope.launch {
            repository.deleteRoutine(routineId)
                .onSuccess { _snackbarMessage.value = "Routine deleted." }
                .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Delete failed." }
        }
    }

    fun deleteTagRecord(tagId: String) {
        viewModelScope.launch {
            repository.deleteTagRecord(tagId)
                .onSuccess { _snackbarMessage.value = "Tag removed from catalog." }
                .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Delete failed." }
        }
    }

    // --- NFC Arming & Hardware Dispatch ---
    fun armWriteFromDraft() {
        val draft = _writerState.value
        if (!draft.validation.canWrite) {
            _snackbarMessage.value = draft.validation.errorMessage ?: "Payload invalid or exceeds 504 bytes."
            return
        }
        if (draft.lockMode == TagLockMode.PERMANENT_READ_ONLY && !draft.permanentLockConfirmed) {
            _snackbarMessage.value = "Confirm permanent read-only lock warning before arming write."
            return
        }
        if (draft.lockMode == TagLockMode.PASSWORD_PROTECT &&
            Ntag215PayloadCodec.validateNtag215Password(draft.newPassword) == null
        ) {
            _snackbarMessage.value = "Enter an exact 4-character ASCII password for NTAG215 protection."
            return
        }

        val isUniversalLink = draft.compatibilityMode == TagCompatibilityMode.UNIVERSAL_WEB_LINK
        val req = Ntag215WriteRequest(
            rawJson = draft.validation.minifiedJson,
            universalUri = if (isUniversalLink) draft.universalUriCandidate else null,
            includeAar = if (isUniversalLink) false else draft.includeAar,
            aarPackageName = appPackageName,
            lockMode = draft.lockMode,
            newPassword = draft.newPassword,
            unlockPassword = draft.unlockPassword,
            label = draft.routineName.ifBlank { "NTAG215 Tag" },
            room = draft.room,
            routineId = draft.editingRoutineId
        )
        DebugLogStore.i(
            LogCategory.NFC,
            "Armed NTAG215 Write Mode (${draft.validation.totalNdefBytes}/${Ntag215Constants.NTAG215_USABLE_NDEF_BYTES}B, mode=${draft.compatibilityMode}, lock=${draft.lockMode})"
        )
        _armedMode.value = NfcArmedMode.ArmedWrite(req)
    }

    fun armBatchCloneFromDraft() {
        val draft = _writerState.value
        if (!draft.validation.canWrite) {
            _snackbarMessage.value = draft.validation.errorMessage ?: "Payload invalid or exceeds 504 bytes."
            return
        }
        val isUniversalLink = draft.compatibilityMode == TagCompatibilityMode.UNIVERSAL_WEB_LINK
        val req = Ntag215WriteRequest(
            rawJson = draft.validation.minifiedJson,
            universalUri = if (isUniversalLink) draft.universalUriCandidate else null,
            includeAar = if (isUniversalLink) false else draft.includeAar,
            aarPackageName = appPackageName,
            lockMode = if (draft.lockMode == TagLockMode.PERMANENT_READ_ONLY && !draft.permanentLockConfirmed) {
                TagLockMode.NONE
            } else draft.lockMode,
            newPassword = draft.newPassword,
            unlockPassword = draft.unlockPassword,
            label = draft.routineName.ifBlank { "Cloned Tag" },
            room = draft.room,
            routineId = draft.editingRoutineId
        )
        DebugLogStore.i(LogCategory.NFC, "Armed Batch Clone Mode from Writer (${draft.validation.totalNdefBytes}B)")
        _armedMode.value = NfcArmedMode.ArmedBatchClone(request = req)
    }

    fun armBatchCloneFromJson(jsonText: String, label: String) {
        val validation = Ntag215PayloadCodec.validateJsonPayload(
            rawJson = jsonText,
            includeAar = false,
            aarPackageName = appPackageName
        )
        if (!validation.canWrite) {
            _snackbarMessage.value = validation.errorMessage ?: "Cannot clone invalid or oversized JSON."
            return
        }
        val req = Ntag215WriteRequest(
            rawJson = validation.minifiedJson,
            includeAar = false,
            aarPackageName = appPackageName,
            lockMode = TagLockMode.NONE,
            label = label.ifBlank { "Cloned NTAG215" },
            room = "Cloned"
        )
        DebugLogStore.i(LogCategory.NFC, "Armed Batch Clone Mode for '$label' (${validation.totalNdefBytes}B)")
        _armedMode.value = NfcArmedMode.ArmedBatchClone(request = req)
    }

    fun armInspectMode() {
        DebugLogStore.i(LogCategory.NFC, "Armed NTAG215 Inspector Mode (135-page dump)")
        _armedMode.value = NfcArmedMode.ArmedInspect
    }

    fun armLockReadOnly(unlockPassword: String = "") {
        DebugLogStore.i(LogCategory.NFC, "Armed NTAG215 Permanent Lock Mode")
        _armedMode.value = NfcArmedMode.ArmedLockReadOnly(unlockPassword)
    }

    fun armPasswordConfig(newPassword: String?, currentPassword: String = "") {
        DebugLogStore.i(LogCategory.NFC, "Armed NTAG215 Password Config Mode (enable=${!newPassword.isNullOrBlank()})")
        _armedMode.value = NfcArmedMode.ArmedPasswordConfig(newPassword, currentPassword)
    }

    fun armEraseTag(unlockPassword: String = "") {
        DebugLogStore.i(LogCategory.NFC, "Armed NTAG215 Erase Mode")
        _armedMode.value = NfcArmedMode.ArmedErase(unlockPassword)
    }

    fun cancelArmedMode() {
        _armedMode.value = NfcArmedMode.Idle
    }

    /**
     * Called by MainActivity whenever Android delivers an NFC Tag via foreground dispatch or NDEF_DISCOVERED.
     */
    fun onNfcTagDetected(
        tag: Tag,
        fromExternalLaunch: Boolean = false,
        preReadMessage: NdefMessage? = null,
        onSilentComplete: () -> Unit = {}
    ) {
        val mode = _armedMode.value
        vibrateTapFeedback(HapticPattern.TAP_DETECTED)
        viewModelScope.launch {
            when (mode) {
                is NfcArmedMode.ArmedWrite -> {
                    val result = withContext(Dispatchers.IO) {
                        Ntag215Manager.writeJsonPayload(tag, mode.request)
                    }
                    _armedMode.value = NfcArmedMode.Idle
                    _lastNfcResult.value = result
                    if (result is Ntag215OperationResult.WriteSuccess) {
                        vibrateTapFeedback(HapticPattern.SUCCESS)
                        runtimePrefs.trustGuestTag(result.tagUid, result.minifiedJson)
                        repository.upsertTagRecord(
                            tagUid = result.tagUid,
                            label = mode.request.label,
                            room = mode.request.room,
                            routineId = mode.request.routineId,
                            chipType = result.chipType,
                            payloadJson = result.minifiedJson,
                            payloadBytes = result.bytesWritten,
                            maxCapacityBytes = result.maxCapacityBytes,
                            lockState = result.resultingLockState
                        )
                        repository.addExecutionLog(
                            routineName = mode.request.label,
                            routineId = mode.request.routineId,
                            tagUid = result.tagUid,
                            triggerSource = TriggerSource.WRITE_VERIFY,
                            status = ExecutionStatus.SUCCESS,
                            stepSummary = "Wrote & verified ${result.bytesWritten}/${result.maxCapacityBytes}B (${result.resultingLockState.displayLabel})"
                        )
                    } else {
                        vibrateTapFeedback(HapticPattern.FAILURE)
                    }
                }

                is NfcArmedMode.ArmedBatchClone -> {
                    val tappedUid = Ntag215PayloadCodec.formatUidHex(tag.id)
                    if (tappedUid in mode.clonedUids) {
                        vibrateTapFeedback(HapticPattern.FAILURE)
                        _armedMode.value = mode.copy(
                            lastStatus = "Skipped $tappedUid (already cloned) — tap the next blank NTAG215 tag"
                        )
                        return@launch
                    }
                    val result = withContext(Dispatchers.IO) {
                        Ntag215Manager.writeJsonPayload(tag, mode.request)
                    }
                    if (result is Ntag215OperationResult.WriteSuccess) {
                        vibrateTapFeedback(HapticPattern.SUCCESS)
                        runtimePrefs.trustGuestTag(result.tagUid, result.minifiedJson)
                        val updatedUids = mode.clonedUids + result.tagUid
                        _armedMode.value = mode.copy(
                            clonedUids = updatedUids,
                            lastStatus = "Cloned #${updatedUids.size}: ${result.tagUid} (${result.bytesWritten}B verified)"
                        )
                        repository.upsertTagRecord(
                            tagUid = result.tagUid,
                            label = "${mode.request.label} #${updatedUids.size}",
                            room = mode.request.room,
                            routineId = mode.request.routineId,
                            chipType = result.chipType,
                            payloadJson = result.minifiedJson,
                            payloadBytes = result.bytesWritten,
                            maxCapacityBytes = result.maxCapacityBytes,
                            lockState = result.resultingLockState
                        )
                        repository.addExecutionLog(
                            routineName = "${mode.request.label} (Clone #${updatedUids.size})",
                            routineId = mode.request.routineId,
                            tagUid = result.tagUid,
                            triggerSource = TriggerSource.WRITE_VERIFY,
                            status = ExecutionStatus.SUCCESS,
                            stepSummary = "Batch cloned ${result.bytesWritten}/${result.maxCapacityBytes}B"
                        )
                    } else if (result is Ntag215OperationResult.Failure) {
                        vibrateTapFeedback(HapticPattern.FAILURE)
                        _armedMode.value = mode.copy(
                            lastStatus = "Failed on $tappedUid: ${result.code.title} — tap another tag or retry"
                        )
                    }
                }

                NfcArmedMode.ArmedInspect -> {
                    val result = withContext(Dispatchers.IO) {
                        Ntag215Manager.inspectTag(tag, includeMemoryDump = true)
                    }
                    _armedMode.value = NfcArmedMode.Idle
                    _lastNfcResult.value = result
                    if (result is Ntag215OperationResult.InspectSuccess) {
                        vibrateTapFeedback(HapticPattern.SUCCESS)
                        _latestInspection.value = result.inspection
                    } else {
                        vibrateTapFeedback(HapticPattern.FAILURE)
                    }
                }

                is NfcArmedMode.ArmedLockReadOnly -> {
                    val result = withContext(Dispatchers.IO) {
                        Ntag215Manager.lockTagReadOnly(tag, mode.unlockPassword)
                    }
                    _armedMode.value = NfcArmedMode.Idle
                    _lastNfcResult.value = result
                    if (result is Ntag215OperationResult.SecuritySuccess) {
                        vibrateTapFeedback(HapticPattern.SUCCESS)
                        _latestInspection.update { current ->
                            if (current?.tagUid == result.tagUid) {
                                current.copy(writable = false, lockState = TagLockState.PERMANENTLY_LOCKED)
                            } else current
                        }
                    } else {
                        vibrateTapFeedback(HapticPattern.FAILURE)
                    }
                }

                is NfcArmedMode.ArmedPasswordConfig -> {
                    val result = withContext(Dispatchers.IO) {
                        Ntag215Manager.configureTagPassword(tag, mode.newPassword, mode.currentPassword)
                    }
                    _armedMode.value = NfcArmedMode.Idle
                    _lastNfcResult.value = result
                    if (result is Ntag215OperationResult.SecuritySuccess) {
                        vibrateTapFeedback(HapticPattern.SUCCESS)
                        _latestInspection.update { current ->
                            if (current?.tagUid == result.tagUid) {
                                current.copy(lockState = result.newLockState)
                            } else current
                        }
                    } else {
                        vibrateTapFeedback(HapticPattern.FAILURE)
                    }
                }

                is NfcArmedMode.ArmedErase -> {
                    val result = withContext(Dispatchers.IO) {
                        Ntag215Manager.eraseTag(tag, mode.unlockPassword)
                    }
                    _armedMode.value = NfcArmedMode.Idle
                    _lastNfcResult.value = result
                }

                NfcArmedMode.Idle -> {
                    // Seamless Tap-to-Trigger Automation Mode with Toggle, Time-of-Day, and Silent Execution!
                    val inspectResult = withContext(Dispatchers.IO) {
                        Ntag215Manager.inspectTag(
                            tag = tag,
                            includeMemoryDump = false,
                            preReadMessage = preReadMessage
                        )
                    }
                    if (inspectResult is Ntag215OperationResult.InspectSuccess) {
                        val inspection = inspectResult.inspection
                        _latestInspection.value = inspection
                        val parsed = inspection.parsedPayload
                        val rawPayload = inspection.decodedJson.orEmpty()
                        val silent = _silentTapMode.value

                        // Security: when tapped from outside the app, verify unrecognized/modified
                        // stickers before running if not pinned locally or in the user's catalog.
                        if (fromExternalLaunch && parsed != null && rawPayload.isNotBlank()) {
                            val hasSmartRule = runtimePrefs.getSmartRule(inspection.tagUid)
                                ?.let { it.mode != TagBehaviorMode.STANDARD } == true
                            val isPinned = runtimePrefs.isGuestTagTrusted(inspection.tagUid, rawPayload)
                            val syncedTags = (tagsState.value as? CloudListState.Success)?.items.orEmpty()
                            val expectedBytes = TagRuntimePrefs.sha256Hex(rawPayload.trim())
                                .toByteArray(java.nio.charset.StandardCharsets.US_ASCII)
                            val inCatalog = syncedTags.any { doc ->
                                doc.tagUid.equals(inspection.tagUid, ignoreCase = true) &&
                                    java.security.MessageDigest.isEqual(
                                        TagRuntimePrefs.sha256Hex(doc.payloadJson.trim())
                                            .toByteArray(java.nio.charset.StandardCharsets.US_ASCII),
                                        expectedBytes
                                    )
                            }
                            if (inCatalog && !isPinned) {
                                runtimePrefs.trustGuestTag(inspection.tagUid, rawPayload)
                            }
                            if (!hasSmartRule && !isPinned && !inCatalog) {
                                _pendingTagTrust.value = PendingTagTrustPrompt(
                                    tagUid = inspection.tagUid,
                                    rawPayload = rawPayload,
                                    routineName = parsed.routineName,
                                    routineId = parsed.routineId,
                                    actionsToPreview = parsed.actions + parsed.secondaryActions,
                                    actionsToRun = parsed.actions.ifEmpty { parsed.secondaryActions },
                                    fromExternalLaunch = true
                                )
                                return@launch
                            }
                        }

                        val resolved = resolveTapExecutionPlan(
                            tagUid = inspection.tagUid,
                            parsed = parsed
                        )

                        if (resolved != null) {
                            repository.recordTagTapped(inspection.tagUid)
                            val report = runActionsAndLog(
                                routineName = resolved.routineName,
                                actions = resolved.actions,
                                routineId = resolved.routineId,
                                tagUid = inspection.tagUid,
                                source = TriggerSource.NFC_TAP,
                                showModalReport = !silent
                            )
                            val ok = report.status != ExecutionStatus.FAILED
                            vibrateTapFeedback(if (ok) HapticPattern.SUCCESS else HapticPattern.FAILURE)
                            if (silent) {
                                val toastText = "TapNC • ${report.routineName}: ${report.summary}"
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(appContext, toastText, Toast.LENGTH_SHORT).show()
                                }
                                if (fromExternalLaunch) {
                                    withContext(Dispatchers.Main) { onSilentComplete() }
                                }
                            }
                        } else {
                            if (silent) {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        appContext,
                                        "TapNC • Scanned ${inspection.chipType} (no routine payload)",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            } else {
                                _lastNfcResult.value = inspectResult
                                _snackbarMessage.value = "Inspected ${inspection.chipType} (${inspection.tagUid}) — no TapNC JSON payload found."
                            }
                        }
                    } else {
                        vibrateTapFeedback(HapticPattern.FAILURE)
                        _lastNfcResult.value = inspectResult
                    }
                }
            }
        }
    }

    private data class ResolvedTapPlan(
        val routineName: String,
        val routineId: String?,
        val actions: List<RoutineActionData>
    )

    private fun resolveTapExecutionPlan(
        tagUid: String,
        parsed: com.example.nfc.ParsedRoutinePayload?
    ): ResolvedTapPlan? {
        val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val cloudRoutines = (routinesState.value as? CloudListState.Success)?.items.orEmpty()

        // 1. Per-UID Smart Rule Override (works even on already-written or permanently locked tags!)
        val rule = runtimePrefs.getSmartRule(tagUid)
        if (rule != null && rule.mode != TagBehaviorMode.STANDARD) {
            val primary = cloudRoutines.firstOrNull { it.id == rule.primaryRoutineId }
            val secondary = cloudRoutines.firstOrNull { it.id == rule.secondaryRoutineId }
            when (rule.mode) {
                TagBehaviorMode.TOGGLE -> {
                    val useSecondary = runtimePrefs.consumeAndFlipToggleState(tagUid)
                    val chosen = if (useSecondary) secondary ?: primary else primary ?: secondary
                    if (chosen != null) {
                        val suffix = if (useSecondary) "Toggle B" else "Toggle A"
                        DebugLogStore.i(LogCategory.EXECUTOR, "Resolved UID Toggle rule ($suffix) -> '${chosen.name}'", "tagUid=$tagUid")
                        return ResolvedTapPlan("${chosen.name} ($suffix)", chosen.id, chosen.parsedActions())
                    }
                }
                TagBehaviorMode.TIME_OF_DAY -> {
                    val inWindow = TagRuntimePrefs.isHourInWindow(currentHour, rule.startHour, rule.endHour)
                    val chosen = if (inWindow) primary ?: secondary else secondary ?: primary
                    if (chosen != null) {
                        val suffix = if (inWindow) "${rule.startHour}:00–${rule.endHour}:00" else "Alt Hours"
                        DebugLogStore.i(LogCategory.EXECUTOR, "Resolved UID Time-of-Day rule ($suffix, hour=$currentHour) -> '${chosen.name}'", "tagUid=$tagUid")
                        return ResolvedTapPlan("${chosen.name} ($suffix)", chosen.id, chosen.parsedActions())
                    }
                }
                TagBehaviorMode.STANDARD -> Unit
            }
        }

        // 2. Embedded Toggle / Time-of-Day payload stored directly on the NTAG215 tag JSON
        if (parsed == null) return null
        return when (parsed.behaviorMode) {
            TagBehaviorMode.TOGGLE -> {
                if (parsed.secondaryActions.isEmpty()) {
                    ResolvedTapPlan(parsed.routineName, parsed.routineId, parsed.actions)
                } else {
                    val useSecondary = runtimePrefs.consumeAndFlipToggleState(tagUid)
                    val chosenActions = if (useSecondary) parsed.secondaryActions else parsed.actions
                    val labelSuffix = if (useSecondary) "Toggle B" else "Toggle A"
                    DebugLogStore.i(LogCategory.EXECUTOR, "Resolved embedded Toggle ($labelSuffix) on '$tagUid'")
                    ResolvedTapPlan("${parsed.routineName} ($labelSuffix)", parsed.routineId, chosenActions)
                }
            }
            TagBehaviorMode.TIME_OF_DAY -> {
                if (parsed.secondaryActions.isEmpty()) {
                    ResolvedTapPlan(parsed.routineName, parsed.routineId, parsed.actions)
                } else {
                    val inWindow = TagRuntimePrefs.isHourInWindow(
                        currentHour = currentHour,
                        startHour = parsed.scheduleStartHour,
                        endHour = parsed.scheduleEndHour
                    )
                    val chosenActions = if (inWindow) parsed.actions else parsed.secondaryActions
                    val labelSuffix = if (inWindow) "${parsed.scheduleStartHour}:00–${parsed.scheduleEndHour}:00" else "Alt Hours"
                    DebugLogStore.i(LogCategory.EXECUTOR, "Resolved embedded Time-of-Day ($labelSuffix, hour=$currentHour) on '$tagUid'")
                    ResolvedTapPlan("${parsed.routineName} ($labelSuffix)", parsed.routineId, chosenActions)
                }
            }
            TagBehaviorMode.STANDARD -> {
                ResolvedTapPlan(parsed.routineName, parsed.routineId, parsed.actions)
            }
        }
    }

    fun executeCloudRoutineManually(routine: RoutineDocument) {
        viewModelScope.launch {
            runActionsAndLog(
                routineName = routine.name,
                actions = routine.parsedActions(),
                routineId = routine.id,
                tagUid = null,
                source = TriggerSource.MANUAL_RUN,
                showModalReport = true
            )
        }
    }

    fun retryLastExecution() {
        val plan = lastExecutedPlan ?: return
        viewModelScope.launch {
            runActionsAndLog(
                routineName = plan.routineName,
                actions = plan.actions,
                routineId = plan.routineId,
                tagUid = plan.tagUid,
                source = plan.source,
                showModalReport = true
            )
        }
    }

    private suspend fun runActionsAndLog(
        routineName: String,
        actions: List<RoutineActionData>,
        routineId: String?,
        tagUid: String?,
        source: TriggerSource,
        showModalReport: Boolean = true
    ): RoutineExecutionReport {
        lastExecutedPlan = LastExecutedPlan(routineName, actions, routineId, tagUid, source)
        _isExecuting.value = true
        return try {
            val report = executor.executeRoutine(
                routineName = routineName,
                actions = actions,
                routineId = routineId,
                tagUid = tagUid
            )
            if (showModalReport) {
                _executionReport.value = report
            }
            if (!routineId.isNullOrBlank()) {
                repository.recordRoutineTriggered(routineId)
            }
            repository.addExecutionLog(
                routineName = report.routineName,
                routineId = report.routineId,
                tagUid = report.tagUid,
                triggerSource = source,
                status = report.status,
                stepSummary = report.summary,
                errorDetail = report.errorDetail
            )
            report
        } finally {
            _isExecuting.value = false
        }
    }

    // --- Gemini AI Routine Builder & Low-Latency Tools ---
    fun generateRoutineWithGemini(prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _writerState.update { it.copy(aiBusy = true, aiErrorMessage = null, aiStatusMessage = "Gemini is designing your routine...") }
            try {
                val draft = geminiService.generateRoutineDraft(prompt)
                _writerState.update { current ->
                    val next = current.copy(
                        editingRoutineId = null,
                        routineName = draft.name,
                        room = draft.room,
                        iconKey = draft.iconKey,
                        description = draft.description,
                        behaviorMode = TagBehaviorMode.STANDARD,
                        actions = draft.actions,
                        secondaryActions = emptyList(),
                        rawJsonMode = false,
                        rawJsonText = draft.compactJson,
                        aiBusy = false,
                        aiStatusMessage = "Generated '${draft.name}' (${draft.actions.size} actions)",
                        aiErrorMessage = null
                    )
                    syncAndValidate(next)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogStore.e(LogCategory.AI, "Gemini routine generation failed", throwable = e)
                _writerState.update {
                    it.copy(
                        aiBusy = false,
                        aiStatusMessage = null,
                        aiErrorMessage = e.localizedMessage ?: "AI generation failed. Check network or App Check."
                    )
                }
            }
        }
    }

    fun optimizeCurrentJsonLowLatency() {
        val current = _writerState.value
        if (current.rawJsonText.isBlank()) return
        viewModelScope.launch {
            _writerState.update { it.copy(aiBusy = true, aiErrorMessage = null, aiStatusMessage = "Fast-optimizing JSON with Flash-Lite...") }
            try {
                val result = geminiService.optimizeJsonLowLatency(
                    rawJson = current.rawJsonText,
                    currentNdefBytes = current.validation.totalNdefBytes
                )
                val validation = Ntag215PayloadCodec.validateJsonPayload(
                    rawJson = result.optimizedJson,
                    includeAar = current.includeAar,
                    aarPackageName = appPackageName
                )
                _writerState.update {
                    it.copy(
                        rawJsonMode = true,
                        rawJsonText = result.optimizedJson,
                        validation = validation,
                        aiBusy = false,
                        aiStatusMessage = "Optimized in ${result.latencyMs}ms: ${result.explanation}",
                        aiErrorMessage = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogStore.e(LogCategory.AI, "Low-latency JSON optimize failed", throwable = e)
                _writerState.update {
                    it.copy(
                        aiBusy = false,
                        aiStatusMessage = null,
                        aiErrorMessage = e.localizedMessage ?: "Fast optimization failed."
                    )
                }
            }
        }
    }

    fun diagnoseFailureLowLatency(failure: Ntag215OperationResult.Failure) {
        viewModelScope.launch {
            _isDiagnosing.value = true
            _diagnosisText.value = null
            try {
                val (advice, ms) = geminiService.diagnoseErrorLowLatency(
                    "Code: ${failure.code.name} (${failure.code.title}). Detail: ${failure.technicalDetail}. TagUID: ${failure.tagUid ?: "unknown"}"
                )
                _diagnosisText.value = "$advice (${ms}ms)"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogStore.e(LogCategory.AI, "Low-latency error diagnosis failed", throwable = e)
                _diagnosisText.value = "AI diagnosis unavailable: ${e.localizedMessage ?: "Network error"}"
            } finally {
                _isDiagnosing.value = false
            }
        }
    }

    // --- Gemini Multi-Turn Streaming Chatbot ---
    fun sendChatPrompt(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || _chatState.value.sending) return

        val userMsgId = nextChatId++
        val assistantMsgId = nextChatId++

        _chatState.update { state ->
            state.copy(
                messages = state.messages +
                    ChatUiMessage(id = userMsgId, fromUser = true, text = clean) +
                    ChatUiMessage(id = assistantMsgId, fromUser = false, text = "", streaming = true),
                sending = true,
                error = null
            )
        }

        viewModelScope.launch {
            try {
                val reply = geminiService.sendChatMessageStream(
                    history = chatHistory.toList(),
                    userMessage = clean,
                    onPartialText = { partial ->
                        _chatState.update { state ->
                            state.copy(
                                messages = state.messages.map { msg ->
                                    if (msg.id == assistantMsgId) msg.copy(text = partial, streaming = true)
                                    else msg
                                }
                            )
                        }
                    }
                )

                if (reply.isNotBlank()) {
                    chatHistory.add(content("user") { text(clean) })
                    chatHistory.add(content("model") { text(reply) })
                    val extractedJson = extractFirstJsonObjectFromMarkdown(reply)
                    _chatState.update { state ->
                        state.copy(
                            messages = state.messages.map { msg ->
                                if (msg.id == assistantMsgId) {
                                    msg.copy(text = reply, extractedJson = extractedJson, streaming = false)
                                } else msg
                            },
                            sending = false
                        )
                    }
                } else {
                    _chatState.update { state ->
                        state.copy(
                            messages = state.messages.filterNot { it.id == assistantMsgId },
                            sending = false,
                            error = "Gemini returned an empty reply."
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLogStore.e(LogCategory.AI, "Gemini chat turn failed", throwable = e)
                _chatState.update { state ->
                    state.copy(
                        messages = state.messages.filterNot { it.id == assistantMsgId },
                        sending = false,
                        error = e.localizedMessage ?: "Assistant request failed. Please try again."
                    )
                }
            }
        }
    }

    private fun extractFirstJsonObjectFromMarkdown(text: String): String? {
        val codeBlockRegex = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```")
        val match = codeBlockRegex.find(text)
        val candidate = match?.groupValues?.getOrNull(1)?.trim() ?: return null
        return if (Ntag215PayloadCodec.validateJsonPayload(candidate).validJson) candidate else null
    }

    private enum class HapticPattern { TAP_DETECTED, SUCCESS, FAILURE }

    private fun vibrateTapFeedback(pattern: HapticPattern = HapticPattern.TAP_DETECTED) {
        if (_muteTapFeedback.value) return
        try {
            val timings = when (pattern) {
                HapticPattern.TAP_DETECTED -> longArrayOf(0L, 35L)
                HapticPattern.SUCCESS -> longArrayOf(0L, 45L, 55L, 70L)
                HapticPattern.FAILURE -> longArrayOf(0L, 35L, 45L, 35L, 45L, 35L)
            }
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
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
