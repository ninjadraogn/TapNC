package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Desk
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Weekend
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.ExecutionLogDocument
import com.example.data.ExecutionStatus
import com.example.data.RoutineDocument
import com.example.ui.CloudListState
import com.example.ui.components.ConsoleCard
import com.example.ui.components.HelpInfoButton
import com.example.ui.components.NfcHardwareStatus
import com.example.ui.components.tapFlowInputColors
import com.example.ui.theme.AmbientViolet
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun RoutinesScreen(
    nfcStatus: NfcHardwareStatus,
    silentTapMode: Boolean,
    muteTapFeedback: Boolean,
    routinesState: CloudListState<RoutineDocument>,
    logsState: CloudListState<ExecutionLogDocument>,
    isExecuting: Boolean,
    onOpenNfcSettings: () -> Unit,
    onToggleSilentTapMode: (Boolean) -> Unit,
    onToggleMuteTapFeedback: (Boolean) -> Unit,
    onRunRoutine: (RoutineDocument) -> Unit,
    onWriteRoutineToTag: (RoutineDocument) -> Unit,
    onDeleteRoutine: (String) -> Unit,
    onCreateNewRoutine: () -> Unit,
    quickTileRoutineId: String? = null,
    favoriteRoutineIds: Set<String> = emptySet(),
    savedDeviceCount: Int = 0,
    onToggleFavorite: (RoutineDocument) -> Unit = {},
    onOpenSavedDevices: () -> Unit = {},
    onToggleQuickTile: (RoutineDocument) -> Unit = {},
    onPinRoutineShortcut: (RoutineDocument) -> Unit = {}
) {
    var selectedRoom by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }
    val inputColors = tapFlowInputColors()

    val routines = (routinesState as? CloudListState.Success)?.items.orEmpty()
    val hasFavorites = remember(routines, favoriteRoutineIds) {
        routines.any { it.id in favoriteRoutineIds }
    }
    val rooms = remember(routines, hasFavorites) {
        buildList {
            add("All")
            if (hasFavorites) add("Favorites")
            addAll(routines.map { it.room }.distinct().sorted())
        }
    }
    val effectiveRoom = if (selectedRoom == "Favorites" && !hasFavorites) "All" else selectedRoom
    val filteredRoutines = remember(routines, effectiveRoom, searchQuery, favoriteRoutineIds) {
        val byRoom = when (effectiveRoom) {
            "All" -> routines
            "Favorites" -> routines.filter { it.id in favoriteRoutineIds }
            else -> routines.filter { it.room == effectiveRoom }
        }
        val query = searchQuery.trim().lowercase()
        val byQuery = if (query.isEmpty()) {
            byRoom
        } else {
            byRoom.filter {
                it.name.lowercase().contains(query) ||
                    it.room.lowercase().contains(query) ||
                    it.description.lowercase().contains(query)
            }
        }
        byQuery.sortedByDescending { it.id in favoriteRoutineIds }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("routines_screen"),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Atmospheric Home Hero Card (NFC Status + Background Tap & Quiet Tap Pills)
        item {
            SmartHomeHeroCard(
                nfcStatus = nfcStatus,
                routineCount = routines.size,
                silentTapMode = silentTapMode,
                muteTapFeedback = muteTapFeedback,
                onOpenNfcSettings = onOpenNfcSettings,
                onToggleSilentTapMode = onToggleSilentTapMode,
                onToggleMuteTapFeedback = onToggleMuteTapFeedback
            )
        }

        // 2. Section Header + New Scene CTA
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Your Scenes",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        HelpInfoButton(
                            title = "Your Scenes",
                            body = "Every routine you save appears here. Tap Run to test a scene right from your phone, tap Write Tag to program it onto an NTAG215 sticker, or tap New Tag to build a new light or room scene.",
                            testTag = "help_your_scenes"
                        )
                    }
                    Text(
                        text = "Tap an NFC tag or launch a scene below",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onCreateNewRoutine,
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("new_routine_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("New Tag", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // 3. Quick Search Bar (when 2+ scenes) + Filter & Saved Devices Pills
        if (routines.size >= 2) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search scenes or rooms...") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.testTag("routines_search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = inputColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("routines_search_input")
                )
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable { onOpenSavedDevices() }
                        .testTag("home_open_saved_devices_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DevicesOther,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (savedDeviceCount > 0) "My Devices ($savedDeviceCount)" else "My Devices",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }

                if (rooms.size > 1) {
                    rooms.forEach { room ->
                        val active = selectedRoom == room
                        val isFavPill = room == "Favorites"
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f)
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(50))
                                .clickable { selectedRoom = room }
                                .testTag("room_filter_${room.lowercase().replace(" ", "_")}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isFavPill) {
                                    Icon(
                                        imageVector = Icons.Rounded.Star,
                                        contentDescription = null,
                                        tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                }
                                Text(
                                    text = room,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Routines List / States
        when (routinesState) {
            is CloudListState.Loading -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            is CloudListState.Error -> {
                item {
                    ConsoleCard(
                        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                        accentGlow = MaterialTheme.colorScheme.error
                    ) {
                        Text(
                            text = "Routine Storage Issue",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = routinesState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is CloudListState.Success -> {
                if (filteredRoutines.isEmpty()) {
                    item {
                        ConsoleCard(accentGlow = MaterialTheme.colorScheme.primary) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Nfc,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Column {
                                    Text(
                                        text = "Create Your First Smart Tag",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "Pick a Smart Light Preset or ask AI to build a one-tap room scene.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(
                                onClick = onCreateNewRoutine,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("empty_create_routine_button")
                            ) {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Build First Scene")
                            }
                        }
                    }
                } else {
                    items(filteredRoutines, key = { it.id }) { routine ->
                        RoutineSceneCard(
                            routine = routine,
                            isExecuting = isExecuting,
                            isFavorite = routine.id in favoriteRoutineIds,
                            isQuickTilePinned = quickTileRoutineId == routine.id,
                            onRun = { onRunRoutine(routine) },
                            onWriteTag = { onWriteRoutineToTag(routine) },
                            onToggleFavorite = { onToggleFavorite(routine) },
                            onToggleQuickTile = { onToggleQuickTile(routine) },
                            onPinShortcut = { onPinRoutineShortcut(routine) },
                            onDelete = { onDeleteRoutine(routine.id) }
                        )
                    }
                }
            }
        }

        // 5. Recent Activity Timeline
        item {
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Recent Activity",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                HelpInfoButton(
                    title = "Recent Activity",
                    body = "Shows every time an NFC tag or scene ran, whether each light/step succeeded, and how fast it executed.",
                    testTag = "help_recent_activity"
                )
            }
        }

        when (logsState) {
            is CloudListState.Loading -> {
                item {
                    Text(
                        text = "Loading activity...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            is CloudListState.Error -> {
                item {
                    Text(
                        text = logsState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            is CloudListState.Success -> {
                if (logsState.items.isEmpty()) {
                    item {
                        ConsoleCard {
                            Text(
                                text = "Tap a programmed tag or press Run on any scene to see live execution history here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    item {
                        ConsoleCard {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                logsState.items.take(6).forEachIndexed { idx, log ->
                                    ExecutionTimelineItem(log = log)
                                    if (idx < minOf(logsState.items.size, 6) - 1) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(1.dp)
                                                .background(Color.White.copy(alpha = 0.06f))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun SmartHomeHeroCard(
    nfcStatus: NfcHardwareStatus,
    routineCount: Int,
    silentTapMode: Boolean,
    muteTapFeedback: Boolean,
    onOpenNfcSettings: () -> Unit,
    onToggleSilentTapMode: (Boolean) -> Unit,
    onToggleMuteTapFeedback: (Boolean) -> Unit
) {
    val pulseTransition = rememberInfiniteTransition(label = "nfcDot")
    val dotAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "dotAlpha"
    )

    val context = LocalContext.current
    var showBackgroundInfoDialog by remember { mutableStateOf(false) }
    var hasNotifPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
        )
    }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }

    val (statusAccent, statusLabel) = when (nfcStatus) {
        NfcHardwareStatus.READY -> MaterialTheme.colorScheme.secondary to "NFC Ready"
        NfcHardwareStatus.DISABLED -> MaterialTheme.colorScheme.tertiary to "NFC Off"
        NfcHardwareStatus.UNAVAILABLE -> MaterialTheme.colorScheme.error to "No NFC"
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(228.dp)
            .clip(MaterialTheme.shapes.large)
            .testTag("nfc_hardware_banner")
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_console_hero_1797487309045),
            contentDescription = "Smart home ambient console backdrop",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF07090F).copy(alpha = 0.38f),
                            Color(0xFF07090F).copy(alpha = 0.72f),
                            Color(0xFF07090F).copy(alpha = 0.94f)
                        )
                    )
                )
        )
        // Subtle luminous rim
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = MaterialTheme.shapes.large,
            color = Color.Transparent,
            border = BorderStroke(
                1.dp,
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.22f),
                        Color.White.copy(alpha = 0.04f)
                    )
                )
            )
        ) {}

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Status Pills Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xFF0B101C).copy(alpha = 0.78f),
                    border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.45f)),
                    modifier = if (nfcStatus == NfcHardwareStatus.DISABLED) {
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOpenNfcSettings)
                            .testTag("open_nfc_settings_button")
                    } else Modifier
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .alpha(if (nfcStatus == NfcHardwareStatus.READY) dotAlpha else 1f)
                                .clip(CircleShape)
                                .background(statusAccent)
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = statusAccent
                        )
                        if (nfcStatus == NfcHardwareStatus.DISABLED) {
                            Spacer(modifier = Modifier.width(5.dp))
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Enable NFC",
                                tint = statusAccent,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }

                // Background Tap Toggle Pill + Help
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (silentTapMode) {
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f)
                        } else {
                            Color(0xFF0B101C).copy(alpha = 0.75f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (silentTapMode) MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
                            else Color.White.copy(alpha = 0.14f)
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                val nextEnabled = !silentTapMode
                                onToggleSilentTapMode(nextEnabled)
                                if (nextEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
                                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                            .testTag("silent_tap_mode_switch")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (silentTapMode) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                                contentDescription = "Toggle background tap mode",
                                tint = if (silentTapMode) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (silentTapMode) "Background ON" else "Background OFF",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (silentTapMode) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    IconButton(
                        onClick = { showBackgroundInfoDialog = true },
                        modifier = Modifier.testTag("help_silent_tap_mode")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = "Background Service & Lock-Screen Setup",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (showBackgroundInfoDialog) {
                AlertDialog(
                    onDismissRequest = { showBackgroundInfoDialog = false },
                    title = { Text("Background Foreground Service") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "When ON, TapNC dispatches trusted NFC stickers, Home shortcuts, Widget buttons, and Quick Settings tiles directly into a silent Android Foreground Service — running routines immediately even when TapNC is minimized or closed.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Lock-screen NFC tip: TapNC is enabled to receive NFC intents over the lock screen. If your phone still asks to unlock before scanning, open Phone NFC Settings below and turn OFF \"Require device unlock for NFC\".",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
                                FilledTonalButton(
                                    onClick = {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("grant_fgs_notifications_button")
                                ) {
                                    Text("Allow Live Background Status Notification")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    showBackgroundInfoDialog = false
                                    onOpenNfcSettings()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("open_lockscreen_nfc_settings_button")
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open Phone NFC Settings")
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showBackgroundInfoDialog = false }) {
                            Text("Done")
                        }
                    }
                )
            }

            // Middle Quiet Tap (No Sound / No Buzz) Pill
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (muteTapFeedback) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                    } else {
                        Color(0xFF0B101C).copy(alpha = 0.75f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (muteTapFeedback) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                        else Color.White.copy(alpha = 0.14f)
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable { onToggleMuteTapFeedback(!muteTapFeedback) }
                        .testTag("mute_tap_feedback_switch")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (muteTapFeedback) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                            contentDescription = "Toggle quiet tap mode",
                            tint = if (muteTapFeedback) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (muteTapFeedback) "Quiet Tap ON (No Buzz/Chime)" else "Tap Sound & Buzz ON",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (muteTapFeedback) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                HelpInfoButton(
                    title = "Quiet Tap (Silencing NFC Noise)",
                    body = "When ON, TapNC turns off its own haptic vibration and mutes Android's NFC chime while TapNC is open.\n\nTip for background taps (when TapNC is closed): Android's system NFC chime plays before any app sees the tag. To silence that phone chime too:\n• Samsung Galaxy: Settings → Sounds and vibration → System sound (turn down System volume or enable Vibrate/Mute).\n• Google Pixel: Switch phone to Vibrate or Mute (or lower Ring & notification volume).",
                    testTag = "help_mute_tap_feedback",
                    tint = Color.White.copy(alpha = 0.85f)
                )
            }

            // Bottom Headline + Summary
            Column {
                Text(
                    text = "Home Console",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append(if (routineCount == 1) "1 synced scene" else "$routineCount synced scenes")
                        append("  •  ")
                        append(
                            when {
                                silentTapMode && muteTapFeedback -> "Invisible & silent tap mode active"
                                silentTapMode -> "Invisible background tap active"
                                else -> "Tap any NTAG215 tag to trigger"
                            }
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun RoutineSceneCard(
    routine: RoutineDocument,
    isExecuting: Boolean,
    isFavorite: Boolean = false,
    isQuickTilePinned: Boolean = false,
    onRun: () -> Unit,
    onWriteTag: () -> Unit,
    onToggleFavorite: () -> Unit = {},
    onToggleQuickTile: () -> Unit = {},
    onPinShortcut: () -> Unit = {},
    onDelete: () -> Unit
) {
    val actions = remember(routine.actions) { routine.parsedActions() }
    val bytesOver = routine.estimatedBytes > 504L
    val (roomAccent, roomIcon) = roomVisualTheme(
        room = routine.room,
        primary = MaterialTheme.colorScheme.primary,
        secondary = MaterialTheme.colorScheme.secondary,
        tertiary = MaterialTheme.colorScheme.tertiary
    )

    ConsoleCard(
        accentGlow = roomAccent,
        modifier = Modifier.testTag("routine_card_${routine.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                roomAccent.copy(alpha = 0.28f),
                                roomAccent.copy(alpha = 0.08f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = roomIcon,
                    contentDescription = null,
                    tint = roomAccent,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = routine.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${routine.room} • ${actions.size} ${if (actions.size == 1) "step" else "steps"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (bytesOver) MaterialTheme.colorScheme.errorContainer else Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = "${routine.estimatedBytes}B",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = if (bytesOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (isQuickTilePinned) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "TILE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.testTag("favorite_routine_${routine.id}")
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (isFavorite) {
                        "Remove ${routine.name} from favorites"
                    } else {
                        "Add ${routine.name} to favorites"
                    },
                    tint = if (isFavorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.size(21.dp)
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_routine_${routine.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete routine ${routine.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (routine.description.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = routine.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onRun,
                enabled = !isExecuting,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = roomAccent,
                    contentColor = Color(0xFF061018)
                ),
                modifier = Modifier
                    .weight(1.15f)
                    .height(44.dp)
                    .testTag("run_routine_${routine.id}")
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Run Scene", style = MaterialTheme.typography.labelLarge)
            }

            FilledTonalButton(
                onClick = onWriteTag,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag("write_routine_${routine.id}")
            ) {
                Icon(
                    Icons.Rounded.Nfc,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Write Tag", style = MaterialTheme.typography.labelLarge)
            }

            IconButton(
                onClick = onPinShortcut,
                modifier = Modifier.testTag("pin_shortcut_routine_${routine.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddToHomeScreen,
                    contentDescription = "Add ${routine.name} to Home screen",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = onToggleQuickTile,
                modifier = Modifier.testTag("quick_tile_routine_${routine.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Dashboard,
                    contentDescription = if (isQuickTilePinned) {
                        "Unpin ${routine.name} from Quick Settings tile"
                    } else {
                        "Pin ${routine.name} to Quick Settings tile"
                    },
                    tint = if (isQuickTilePinned) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private fun roomVisualTheme(
    room: String,
    primary: Color,
    secondary: Color,
    tertiary: Color
): Pair<Color, ImageVector> {
    val lower = room.lowercase()
    return when {
        "bed" in lower || "night" in lower || "sleep" in lower -> AmbientViolet to Icons.Rounded.Bedtime
        "light" in lower || "lamp" in lower -> tertiary to Icons.Rounded.Lightbulb
        "desk" in lower || "office" in lower || "work" in lower -> secondary to Icons.Rounded.Desk
        "kitchen" in lower || "dining" in lower -> tertiary to Icons.Rounded.Kitchen
        "living" in lower || "lounge" in lower || "tv" in lower -> primary to Icons.Rounded.Weekend
        else -> primary to Icons.Rounded.Home
    }
}

@Composable
private fun ExecutionTimelineItem(log: ExecutionLogDocument) {
    val status = log.parsedStatus()
    val (color, icon) = when (status) {
        ExecutionStatus.SUCCESS -> MaterialTheme.colorScheme.secondary to Icons.Rounded.CheckCircle
        ExecutionStatus.PARTIAL -> MaterialTheme.colorScheme.tertiary to Icons.Rounded.WarningAmber
        ExecutionStatus.FAILED -> MaterialTheme.colorScheme.error to Icons.Rounded.ErrorOutline
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = status.displayLabel,
                tint = color,
                modifier = Modifier.size(17.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = log.routineName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = log.parsedSource().displayLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = log.stepSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
