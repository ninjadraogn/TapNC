# Changelog

All notable changes to **TapNC** are documented in this file.

## Unreleased

### Security & Hardening
- **Hardened Diagnostic Debug Log**:
  - Neutralizes untrusted NFC tag text against log forging (single-line newline flattening), terminal escape sequences (ANSI/OSC), hidden Unicode bidirectional override spoofing, and spreadsheet formula prefixes (`=`, `+`, `-`, `@`).
  - Expands automatic secret redaction to cover HTTP `Basic` credentials, SwitchBot HMAC signatures, embedded `user:pass@host` URLs, and email addresses.
  - Adds **Privacy-Safe Export** (enabled by default) to mask private LAN IPv4 addresses, MAC addresses, NFC tag UIDs, and cloud user IDs before pasting logs into public GitHub issues.
  - Adds a dedicated **SECURITY** log filter category and Android 13+ sensitive clipboard marking for unmasked local logs.
- **Controller & Parser Hardening**:
  - Rejects embedded URL credentials (`user:pass@host`) and validates ports strictly in ESPHome, Roku, and Sonos local controllers.
  - Validates app-launch package syntax and blocks system package installers and self-relaunch loops.
  - Validates SwitchBot command parameters and enforces NFC JSON size (8 KB) and action-count (12 actions) caps.
- **Repository & CI Maintenance**:
  - Added `.github/dependabot.yml` for automated weekly Gradle & GitHub Actions security updates.
  - Updated GitHub CI workflow to verify both unit tests and `assembleDebug` builds cleanly.

### Added
- **Wide NFC Tag & Card Compatibility**: Dynamic capacity budgeting and support for NTAG213 (144B compact mode), NTAG215 (504B), NTAG216 (888B), MIFARE Classic/Ultralight, NFC Forum Type 4 (DESFire / NTAG 424), Type 5 (ISO 15693), FeliCa, and UID-only read-only cards.
- **Non-Lighting Device & Scene Presets**: Category-filtered presets for Roku TV/Stick (SSDP auto-scan + ECP), Sonos Speakers (local UPnP SOAP), SwitchBot Open API v1.1 (HMAC-SHA256), Wake-on-LAN UDP magic packets, ESPHome REST, Tasmota, Home Assistant (`climate`, `cover`, `lock`, `vacuum`, `media_player`, `fan`, `button`, `tag_scanned`), Amazon Alexa, SmartThings, Hubitat, openHAB, and offline Phone utilities.
- **100% Google-Free Local Mode & Bring Your Own AI**: Works without Google Play Services or Firebase, with pluggable support for OpenAI, Anthropic Claude, OpenRouter, Direct Gemini API, local Ollama / LM Studio, Built-in Firebase Gemini, or AI Off.
- **Invisible Background Tap & Quiet Tap Mode**: Runs trusted tags transparently without opening the app UI and suppresses foreground NFC chimes and vibration.
