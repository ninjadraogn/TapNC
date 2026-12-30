package com.example

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import android.widget.Toast
import com.example.automation.RoutineExecutionReport
import com.example.automation.RoutineExecutor
import com.example.automation.SavedSmartDevice
import com.example.automation.TagBehaviorMode
import com.example.automation.TagRuntimePrefs
import com.example.data.ExecutionStatus
import com.example.data.LocalTapFlowRepository
import com.example.data.RoutineActionData
import com.example.data.TapFlowDataStore
import com.example.data.TapFlowRepository
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.firebase.FirebaseAvailability
import com.example.firebase.configureAppCheck
import com.example.firebase.signOut
import com.example.nfc.Ntag215Manager
import com.example.nfc.Ntag215OperationResult
import com.example.ui.CloudListState
import com.example.ui.TapFlowViewModel
import com.example.ui.components.AmbientConsoleBackdrop
import com.example.ui.components.NfcHardwareStatus
import com.example.ui.components.TapFlowQuickGuideDialog
import com.example.ui.screens.AiAndStorageSettingsDialog
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DebugLogBottomSheet
import com.example.ui.screens.ExecutionReportDialog
import com.example.ui.screens.GuestTagTrustDialog
import com.example.ui.screens.InspectorScreen
import com.example.ui.screens.JsonSchemaValidatorSheet
import com.example.ui.screens.NfcArmedDialog
import com.example.ui.screens.NfcResultDialog
import com.example.ui.screens.RoutinesScreen
import com.example.ui.screens.WriteTagScreen
import com.example.ui.theme.TapFlowTheme
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

enum class TapFlowTab(val label: String, val icon: ImageVector) {
    ROUTINES("Home", Icons.Rounded.Home),
    WRITE("Studio", Icons.Rounded.EditNote),
    INSPECTOR("Lab", Icons.Rounded.Memory),
    ASSISTANT("AI", Icons.Rounded.AutoAwesome)
}

data class NfcTapEvent(
    val tag: Tag,
    val fromExternalLaunch: Boolean,
    val ndefMessage: NdefMessage? = null
)

private data class PendingGuestTagExecution(
    val tagUid: String,
    val rawPayload: String,
    val routineName: String,
    val actionsToPreview: List<RoutineActionData>,
    val firstRunActions: List<RoutineActionData>,
    val fromExternalLaunch: Boolean
)

class MainActivity : ComponentActivity() {

    private var nfcAdapter: NfcAdapter? = null
    private var isActivityResumed: Boolean = false
    // Buffered Channel ensures cold-launch NFC tags emitted in onCreate() BEFORE Compose subscribes
    // are queued and delivered to the first collector instead of being silently dropped.
    private val _nfcTagEvents = Channel<NfcTapEvent>(capacity = Channel.BUFFERED)
    private val nfcTagEvents: Flow<NfcTapEvent> = _nfcTagEvents.receiveAsFlow()

    private val _nfcHardwareStatus = MutableStateFlow(NfcHardwareStatus.UNAVAILABLE)
    private val nfcHardwareStatus = _nfcHardwareStatus.asStateFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI, ViewModels, or Firebase APIs.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        com.example.automation.TapNcExecutionService.ensureNotificationChannel(this)

        nfcAdapter = try {
            NfcAdapter.getDefaultAdapter(this)
        } catch (e: Exception) {
            DebugLogStore.w(LogCategory.NFC, "Failed querying default NfcAdapter", e.message)
            null
        }
        refreshNfcStatus()
        DebugLogStore.i(LogCategory.APP, "TapNC launched", "NFC status=${_nfcHardwareStatus.value}")

        extractTagFromIntent(intent)?.let { tag ->
            val ndefMsg = extractFirstNdefMessage(intent)
            DebugLogStore.i(
                LogCategory.NFC,
                "NFC Tag received via onCreate (${intent?.action})",
                "hasNdefExtra=${ndefMsg != null}"
            )
            _nfcTagEvents.trySend(NfcTapEvent(tag = tag, fromExternalLaunch = true, ndefMessage = ndefMsg))
            intent?.removeExtra(NfcAdapter.EXTRA_TAG)
        }

        setContent {
            TapFlowTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    TapFlowRootApp(
                        nfcTagEvents = nfcTagEvents,
                        nfcStatusFlow = nfcHardwareStatus,
                        onOpenNfcSettings = { openNfcSettings() },
                        onRefreshNfcReaderMode = { enableNfcReaderMode() },
                        onReturnToBackground = { moveTaskToBack(true) }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        refreshNfcStatus()
        enableNfcReaderMode()
    }

    override fun onPause() {
        isActivityResumed = false
        super.onPause()
        try {
            nfcAdapter?.disableReaderMode(this)
        } catch (_: Exception) {
        }
    }

    private fun enableNfcReaderMode() {
        val adapter = nfcAdapter ?: return
        if (!adapter.isEnabled || !isActivityResumed) return
        try {
            val muteSound = TagRuntimePrefs(applicationContext).isMuteTapFeedback()
            var flags = NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V
            if (muteSound) {
                flags = flags or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
            }
            val extras = Bundle().apply {
                putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 500)
            }
            adapter.enableReaderMode(
                this,
                { tag ->
                    DebugLogStore.i(
                        LogCategory.NFC,
                        "NFC Tag discovered via ReaderMode",
                        "noSound=$muteSound"
                    )
                    _nfcTagEvents.trySend(
                        NfcTapEvent(
                            tag = tag,
                            fromExternalLaunch = false,
                            ndefMessage = null
                        )
                    )
                },
                flags,
                extras
            )
            DebugLogStore.d(LogCategory.NFC, "Foreground NFC ReaderMode enabled (noSound=$muteSound)")
        } catch (e: Exception) {
            DebugLogStore.w(LogCategory.NFC, "Unable to enable NFC ReaderMode", e.message)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractTagFromIntent(intent)?.let { tag ->
            val external = !isActivityResumed
            val ndefMsg = extractFirstNdefMessage(intent)
            DebugLogStore.i(
                LogCategory.NFC,
                "NFC Tag received via onNewIntent (${intent.action})",
                "external=$external, hasNdefExtra=${ndefMsg != null}"
            )
            _nfcTagEvents.trySend(NfcTapEvent(tag = tag, fromExternalLaunch = external, ndefMessage = ndefMsg))
            intent.removeExtra(NfcAdapter.EXTRA_TAG)
        }
    }

    private fun refreshNfcStatus() {
        val adapter = nfcAdapter
        _nfcHardwareStatus.value = when {
            adapter == null -> NfcHardwareStatus.UNAVAILABLE
            adapter.isEnabled -> NfcHardwareStatus.READY
            else -> NfcHardwareStatus.DISABLED
        }
    }

    private fun extractTagFromIntent(intent: Intent?): Tag? {
        if (intent == null) return null
        if (intent.action != NfcAdapter.ACTION_NDEF_DISCOVERED &&
            intent.action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            intent.action != NfcAdapter.ACTION_TAG_DISCOVERED
        ) {
            return null
        }
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        } ?: return null
        if (tag.id == null || tag.id.isEmpty()) return null
        return tag
    }

    private fun extractFirstNdefMessage(intent: Intent?): NdefMessage? {
        if (intent == null) return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)?.firstOrNull()
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
                    ?.firstOrNull() as? NdefMessage
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun openNfcSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.APP, "Unable to open NFC Settings", throwable = e)
        }
    }
}

@Composable
private fun TapFlowRootApp(
    nfcTagEvents: Flow<NfcTapEvent>,
    nfcStatusFlow: kotlinx.coroutines.flow.StateFlow<NfcHardwareStatus>,
    onOpenNfcSettings: () -> Unit,
    onRefreshNfcReaderMode: () -> Unit,
    onReturnToBackground: () -> Unit
) {
    val context = LocalContext.current
    val runtimePrefs = remember(context) { TagRuntimePrefs(context.applicationContext) }
    var currentUser by remember { mutableStateOf(FirebaseAvailability.currentUserOrNull()) }
    var isLocalMode by remember { mutableStateOf(runtimePrefs.isLocalOfflineMode()) }
    var showDebugLogSheet by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            val previousUid = currentUser?.uid
            val nextUser = auth.currentUser
            currentUser = nextUser
            if (nextUser != null) {
                runtimePrefs.setLocalOfflineMode(false)
                isLocalMode = false
            }
            if (previousUid != nextUser?.uid) {
                if (nextUser != null) {
                    DebugLogStore.i(
                        LogCategory.AUTH,
                        "Firebase Auth state: signed in",
                        "uid=${nextUser.uid.take(8)}..."
                    )
                } else if (previousUid != null) {
                    DebugLogStore.i(LogCategory.AUTH, "Firebase Auth state: signed out")
                }
            }
        }
        val removeListener = FirebaseAvailability.addAuthStateListenerSafe(listener)
        onDispose { removeListener?.invoke() }
    }

    if (showDebugLogSheet) {
        DebugLogBottomSheet(onDismiss = { showDebugLogSheet = false })
    }
    val guestScope = rememberCoroutineScope()
    var guestReport by remember { mutableStateOf<RoutineExecutionReport?>(null) }
    var lastGuestPlan by remember { mutableStateOf<Triple<String, List<RoutineActionData>, String?>?>(null) }
    var pendingGuestTrust by remember {
        mutableStateOf<PendingGuestTagExecution?>(null)
    }

    fun executeGuestPlan(
        resolvedName: String,
        resolvedActions: List<RoutineActionData>,
        tagUid: String,
        allowAutoReturn: Boolean
    ) {
        val appCtx = context.applicationContext
        lastGuestPlan = Triple(resolvedName, resolvedActions, tagUid)
        guestScope.launch {
            DebugLogStore.i(
                LogCategory.EXECUTOR,
                "Guest Tap Mode running '$resolvedName' (${resolvedActions.size} actions)",
                "tagUid=$tagUid"
            )
            val report = RoutineExecutor(appCtx).executeRoutine(
                routineName = resolvedName,
                actions = resolvedActions,
                routineId = null,
                tagUid = tagUid
            )
            if (report.status == ExecutionStatus.SUCCESS && allowAutoReturn) {
                Toast.makeText(
                    appCtx,
                    "TapNC • ${report.routineName}: ${report.summary}",
                    Toast.LENGTH_SHORT
                ).show()
                onReturnToBackground()
            } else {
                guestReport = report
            }
        }
    }

    val user = currentUser
    val inGuestAuthScreen = (user == null && !isLocalMode)
    // Guest Tap Mode: allow other Android phones with TapNC installed to tap home stickers
    // while on the sign-in screen (zero Firestore access). Unrecognized or modified stickers always
    // require explicit user confirmation via UID + SHA-256 payload pinning before executing.
    LaunchedEffect(nfcTagEvents, inGuestAuthScreen) {
        if (!inGuestAuthScreen) return@LaunchedEffect
        val appCtx = context.applicationContext
        val prefs = TagRuntimePrefs(appCtx)

        nfcTagEvents.collect { event ->
            val inspectResult = withContext(Dispatchers.IO) {
                Ntag215Manager.inspectTag(
                    tag = event.tag,
                    includeMemoryDump = false,
                    preReadMessage = event.ndefMessage
                )
            }
            if (inspectResult is Ntag215OperationResult.InspectSuccess) {
                val inspection = inspectResult.inspection
                val parsed = inspection.parsedPayload
                val rawPayload = inspection.decodedJson.orEmpty()
                if (parsed != null && (parsed.actions.isNotEmpty() || parsed.secondaryActions.isNotEmpty())) {
                    val trusted = prefs.isGuestTagTrusted(inspection.tagUid, rawPayload)
                    val (resolvedName, resolvedActions) = if (trusted) {
                        when (parsed.behaviorMode) {
                            TagBehaviorMode.TOGGLE -> {
                                if (parsed.secondaryActions.isEmpty()) {
                                    parsed.routineName to parsed.actions
                                } else {
                                    val useB = prefs.consumeAndFlipToggleState(inspection.tagUid)
                                    val label = if (useB) "${parsed.routineName} (Toggle B)" else "${parsed.routineName} (Toggle A)"
                                    label to (if (useB) parsed.secondaryActions else parsed.actions)
                                }
                            }
                            TagBehaviorMode.TIME_OF_DAY -> {
                                if (parsed.secondaryActions.isEmpty()) {
                                    parsed.routineName to parsed.actions
                                } else {
                                    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                                    val inWin = TagRuntimePrefs.isHourInWindow(hour, parsed.scheduleStartHour, parsed.scheduleEndHour)
                                    parsed.routineName to (if (inWin) parsed.actions else parsed.secondaryActions)
                                }
                            }
                            TagBehaviorMode.STANDARD -> parsed.routineName to parsed.actions
                        }
                    } else {
                        parsed.routineName to (parsed.actions + parsed.secondaryActions)
                    }

                    if (trusted) {
                        executeGuestPlan(
                            resolvedName = resolvedName,
                            resolvedActions = resolvedActions,
                            tagUid = inspection.tagUid,
                            allowAutoReturn = event.fromExternalLaunch
                        )
                    } else {
                        DebugLogStore.i(
                            LogCategory.NFC,
                            "Guest Tap Mode paused for confirmation on unrecognized/modified sticker ${inspection.tagUid}"
                        )
                        pendingGuestTrust = PendingGuestTagExecution(
                            tagUid = inspection.tagUid,
                            rawPayload = rawPayload,
                            routineName = parsed.routineName,
                            actionsToPreview = resolvedActions,
                            firstRunActions = parsed.actions.ifEmpty { parsed.secondaryActions },
                            fromExternalLaunch = event.fromExternalLaunch
                        )
                    }
                } else {
                    Toast.makeText(
                        appCtx,
                        "TapNC Guest Mode • No routine found on this tag",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    pendingGuestTrust?.let { pending ->
        GuestTagTrustDialog(
            routineName = pending.routineName,
            tagUid = pending.tagUid,
            actions = pending.actionsToPreview,
            onTrustAndRun = {
                TagRuntimePrefs(context.applicationContext).trustGuestTag(pending.tagUid, pending.rawPayload)
                pendingGuestTrust = null
                executeGuestPlan(
                    resolvedName = pending.routineName,
                    resolvedActions = pending.firstRunActions,
                    tagUid = pending.tagUid,
                    allowAutoReturn = pending.fromExternalLaunch
                )
            },
            onRunOnce = {
                pendingGuestTrust = null
                executeGuestPlan(
                    resolvedName = pending.routineName,
                    resolvedActions = pending.firstRunActions,
                    tagUid = pending.tagUid,
                    allowAutoReturn = false
                )
            },
            onDismiss = { pendingGuestTrust = null }
        )
    }

    guestReport?.let { report ->
        ExecutionReportDialog(
            report = report,
            onRetryAfterTapoUnlock = {
                val plan = lastGuestPlan ?: return@ExecutionReportDialog
                guestScope.launch {
                    val retried = RoutineExecutor(context.applicationContext).executeRoutine(
                        routineName = plan.first,
                        actions = plan.second,
                        routineId = null,
                        tagUid = plan.third
                    )
                    guestReport = retried
                }
            },
            onDismiss = { guestReport = null }
        )
    }

    if (inGuestAuthScreen) {
        AuthScreen(
            onAuthSuccess = {
                runtimePrefs.setLocalOfflineMode(false)
                isLocalMode = false
                currentUser = FirebaseAvailability.currentUserOrNull()
            },
            onContinueLocalMode = {
                runtimePrefs.setLocalOfflineMode(true)
                isLocalMode = true
                DebugLogStore.i(LogCategory.APP, "Entered Google-free Local On-Device Mode")
            },
            onOpenDebugLog = { showDebugLogSheet = true }
        )
    } else {
        val sessionKey = if (isLocalMode || user == null) "local_device_mode" else "cloud_${user.uid}"
        val activeLocalMode = (isLocalMode || user == null)
        key(sessionKey) {
            TapNcConsoleShell(
                sessionKey = sessionKey,
                isLocalMode = activeLocalMode,
                signedInEmail = user?.email,
                nfcTagEvents = nfcTagEvents,
                nfcStatusFlow = nfcStatusFlow,
                onOpenNfcSettings = onOpenNfcSettings,
                onRefreshNfcReaderMode = onRefreshNfcReaderMode,
                onReturnToBackground = onReturnToBackground,
                onOpenDebugLog = { showDebugLogSheet = true },
                onSwitchToLocalMode = {
                    runtimePrefs.setLocalOfflineMode(true)
                    isLocalMode = true
                },
                onSwitchToGoogleSignIn = {
                    runtimePrefs.setLocalOfflineMode(false)
                    isLocalMode = false
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TapNcConsoleShell(
    sessionKey: String,
    isLocalMode: Boolean,
    signedInEmail: String?,
    nfcTagEvents: Flow<NfcTapEvent>,
    nfcStatusFlow: kotlinx.coroutines.flow.StateFlow<NfcHardwareStatus>,
    onOpenNfcSettings: () -> Unit,
    onRefreshNfcReaderMode: () -> Unit,
    onReturnToBackground: () -> Unit,
    onOpenDebugLog: () -> Unit,
    onSwitchToLocalMode: () -> Unit,
    onSwitchToGoogleSignIn: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) {
        try {
            CredentialManager.create(context)
        } catch (_: Throwable) {
            null
        }
    }

    val viewModel: TapFlowViewModel = viewModel(
        key = sessionKey,
        factory = viewModelFactory {
            initializer {
                val dataStore: TapFlowDataStore = if (isLocalMode) {
                    LocalTapFlowRepository.getInstance(context.applicationContext)
                } else {
                    try {
                        TapFlowRepository(context.applicationContext)
                    } catch (e: Throwable) {
                        DebugLogStore.w(
                            LogCategory.APP,
                            "Firestore unavailable; falling back to Local On-Device Mode",
                            e.message
                        )
                        LocalTapFlowRepository.getInstance(context.applicationContext)
                    }
                }
                TapFlowViewModel(
                    appContext = context.applicationContext,
                    repository = dataStore
                )
            }
        }
    )

    var currentTab by rememberSaveable { mutableStateOf(TapFlowTab.ROUTINES) }
    var showQuickGuide by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showSavedDevicesHub by remember { mutableStateOf(false) }
    var presetInitialDevice by remember { mutableStateOf<SavedSmartDevice?>(null) }
    var schemaValidatorInitialJson by remember { mutableStateOf<String?>(null) }

    if (showQuickGuide) {
        TapFlowQuickGuideDialog(onDismiss = { showQuickGuide = false })
    }

    BackHandler(enabled = currentTab != TapFlowTab.ROUTINES) {
        currentTab = TapFlowTab.ROUTINES
    }

    val nfcStatus by nfcStatusFlow.collectAsStateWithLifecycle()
    val aiSettings by viewModel.aiSettings.collectAsStateWithLifecycle()
    val silentTapMode by viewModel.silentTapMode.collectAsStateWithLifecycle()
    val muteTapFeedback by viewModel.muteTapFeedback.collectAsStateWithLifecycle()
    val proToolsEnabled by viewModel.proToolsEnabled.collectAsStateWithLifecycle()
    val quickTileRoutineId by viewModel.quickTileRoutineId.collectAsStateWithLifecycle()
    val favoriteRoutineIds by viewModel.favoriteRoutineIds.collectAsStateWithLifecycle()
    val savedDevices by viewModel.savedDevices.collectAsStateWithLifecycle()
    val checkingDeviceIds by viewModel.checkingDeviceIds.collectAsStateWithLifecycle()
    val pendingTagTrust by viewModel.pendingTagTrust.collectAsStateWithLifecycle()
    val smartRules by viewModel.smartRules.collectAsStateWithLifecycle()
    val routinesState by viewModel.routinesState.collectAsStateWithLifecycle()
    val tagsState by viewModel.tagsState.collectAsStateWithLifecycle()
    val logsState by viewModel.logsState.collectAsStateWithLifecycle()
    val writerState by viewModel.writerState.collectAsStateWithLifecycle()
    val armedMode by viewModel.armedMode.collectAsStateWithLifecycle()
    val lastNfcResult by viewModel.lastNfcResult.collectAsStateWithLifecycle()
    val latestInspection by viewModel.latestInspection.collectAsStateWithLifecycle()
    val executionReport by viewModel.executionReport.collectAsStateWithLifecycle()
    val isExecuting by viewModel.isExecuting.collectAsStateWithLifecycle()
    val chatState by viewModel.chatState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val diagnosisText by viewModel.diagnosisText.collectAsStateWithLifecycle()
    val isDiagnosing by viewModel.isDiagnosing.collectAsStateWithLifecycle()
    val debugEntries by DebugLogStore.entries.collectAsStateWithLifecycle()
    val hasErrorLogs = remember(debugEntries) { debugEntries.any { it.level == LogLevel.ERROR } }

    if (showSavedDevicesHub) {
        com.example.ui.screens.SavedDevicesHubDialog(
            devices = savedDevices,
            checkingDeviceIds = checkingDeviceIds,
            onCheckDevice = { viewModel.checkSavedDeviceHealth(it) },
            onCheckAll = { viewModel.checkAllSavedDevicesHealth() },
            onUseInScene = { dev ->
                presetInitialDevice = dev
                showSavedDevicesHub = false
                currentTab = TapFlowTab.WRITE
            },
            onDeleteDevice = { viewModel.deleteSavedDevice(it) },
            onOpenPresetsToScan = {
                currentTab = TapFlowTab.WRITE
            },
            onDismiss = { showSavedDevicesHub = false }
        )
    }

    if (showSettingsDialog) {
        AiAndStorageSettingsDialog(
            isLocalMode = isLocalMode || !viewModel.isCloudSynced,
            signedInEmail = signedInEmail,
            routineCount = (routinesState as? CloudListState.Success)?.items?.size ?: 0,
            currentAiSettings = aiSettings,
            onLoadProviderDefaults = { viewModel.loadAiSettingsForProvider(it) },
            onSaveAiConfig = { provider, url, model, key ->
                viewModel.saveAiProviderConfig(provider, url, model, key)
            },
            onClearAiApiKey = { viewModel.clearAiApiKey(it) },
            onExportBackup = { viewModel.buildPrivacySafeBackup() },
            onImportBackupJson = { viewModel.importPrivacySafeBackup(it) },
            onSwitchToLocalMode = {
                signOut(credentialManager, scope) {
                    onSwitchToLocalMode()
                }
            },
            onSwitchToGoogleSignIn = onSwitchToGoogleSignIn,
            onDismiss = { showSettingsDialog = false }
        )
    }

    schemaValidatorInitialJson?.let { initialJson ->
        JsonSchemaValidatorSheet(
            initialJson = initialJson,
            initialTagProfile = writerState.targetTagProfile,
            initialIncludeAar = writerState.includeAar,
            onApplyToStudio = { minifiedJson, label ->
                viewModel.loadRawJsonIntoWriter(minifiedJson, label)
                schemaValidatorInitialJson = null
                currentTab = TapFlowTab.WRITE
            },
            onDismiss = { schemaValidatorInitialJson = null }
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(nfcTagEvents) {
        nfcTagEvents.collect { event ->
            viewModel.onNfcTagDetected(
                tag = event.tag,
                fromExternalLaunch = event.fromExternalLaunch,
                preReadMessage = event.ndefMessage,
                onSilentComplete = onReturnToBackground
            )
        }
    }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    // Overlays
    NfcArmedDialog(
        mode = armedMode,
        onCancel = { viewModel.cancelArmedMode() }
    )

    lastNfcResult?.let { result ->
        NfcResultDialog(
            result = result,
            diagnosisText = diagnosisText,
            isDiagnosing = isDiagnosing,
            onDiagnoseFailure = { viewModel.diagnoseFailureLowLatency(it) },
            onOpenDebugLog = onOpenDebugLog,
            onDismiss = { viewModel.dismissLastNfcResult() }
        )
    }

    executionReport?.let { report ->
        ExecutionReportDialog(
            report = report,
            onRetryAfterTapoUnlock = { viewModel.retryLastExecution() },
            onDismiss = { viewModel.dismissExecutionReport() }
        )
    }

    pendingTagTrust?.let { pending ->
        GuestTagTrustDialog(
            routineName = pending.routineName,
            tagUid = pending.tagUid,
            actions = pending.actionsToPreview,
            onTrustAndRun = {
                viewModel.confirmPendingTagTrust(
                    trustAlways = true,
                    onSilentComplete = onReturnToBackground
                )
            },
            onRunOnce = {
                viewModel.confirmPendingTagTrust(
                    trustAlways = false,
                    onSilentComplete = onReturnToBackground
                )
            },
            onDismiss = { viewModel.dismissPendingTagTrust() }
        )
    }

    AmbientConsoleBackdrop {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                containerColor = Color.Transparent,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                                                )
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Nfc,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "TapNC",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                if (isLocalMode || !viewModel.isCloudSynced) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                                    ) {
                                        Text(
                                            text = "LOCAL",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                } else if (silentTapMode) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
                                    ) {
                                        Text(
                                            text = "SILENT",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                        ),
                        actions = {
                            IconButton(
                                onClick = { showSettingsDialog = true },
                                modifier = Modifier.testTag("top_settings_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "AI and Storage settings",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            IconButton(
                                onClick = { showQuickGuide = true },
                                modifier = Modifier.testTag("top_help_guide_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                                    contentDescription = "How TapNC works",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            IconButton(
                                onClick = onOpenDebugLog,
                                modifier = Modifier.testTag("top_debug_log_button")
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (hasErrorLogs) {
                                            Badge(containerColor = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BugReport,
                                        contentDescription = "Open diagnostic debug log",
                                        tint = if (hasErrorLogs) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                            if (!isLocalMode && viewModel.isCloudSynced) {
                                IconButton(
                                    onClick = { signOut(credentialManager, scope) },
                                    modifier = Modifier.testTag("top_sign_out_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                                        contentDescription = "Sign out",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }
                    )
                },
                bottomBar = {
                    if (!useNavigationRail) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(Color.White.copy(alpha = 0.08f))
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                tonalElevation = 0.dp
                            ) {
                                TapFlowTab.entries.forEach { tab ->
                                    NavigationBarItem(
                                        selected = currentTab == tab,
                                        onClick = { currentTab = tab },
                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                        label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        ),
                                        modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavigationRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
                        ) {
                            TapFlowTab.entries.forEach { tab ->
                                NavigationRailItem(
                                    selected = currentTab == tab,
                                    onClick = { currentTab = tab },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 760.dp)
                        ) {
                            AnimatedContent(
                                targetState = currentTab,
                                transitionSpec = {
                                    fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
                                },
                                label = "tabTransition"
                            ) { tab ->
                                when (tab) {
                                    TapFlowTab.ROUTINES -> RoutinesScreen(
                                        nfcStatus = nfcStatus,
                                        silentTapMode = silentTapMode,
                                        muteTapFeedback = muteTapFeedback,
                                        routinesState = routinesState,
                                        logsState = logsState,
                                        isExecuting = isExecuting,
                                        onOpenNfcSettings = onOpenNfcSettings,
                                        onToggleSilentTapMode = { viewModel.setSilentTapMode(it) },
                                        onToggleMuteTapFeedback = { enabled ->
                                            viewModel.setMuteTapFeedback(enabled)
                                            onRefreshNfcReaderMode()
                                        },
                                        onRunRoutine = { viewModel.executeCloudRoutineManually(it) },
                                        onWriteRoutineToTag = { routine ->
                                            viewModel.loadRoutineIntoWriter(routine)
                                            currentTab = TapFlowTab.WRITE
                                        },
                                        onDeleteRoutine = { viewModel.deleteRoutine(it) },
                                        onCreateNewRoutine = { currentTab = TapFlowTab.WRITE },
                                        quickTileRoutineId = quickTileRoutineId,
                                        favoriteRoutineIds = favoriteRoutineIds,
                                        savedDeviceCount = savedDevices.size,
                                        onToggleFavorite = { viewModel.toggleFavoriteRoutine(it) },
                                        onOpenSavedDevices = { showSavedDevicesHub = true },
                                        onToggleQuickTile = { viewModel.toggleQuickTileRoutine(it) },
                                        onPinRoutineShortcut = { viewModel.pinRoutineToHomeScreen(it) }
                                    )

                                    TapFlowTab.WRITE -> WriteTagScreen(
                                        state = writerState,
                                        isLocalMode = isLocalMode || !viewModel.isCloudSynced,
                                        proToolsEnabled = proToolsEnabled,
                                        onSetProToolsEnabled = { viewModel.setProToolsEnabled(it) },
                                        aiProviderLabel = aiSettings.provider.displayName,
                                        onOpenAiSettings = { showSettingsDialog = true },
                                        onUpdateMeta = { n, r, d -> viewModel.updateRoutineMeta(name = n, room = r, description = d) },
                                        onAddAction = { action, isSecondary -> viewModel.addActionStep(action, isSecondary) },
                                        onRemoveAction = { idx, isSecondary -> viewModel.removeActionStep(idx, isSecondary) },
                                        onMoveAction = { idx, delta, isSecondary -> viewModel.moveActionStep(idx, delta, isSecondary) },
                                        savedDevices = savedDevices,
                                        presetInitialDevice = presetInitialDevice,
                                        onClearPresetInitialDevice = { presetInitialDevice = null },
                                        onDeviceSaved = { name, platform, host, model ->
                                            viewModel.saveSmartDevice(name, platform, host, model)
                                        },
                                        onOpenSavedDevices = { showSavedDevicesHub = true },
                                        onSetBehaviorMode = { viewModel.setBehaviorMode(it) },
                                        onSetScheduleWindow = { s, e -> viewModel.setScheduleWindow(s, e) },
                                        onApplySmartLightPreset = { pair, toggle, append ->
                                            viewModel.applySmartLightPreset(pair, toggle, append)
                                        },
                                        onTestAction = { viewModel.testSingleAction(it) },
                                        onSetRawMode = { viewModel.setRawJsonMode(it) },
                                        onUpdateRawJson = { viewModel.updateRawJsonText(it) },
                                        onSetCompatibilityMode = { viewModel.setCompatibilityMode(it) },
                                        onSetTargetTagProfile = { viewModel.setTargetTagProfile(it) },
                                        onSetIncludeAar = { viewModel.setIncludeAar(it) },
                                        onSetLockMode = { viewModel.setLockMode(it) },
                                        onConfirmPermanentLock = { viewModel.setPermanentLockConfirmed(it) },
                                        onUpdatePasswords = { np, up -> viewModel.updatePasswords(np, up) },
                                        onGenerateWithAi = { viewModel.generateRoutineWithGemini(it) },
                                        onOptimizeLowLatency = { viewModel.optimizeCurrentJsonLowLatency() },
                                        onOpenSchemaValidator = { json -> schemaValidatorInitialJson = json },
                                        onSaveRoutineToCloud = { viewModel.saveDraftRoutineToCloud() },
                                        onArmWriteToTag = { viewModel.armWriteFromDraft() },
                                        onArmBatchClone = { viewModel.armBatchCloneFromDraft() }
                                    )

                                    TapFlowTab.INSPECTOR -> InspectorScreen(
                                        latestInspection = latestInspection,
                                        tagsState = tagsState,
                                        routines = (routinesState as? CloudListState.Success)?.items.orEmpty(),
                                        smartRules = smartRules,
                                        proToolsEnabled = proToolsEnabled,
                                        onSetProToolsEnabled = { viewModel.setProToolsEnabled(it) },
                                        onArmInspect = { viewModel.armInspectMode() },
                                        onArmPermanentLock = { viewModel.armLockReadOnly(it) },
                                        onArmPasswordConfig = { np, cp -> viewModel.armPasswordConfig(np, cp) },
                                        onArmErase = { viewModel.armEraseTag(it) },
                                        onArmBatchClone = { json, label -> viewModel.armBatchCloneFromJson(json, label) },
                                        onSaveSmartRule = { viewModel.saveTagSmartRule(it) },
                                        onLoadJsonToWriter = { json, label ->
                                            viewModel.loadRawJsonIntoWriter(json, label)
                                            currentTab = TapFlowTab.WRITE
                                        },
                                        onOpenSchemaValidator = { json -> schemaValidatorInitialJson = json },
                                        onDeleteTagRecord = { viewModel.deleteTagRecord(it) }
                                    )

                                    TapFlowTab.ASSISTANT -> AiAssistantScreen(
                                        chatState = chatState,
                                        aiSettings = aiSettings,
                                        onOpenAiSettings = { showSettingsDialog = true },
                                        onSendPrompt = { viewModel.sendChatPrompt(it) },
                                        onLoadJsonToWriter = { json ->
                                            viewModel.loadRawJsonIntoWriter(json, "AI Routine")
                                            currentTab = TapFlowTab.WRITE
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
