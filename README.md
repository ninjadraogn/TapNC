# TapNC

**TapNC** is an open-source Android smart-home NFC automation console built with **Kotlin** and **Jetpack Compose** for **NTAG213, NTAG215, NTAG216, MIFARE Classic/Ultralight, NFC Forum Type 4 (DESFire / NTAG 424), Type 5 (ISO 15693), FeliCa, and UID-only cards**. Tap a sticker, card, or keyfob anywhere in your home to control TVs, speakers, curtains, locks, thermostats, PCs, lights, and phone routines—invisibly in the background and without cloud latency.

---

## Features

- **Wide NFC Tag & Card Compatibility**:
  - Dynamic capacity budgeting & writing for **NTAG213 (144B, auto compact mode)**, **NTAG215 (504B)**, **NTAG216 (888B)**, **MIFARE Classic 1K/4K**, **MIFARE Ultralight EV1/C**, **NFC Forum Type 4 (ISO-DEP / DESFire / NTAG 424 DNA)**, **NFC Forum Type 5 (ISO 15693 / ICODE SLIX / ST25TV)**, and **FeliCa**.
  - Full page hex dump & 32-bit PWD/PACK write protection across **NTAG213, NTAG215, and NTAG216** (dynamic config pages).
  - **UID-Only Smart Rules**: Even read-only or non-NDEF cards (transit cards, hotel keys, access badges) can be inspected and bound to routines by their hardware UID!
- **No-App Invisible Background Tap**: Unlock your phone and tap a trusted sticker from your Home screen or any app—TapNC executes your routine transparently in the background without opening the app UI.
- **Quiet Tap Mode**: Mutes TapNC's vibration and suppresses Android's foreground NFC chime via `NfcAdapter.enableReaderMode` (`FLAG_READER_NO_PLATFORM_SOUNDS`).
- **Category-Filtered Device & Scene Presets (Beyond Lighting)**:
  - **TV & Audio**: **Roku TV / Stick** (automatic SSDP Wi-Fi discovery + local ECP power/mute/HDMI/Netflix/YouTube/Plex/Spotify) and **Sonos Speakers** (100% local Wi-Fi UPnP SOAP play/pause/next/mute/volume).
  - **Blinds, Locks, Bots & Vacuums**: **SwitchBot Open API v1.1** (HMAC-SHA256 signed with Keystore-encrypted Token & Secret + live discovery for Curtains, Blind Tilt, Fingerbots, Smart Locks, Vacuums, Humidifiers & IR AC/TV).
  - **Climate, Garage, Fans & Relays**: **Home Assistant** (`climate` thermostat mode & temperature, `cover` garage/blinds, `lock`, `vacuum`, `media_player`, `fan`, `button`, `light`, `scene`, `script`, native `tag_scanned` events & Companion App URLs), **ESPHome** local REST (`switch`, `cover`, `fan`, `button`, `lock`, `light`), **Tasmota** local HTTP GET relays, and **Shelly**.
  - **PC & Offline Phone Presets**: **Wake-on-LAN** (real 102-byte UDP magic packet — fits on 144B NTAG213 stickers!) and offline 1-tap Phone presets (**Laundry Timer**, **Bedside Sleep DND**, **Desk 25m Focus**, **Car/Commute Mode**, **Wi-Fi Quick Panel**).
  - **Hubs, Voice & Lighting**: **Amazon Alexa** (Voice Monkey v2 & URL Routine Trigger), **Samsung SmartThings**, **Hubitat Elevation**, **openHAB**, **TP-Link Kasa & Tapo** (auto Wi-Fi scan), **Philips Hue**, **LIFX**, **WLED**, **Aqara**, and **IFTTT**.
- **Multi-Phone Household Support**:
  - **Guest Tap Mode**: Other Android phones with TapNC installed can tap your home stickers without Google Sign-In and with zero cloud database access.
  - **Universal Web Link Mode**: Write standard NFC Forum URI tags (Home Assistant Companion App tags, Alexa Routine URLs, Tasmota/Shelly GET, or IFTTT Webhooks) so even phones without TapNC installed—including iPhones—can trigger automations.
- **100% Google-Free Local Mode**: Works on any Android phone worldwide—including de-Googled devices (GrapheneOS, LineageOS, Huawei, microG) and regions without Google Play Services.
- **Bring Your Own AI (Multi-Provider)**: Pick **OpenAI**, **Anthropic Claude**, **OpenRouter**, **Direct Gemini API**, self-hosted **Ollama / LM Studio**, **Built-in Firebase Gemini**, or **AI Off**. API keys are encrypted on-device in Android Keystore.
- **Optional Cloud Sync**: Optionally sign in with Google to sync routines, registered tags, and execution history via Cloud Firestore.

---

## Supported NFC Tag Types

| Tag / Chip Family | NFC Forum Type | Usable Capacity | Read & Inspect | Write NDEF | Hex Dump & Password | UID Smart Rule |
|---|---|---|---|---|---|---|
| **NTAG213** | Type 2 | 144 B (compact mode) | Yes | Yes | Yes (45 pages) | Yes |
| **NTAG215** | Type 2 | 504 B | Yes | Yes | Yes (135 pages) | Yes |
| **NTAG216** | Type 2 | 888 B | Yes | Yes | Yes (231 pages) | Yes |
| **MIFARE Ultralight EV1 / C** | Type 2 | 48–144 B | Yes | Yes | Page dump | Yes |
| **MIFARE Classic 1K / 4K** | NDEF / Classic | ~716 B – 3 KB | Yes | Yes (on supported phones) | — | Yes |
| **DESFire EV1–EV3 / NTAG 424 DNA** | Type 4 (ISO-DEP) | Up to 8 KB | Yes | Yes (NDEF) | — | Yes |
| **ICODE SLIX / ST25TV** | Type 5 (ISO 15693) | 112 B – 4 KB | Yes | Yes (NDEF) | — | Yes |
| **FeliCa** | Type 3 | Varies | Yes | Yes (if NDEF-writable) | — | Yes |
| **Transit Cards / Hotel Keys / Badges** | Non-NDEF / Read-Only | UID-only | Yes | Read-only | — | Yes |

---

## Supported Smart Devices & Platforms

| Platform / Brand | Device Categories | Connection Method | Works Without Cloud? |
|---|---|---|---|
| **Home Assistant** | Thermostats, Garage/Blinds, Locks, Vacuums, Media, Fans, Lights, Matter | Direct REST API, `tag_scanned`, Webhooks, Companion URL | Yes (Local LAN or Nabu Casa) |
| **Roku TV / Stick** | TVs & Streaming Players (Power, Mute, HDMI, Netflix, YouTube, Plex, Spotify) | Local Wi-Fi ECP (port 8060) + SSDP auto-scan | Yes (100% Local) |
| **Sonos Speakers** | Multi-room Audio (Play, Pause, Next, Mute, Volume) | Local Wi-Fi UPnP SOAP (port 1400) | Yes (100% Local) |
| **SwitchBot** | Curtains, Blind Tilt, Fingerbots, Locks, Vacuums, Fans, IR AC/TV | SwitchBot Open API v1.1 (HMAC-SHA256) | Cloud |
| **Wake-on-LAN** | Desktop PCs, Macs, Steam Decks, NAS & Homelab Servers | Local UDP Magic Packet (port 9) | Yes (100% Local) |
| **ESPHome / Tasmota / Shelly** | Garage Doors, Coffee Makers, Fans, Smart Plugs, Blinds, Switches | Direct Local Wi-Fi REST / HTTP GET | Yes (100% Local) |
| **Phone & Daily Presets** | Laundry Timer, Bedside Sleep DND, Desk Pomodoro, Car Mode, Wi-Fi Panel | Native Android Intents & AudioManager | Yes (100% Offline) |
| **Amazon Alexa** | Echo, Ring, Thermostats, Locks, Matter, Zigbee, Wi-Fi Routines | Voice Monkey v2 API, Routine URL Trigger, Alexa App | Cloud (Alexa) |
| **SmartThings / Hubitat / openHAB** | Zigbee, Z-Wave, Matter Switches, Locks, Scenes | Direct REST / Local Maker API | Hubitat & openHAB: 100% Local |
| **TP-Link Kasa & Tapo / Hue / LIFX / WLED / Aqara / IFTTT** | Smart Bulbs, Plugs, LED Strips, Hubs | Direct Local Wi-Fi / HTTPS Webhook | Kasa, Tapo, Hue, WLED: 100% Local |

---

## Security & Privacy Architecture

TapNC is designed with defense-in-depth for physical NFC triggers:

- **Trusted Sticker Pinning**: Every external tap verifies the sticker's hardware UID and a constant-time SHA-256 hash of its payload against either the phone's local trust store or the signed-in user's own Firestore tag catalog. Unfamiliar or modified stickers never run silently—they pause and display the exact actions and target IPs for explicit approval.
- **On-Device Encrypted Credential Vault**: Smart home platform tokens (Home Assistant, SwitchBot Token & Secret, Alexa Voice Monkey, SmartThings, Hubitat, TP-Link Tapo) and user-supplied AI API keys are encrypted with Android Keystore AES-256-GCM keys, excluded from device backups (`android:allowBackup="false"`), never written onto physical NFC tags, and automatically redacted from diagnostic logs.
- **Strict Network Boundaries**: Direct LAN commands (Kasa, Tapo, Roku, Sonos, Hubitat, ESPHome) accept only private RFC-1918 local Wi-Fi IPv4 addresses (or `.local` for ESPHome/mDNS). Outbound webhooks and custom AI endpoints reject cloud metadata (`169.254.169.254`), embedded URL credentials, public plaintext `http://`, and non-HTTP(S) schemes, and disable automatic HTTP redirects.
- **Hardened Diagnostic Debug Log**: Automatically strips secrets (API keys, auth headers, HMAC signatures, emails), neutralizes terminal escapes, hidden Unicode direction overrides, forged newlines, and spreadsheet formulas from untrusted tags, and enables **Privacy-Safe Export** by default to mask LAN IPs, MAC addresses, tag UIDs, and cloud user IDs before sharing to GitHub.
- **Local-First & Per-User Cloud Isolation**: Local Mode runs 100% on-device with zero cloud calls. When optional Google Cloud Sync is enabled, `firestore.rules` enforces default-deny access with strict per-user ownership checks, schema validation, and append-only execution logs.

See [SECURITY.md](SECURITY.md) for full details and vulnerability reporting instructions.

---

## Getting Started (Build from Source)

### Prerequisites
- **Android Studio** (Ladybug or newer) with Android SDK 36 and **JDK 21**
- An Android device with **NFC hardware** (Android 7.0 / API 24+) and **NTAG215** tags for physical testing
- *(Optional)* A **Firebase project** only if you want Google Sign-In, Cloud Firestore sync, and Built-in Firebase Gemini. TapNC builds and runs completely in **Local Mode** (with your own AI provider or local Ollama) without any Firebase setup.

### 1. Clone the Repository
```bash
git clone https://github.com/<your-username>/<your-repo>.git
cd <your-repo>
```

### 2. Optional: Configure Your Own Firebase Project (Skip for 100% Local Builds)
You can skip this entire step and build immediately if you only want **Local Mode + Bring Your Own AI (OpenAI, Claude, OpenRouter, Ollama, Direct Gemini API)**.

If you want optional Google Cloud Sync & Built-in Firebase Gemini:
1. Create a Firebase project in the [Firebase Console](https://console.firebase.google.com/).
2. Enable **Authentication (Google Sign-In)**, **Cloud Firestore**, **Firebase App Check**, and **Firebase AI Logic**.
3. Update `applicationId` in `app/build.gradle.kts` to your own unique package ID (e.g., `com.yourname.tapnc`).
4. Register your Android app + SHA-1/SHA-256 signing fingerprints in Firebase, then download your `google-services.json` and place it at `app/google-services.json` (gitignored so personal project credentials are never committed).
5. Copy `firebase_applet_config.example.xml` to `app/src/main/res/values/firebase_applet_config.xml` and fill in your Firestore database ID and reCAPTCHA site key.
6. Deploy the included security rules (`firestore.rules`) to your Firebase project.

### 3. Run Tests & Build Debug APK
```bash
# Run local JVM & Robolectric unit tests
./gradlew :app:testDebugUnitTest

# Build a debug APK
./gradlew :app:assembleDebug
```
The compiled APK will be generated at `app/build/outputs/apk/debug/app-debug.apk`.

---

## Tips & FAQ

- **Why does my phone need to be unlocked to tap a sticker?**
  Android disables the NFC reader while the screen is off or locked as a built-in OS security measure. Once unlocked, you do **not** need to open TapNC—just tap from your Home screen or any app.
- **How do I silence the phone's NFC "ding" when TapNC is closed?**
  TapNC's **Quiet Tap ON** setting mutes app vibration and silences Android's NFC chime whenever TapNC is open. When TapNC is closed, Android plays its system NFC chime before dispatching the tag:
  - **Samsung Galaxy**: Set the phone to Vibrate/Mute, or lower **System** volume in *Settings → Sounds and vibration → Volume*.
  - **Google Pixel**: Set the phone to Vibrate/Mute (or lower *Ring & notification* volume).

---

## AI Disclosure

- **Built with AI**: TapNC was built with AI-assisted development—including its architecture, Kotlin/Jetpack Compose UI, NFC & smart-home integrations, unit tests, security reviews, and documentation—guided, reviewed, and tested on-device by the repository maintainer.
- **Optional In-App AI**: TapNC includes an optional routine assistant that is **not required** to use the app. You can set AI to **Off**, use a self-hosted local model (**Ollama / LM Studio**), or connect your own API provider. User-supplied API keys are encrypted on-device in Android Keystore and are never committed to this repository.

## Contributors

- **Project Maintainer** — Product direction, feature design, hardware/NFC testing, and final review.
- **Gemini (Google AI Studio)** — AI development contributor (code generation, architecture, security auditing, testing, and documentation).

## Contributing

Contributions, bug reports, and new smart-home device presets are very welcome! Please read [CONTRIBUTING.md](CONTRIBUTING.md) and our [Code of Conduct](CODE_OF_CONDUCT.md) before opening a pull request.

## License

This project is licensed under the **MIT License**—see [LICENSE](LICENSE) for details.
