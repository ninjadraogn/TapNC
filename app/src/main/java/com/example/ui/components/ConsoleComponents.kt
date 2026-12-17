package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TagLockState
import com.example.nfc.PayloadValidationResult
import com.example.ui.theme.AmbientViolet
import com.example.ui.theme.JetBrainsMonoFontFamily

enum class NfcHardwareStatus {
    READY,
    DISABLED,
    UNAVAILABLE
}

/**
 * Atmospheric obsidian backdrop with subtle ambient radial light blooms
 * so the UI feels alive and dimensional instead of flat.
 */
@Composable
fun AmbientConsoleBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val bg = MaterialTheme.colorScheme.background
    val cyan = MaterialTheme.colorScheme.primary
    val mint = MaterialTheme.colorScheme.secondary

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
            .drawBehind {
                // Soft top-right aurora bloom
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            cyan.copy(alpha = 0.09f),
                            AmbientViolet.copy(alpha = 0.04f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.88f, size.height * 0.06f),
                        radius = size.maxDimension * 0.55f
                    ),
                    radius = size.maxDimension * 0.55f,
                    center = Offset(size.width * 0.88f, size.height * 0.06f)
                )
                // Subtle bottom-left depth bloom
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            mint.copy(alpha = 0.06f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.12f, size.height * 0.88f),
                        radius = size.maxDimension * 0.48f
                    ),
                    radius = size.maxDimension * 0.48f,
                    center = Offset(size.width * 0.12f, size.height * 0.88f)
                )
            },
        content = content
    )
}

/**
 * Refined glass-tonal card with subtle top-lit luminous rim and generous spacing.
 */
@Composable
fun ConsoleCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Color.Transparent,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    accentGlow: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = MaterialTheme.shapes.medium
    val rimBrush = if (borderColor != Color.Transparent) {
        Brush.verticalGradient(
            colors = listOf(
                borderColor.copy(alpha = 0.65f),
                borderColor.copy(alpha = 0.16f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.02f)
            )
        )
    }

    val surfaceBrush = if (accentGlow != null) {
        Brush.linearGradient(
            colors = listOf(
                accentGlow.copy(alpha = 0.14f),
                containerColor.copy(alpha = 0.94f),
                containerColor
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                containerColor.copy(alpha = 0.96f),
                containerColor.copy(alpha = 0.86f)
            )
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, rimBrush),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(surfaceBrush, shape)
                .padding(18.dp),
            content = content
        )
    }
}

/**
 * Soft-filled rounded TextField color scheme that eliminates harsh wireframe outlines.
 */
@Composable
fun tapFlowInputColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.9f),
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.5f),
    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
    unfocusedBorderColor = Color.White.copy(alpha = 0.08f),
    errorBorderColor = MaterialTheme.colorScheme.error,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    cursorColor = MaterialTheme.colorScheme.primary
)

/**
 * Clean, modern segmented pill selector (replaces clunky stacked FilterChips).
 */
@Composable
fun <T> SegmentedPillRow(
    items: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    icon: ((T) -> ImageVector)? = null,
    testTagPrefix: String = "seg",
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items.forEachIndexed { idx, item ->
                val isSelected = item == selected
                val bgColor by animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    animationSpec = tween(180),
                    label = "segBg"
                )
                val fgColor by animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(180),
                    label = "segFg"
                )
                val border = if (isSelected) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                } else null

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = bgColor,
                    border = border,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(item) }
                        .testTag("${testTagPrefix}_$idx")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (icon != null) {
                            Icon(
                                imageVector = icon(item),
                                contentDescription = null,
                                tint = fgColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                        }
                        Text(
                            text = label(item),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = fgColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NfcHardwareBanner(
    status: NfcHardwareStatus,
    onOpenNfcSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (accent, container, title, subtitle) = when (status) {
        NfcHardwareStatus.READY -> Quad(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer,
            "NFC Ready",
            "Hold any NTAG215 tag against the back of your phone to trigger."
        )
        NfcHardwareStatus.DISABLED -> Quad(
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer,
            "NFC Is Turned Off",
            "Enable NFC in Android Settings to read and write NTAG215 tags."
        )
        NfcHardwareStatus.UNAVAILABLE -> Quad(
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer,
            "No NFC Hardware",
            "You can still design routines, test webhooks, and sync to cloud."
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("nfc_hardware_banner"),
        shape = MaterialTheme.shapes.medium,
        color = container.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (status == NfcHardwareStatus.READY) Icons.Rounded.Nfc else Icons.Rounded.WarningAmber,
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (status == NfcHardwareStatus.DISABLED) {
                TextButton(
                    onClick = onOpenNfcSettings,
                    colors = ButtonDefaults.textButtonColors(contentColor = accent),
                    modifier = Modifier.testTag("open_nfc_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Open NFC settings",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Enable")
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

/**
 * Sleek, compact NTAG215 504-Byte Capacity Gauge with expandable technical byte breakdown.
 */
@Composable
fun Ntag215CapacityMeter(
    validation: PayloadValidationResult,
    modifier: Modifier = Modifier
) {
    var showDetails by remember { mutableStateOf(false) }

    val barColor = when {
        !validation.validJson || !validation.withinCapacity -> MaterialTheme.colorScheme.error
        validation.utilizationFraction >= 0.85f -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.secondary
    }
    val animatedProgress by animateFloatAsState(
        targetValue = validation.utilizationFraction.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 350f),
        label = "capacityProgress"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable { showDetails = !showDetails }
            .testTag("ntag215_capacity_meter"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (!validation.canWrite) barColor.copy(alpha = 0.6f)
            else Color.White.copy(alpha = 0.08f)
        )
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = when {
                            !validation.canWrite -> Icons.Rounded.ErrorOutline
                            validation.warningMessage != null -> Icons.Rounded.WarningAmber
                            else -> Icons.Rounded.CheckCircle
                        },
                        contentDescription = "Tag storage status",
                        tint = barColor,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Tag Storage",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${validation.totalNdefBytes} / ${validation.maxAllowedBytes} B",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = barColor,
                        modifier = Modifier.testTag("capacity_byte_readout")
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (showDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "Toggle byte breakdown",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress.coerceAtLeast(0.02f))
                        .height(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary,
                                    barColor
                                )
                            )
                        )
                )
            }

            AnimatedVisibility(visible = showDetails || !validation.canWrite || validation.warningMessage != null) {
                Column {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "JSON ${validation.jsonPayloadBytes}B • NDEF ${validation.mimeHeaderBytes + validation.tlvOverheadBytes}B" +
                                if (validation.aarBytes > 0) " • AAR ${validation.aarBytes}B" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (validation.remainingBytes >= 0) "${validation.remainingBytes}B free"
                            else "+${-validation.remainingBytes}B over",
                            style = MaterialTheme.typography.labelSmall,
                            color = barColor
                        )
                    }

                    val feedbackText = validation.errorMessage ?: validation.warningMessage
                    if (!feedbackText.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = feedbackText,
                            style = MaterialTheme.typography.bodySmall,
                            color = barColor,
                            modifier = Modifier.testTag("capacity_validation_message")
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LockStateBadge(
    lockState: TagLockState,
    modifier: Modifier = Modifier
) {
    val (color, container, icon) = when (lockState) {
        TagLockState.WRITABLE -> Triple(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer,
            Icons.Rounded.LockOpen
        )
        TagLockState.PASSWORD_PROTECTED -> Triple(
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer,
            Icons.Rounded.Password
        )
        TagLockState.PERMANENTLY_LOCKED -> Triple(
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer,
            Icons.Rounded.Lock
        )
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = container.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = lockState.displayLabel,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = lockState.displayLabel,
                style = MaterialTheme.typography.labelSmall,
                color = color
            )
        }
    }
}

/**
 * Custom Canvas concentric NFC signal radar used in armed Read/Write/Lock dialogs & scanner hero.
 */
@Composable
fun NfcPulseRadar(
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier.size(156.dp)
) {
    val infiniteTransition = rememberInfiniteTransition(label = "nfcRadar")
    val pulse1 by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse1"
    )
    val pulse2 by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, delayMillis = 600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse2"
    )

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = 0.24f), Color.Transparent),
                    center = center,
                    radius = maxRadius
                ),
                radius = maxRadius,
                center = center
            )

            drawCircle(
                color = accentColor.copy(alpha = (1f - pulse1) * 0.72f),
                radius = maxRadius * pulse1,
                center = center,
                style = Stroke(width = 2.5.dp.toPx())
            )
            drawCircle(
                color = accentColor.copy(alpha = (1f - pulse2) * 0.55f),
                radius = maxRadius * pulse2,
                center = center,
                style = Stroke(width = 1.8.dp.toPx())
            )
        }

        Surface(
            shape = CircleShape,
            color = accentColor.copy(alpha = 0.18f),
            border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.85f)),
            modifier = Modifier.size(62.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Nfc,
                    contentDescription = "Hold NTAG215 near NFC antenna",
                    tint = accentColor,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}
