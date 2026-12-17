package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Compact, accessible (48.dp touch target) `?` help button that can be placed
 * beside any section header, toggle, or control to explain what it does in plain English.
 */
@Composable
fun HelpInfoButton(
    title: String,
    body: String,
    testTag: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    var open by remember { mutableStateOf(false) }

    IconButton(
        onClick = { open = true },
        modifier = modifier.testTag(testTag)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
            contentDescription = "What is $title?",
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
    }

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(title) },
            text = {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = { open = false },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("${testTag}_close")
                ) {
                    Text("Got it")
                }
            }
        )
    }
}

/**
 * Full TapFlow Quick Guide opened from the `?` icon in the top bar.
 */
@Composable
fun TapFlowQuickGuideDialog(
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Nfc,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("How TapNC Works") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Tap any ? icon across the app to see what a specific button or setting does.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Home,
                    accent = MaterialTheme.colorScheme.primary,
                    title = "Home Tab",
                    description = "Run your saved scenes with a tap, see NFC readiness, toggle No-App Tap (runs trusted stickers invisibly without opening TapNC) and Quiet Tap (mutes app vibration and in-app NFC chimes), and view recent tap history."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.EditNote,
                    accent = MaterialTheme.colorScheme.tertiary,
                    title = "Studio Tab (Write Any NFC Tag)",
                    description = "Pick your target NFC chip (NTAG213 144B, NTAG215 504B, NTAG216 888B, MIFARE Classic 1K, Type 4 DESFire/NTAG 424, Type 5 ISO 15693, or Auto), build scenes with Device Presets or AI, test actions live, and write or batch clone."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Lightbulb,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = "Smart Devices & Daily Presets",
                    description = "• TV & Audio: Roku TV/Stick (auto Wi-Fi scan) & Sonos Speakers (100% local LAN).\n• Blinds, Locks & Bots: SwitchBot API v1.1 (Curtains, Blind Tilt, Fingerbots, Smart Locks, Vacuums, IR AC/TV).\n• Climate, Garage & Relays: Home Assistant (climate, cover, lock, vacuum, media_player, fan, light, scene), ESPHome, Tasmota, Shelly.\n• PC & Offline Phone Presets: Wake-on-LAN (fits on 144B NTAG213!) + Laundry Timer, Bedside Sleep DND, Desk Pomodoro, Car Mode, Wi-Fi Panel.\n• Also supports Amazon Alexa, SmartThings, Hubitat, openHAB, Kasa, Tapo, Hue, LIFX, WLED, Aqara, and IFTTT."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Nfc,
                    accent = MaterialTheme.colorScheme.tertiary,
                    title = "Works on Any Phone (No Google Required)",
                    description = "• Local On-Device Mode: Run TapNC completely offline without Google Play Services or Firebase — routines, tag catalogs, and logs stay privately on your phone.\n• Android Guest Tap Mode: Family & guests can tap stickers with zero sign-in.\n• Any Phone / iPhone (No App): Switch 'Works On' to Any Phone / iPhone with Home Assistant Companion URLs, Alexa URL Triggers, Tasmota/Shelly GET, or IFTTT Webhooks."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.Memory,
                    accent = MaterialTheme.colorScheme.primary,
                    title = "Lab Tab (Multi-Chip Tag Inspector)",
                    description = "Inspect NTAG213/215/216 (with full page hex dump & 4-char password protection), MIFARE Classic/Ultralight, Type 4 (DESFire / NTAG 424), Type 5 (ISO 15693), FeliCa, or UID-only cards (bind transit cards or hotel keys to automations via Smart Rules!)."
                )
                GuideSectionCard(
                    icon = Icons.Rounded.AutoAwesome,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = "AI Tab (Bring Your Own AI)",
                    description = "Tap the top-bar Settings button to pick Built-in Gemini, OpenAI, Anthropic Claude, OpenRouter, a direct Gemini API key, a self-hosted Ollama / Local LLM server on your Wi-Fi, or turn AI completely off."
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("close_quick_guide_button")
            ) {
                Text("Got it")
            }
        }
    )
}

@Composable
private fun GuideSectionCard(
    icon: ImageVector,
    accent: Color,
    title: String,
    description: String
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
