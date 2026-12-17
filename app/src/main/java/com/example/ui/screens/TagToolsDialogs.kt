package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.automation.TagBehaviorMode
import com.example.automation.TagSmartRule
import com.example.data.RoutineDocument
import com.example.nfc.Ntag215MemoryPage
import com.example.nfc.Ntag215PageRegion
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Ntag215HexDumpSheet(
    tagUid: String,
    chipType: String,
    pages: List<Ntag215MemoryPage>,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedRegion by remember { mutableStateOf<Ntag215PageRegion?>(null) }

    val filteredPages = remember(pages, selectedRegion) {
        if (selectedRegion == null) pages else pages.filter { it.region == selectedRegion }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("ntag215_hex_dump_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "$chipType Memory Dump",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${pages.size} pages (${pages.size * 4}B) • UID $tagUid",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_hex_dump_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close memory dump", modifier = Modifier.size(22.dp))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedRegion == null,
                    onClick = { selectedRegion = null },
                    label = { Text("All (${pages.size})") }
                )
                Ntag215PageRegion.entries.forEach { region ->
                    FilterChip(
                        selected = selectedRegion == region,
                        onClick = { selectedRegion = if (selectedRegion == region) null else region },
                        label = { Text(region.label) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Column headers
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "PAGE",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(48.dp)
                )
                Text(
                    text = "HEX BYTES (4B)",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "ASCII",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(48.dp)
                )
                Text(
                    text = "REGION",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filteredPages, key = { it.pageIndex }) { page ->
                    val regionColor = when (page.region) {
                        Ntag215PageRegion.HEADER_UID, Ntag215PageRegion.CAPABILITY -> MaterialTheme.colorScheme.primary
                        Ntag215PageRegion.USER_NDEF -> MaterialTheme.colorScheme.secondary
                        Ntag215PageRegion.DYNAMIC_LOCK -> MaterialTheme.colorScheme.error
                        Ntag215PageRegion.CONFIG, Ntag215PageRegion.PASSWORD -> MaterialTheme.colorScheme.tertiary
                    }
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, regionColor.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "P%03d".format(page.pageIndex),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(48.dp)
                            )
                            Text(
                                text = page.hexString,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = page.asciiString,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(48.dp)
                            )
                            Text(
                                text = page.region.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = regionColor
                            )
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
fun TagSmartRuleDialog(
    tagUid: String,
    tagLabel: String,
    existingRule: TagSmartRule?,
    routines: List<RoutineDocument>,
    onDismiss: () -> Unit,
    onSave: (TagSmartRule) -> Unit
) {
    var mode by remember { mutableStateOf(existingRule?.mode ?: TagBehaviorMode.TOGGLE) }
    var primaryId by remember {
        mutableStateOf(
            existingRule?.primaryRoutineId?.takeIf { it.isNotBlank() }
                ?: routines.firstOrNull()?.id.orEmpty()
        )
    }
    var secondaryId by remember {
        mutableStateOf(
            existingRule?.secondaryRoutineId?.takeIf { it.isNotBlank() }
                ?: routines.getOrNull(1)?.id ?: routines.firstOrNull()?.id.orEmpty()
        )
    }
    var startHour by remember { mutableIntStateOf(existingRule?.startHour ?: 21) }
    var endHour by remember { mutableIntStateOf(existingRule?.endHour ?: 6) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Smart Rule: $tagLabel") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Assign Toggle (On ↔ Off) or Time-of-Day behavior to tag UID $tagUid — works even on already-written or permanently locked tags.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TagBehaviorMode.entries.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m },
                            label = { Text(m.displayLabel) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (mode != TagBehaviorMode.STANDARD) {
                    if (routines.isEmpty()) {
                        Text(
                            text = "Save at least one Cloud Routine in the Write Tag tab first so you can bind it here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        if (mode == TagBehaviorMode.TIME_OF_DAY) {
                            HourWindowStepperRow(
                                startHour = startHour,
                                endHour = endHour,
                                onChange = { s, e ->
                                    startHour = s
                                    endHour = e
                                }
                            )
                        }

                        Text(
                            text = if (mode == TagBehaviorMode.TOGGLE) "State A Routine (1st Tap)" else "Active Window Routine",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            routines.forEach { r ->
                                FilterChip(
                                    selected = primaryId == r.id,
                                    onClick = { primaryId = r.id },
                                    label = { Text(r.name) }
                                )
                            }
                        }

                        Text(
                            text = if (mode == TagBehaviorMode.TOGGLE) "State B Routine (2nd Tap)" else "Outside Window Routine",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            routines.forEach { r ->
                                FilterChip(
                                    selected = secondaryId == r.id,
                                    onClick = { secondaryId = r.id },
                                    label = { Text(r.name) }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        TagSmartRule(
                            tagUid = tagUid,
                            mode = mode,
                            primaryRoutineId = primaryId,
                            secondaryRoutineId = secondaryId,
                            startHour = startHour,
                            endHour = endHour
                        )
                    )
                },
                enabled = mode == TagBehaviorMode.STANDARD || routines.isNotEmpty(),
                modifier = Modifier.testTag("save_tag_smart_rule_button")
            ) {
                Text(if (mode == TagBehaviorMode.STANDARD) "Use Tag Payload" else "Save Smart Rule")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun HourWindowStepperRow(
    startHour: Int,
    endHour: Int,
    onChange: (Int, Int) -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Start Hour", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onChange((startHour + 23) % 24, endHour) }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease start hour", modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = "%02d:00".format(startHour),
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.primary
                    )
                    IconButton(onClick = { onChange((startHour + 1) % 24, endHour) }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase start hour", modifier = Modifier.size(18.dp))
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("End Hour", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onChange(startHour, (endHour + 23) % 24) }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease end hour", modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = "%02d:00".format(endHour),
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.secondary
                    )
                    IconButton(onClick = { onChange(startHour, (endHour + 1) % 24) }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase end hour", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
