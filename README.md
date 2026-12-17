# TapNC

**TapNC** is an open-source Android smart-home NFC automation console built with **Kotlin** and **Jetpack Compose** for **NTAG215** NFC tags (504-byte NDEF capacity). Tap a sticker anywhere in your home to control local Wi-Fi smart lights and home automation routines—invisibly in the background, across multiple phones, and without cloud latency.

---

## Features

- **No-App Invisible Background Tap**: Unlock your phone and tap a trusted sticker from your Home screen or any app—TapNC executes your routine transparently in the background without opening the app UI.
- **Quiet Tap Mode**: Mutes TapNC's vibration and suppresses Android's foreground NFC chime via `NfcAdapter.enableReaderMode` (`FLAG_READER_NO_PLATFORM_SOUNDS`).
- **Direct Local Wi-Fi Smart Light Control**:
  - **TP-Link Kasa** (e.g., KL125, HS105, EP10, KP400, KP405): Automatic LAN UDP discovery and instant local control—no cloud or password needed.
  - **TP-Link Tapo** (e.g., L535 and KLAP v2 bulbs/plugs): Direct encrypted local Wi-Fi control with credentials stored exclusively in Android Keystore (AES-256-GCM) on-device, never written to NFC stickers.
  - **Aqara, Philips Hue, LIFX, Home Assistant, Shelly, WLED, and IFTTT**: Guided presets for local LAN webhooks and cloud triggers.
- **Multi-Phone Household Support**:
  - **Guest Tap Mode**: Other Android phones with TapNC installed can tap your home stickers without Google Sign-In and with zero cloud database access.
  - **Universal Web Link Mode**: Write standard NFC Forum URI tags (e.g., IFTTT Webhooks) so even phones without TapNC installed—including iPhones—can trigger lights.
- **Full NTAG215 Hardware Lab**:
  - Live 504-byte NDEF payload budget meter with automatic JSON minification and AAR (Android Application Record) sizing.
  - 135-page NTAG215 memory hex inspector, read-back write verification, batch cloning, 32-bit PWD/PACK write protection, erase, and irreversible read-only locking.
  - Smart sticker behaviors: **Single Routine**, **On ↔ Off Toggle**, and **Time-of-Day Schedule** (either embedded on the tag or bound per-UID).
- **Cloud Sync & AI Routine Builder**:
  - Optional Google Sign-In syncs routines, registered tags, and execution history per user via Cloud Firestore.
  - Built-in AI Routine Builder (via Firebase AI Logic) helps design scenes and compact oversized JSON payloads to fit under 504 bytes.
- **Built-in Diagnostic Logs & `?` Help Guides**: Exportable, secret-redacted diagnostic logs and tap-to-read `?` guides across every screen.

---

## Supported Smart Lights & Platforms

| Platform / Brand | Connection Method | Works Without Cloud? | Multi-Phone Guest Tap |
|---|---|---|---|
| **TP-Link Kasa** (KL125, HS105, EP10, KP400, KP405) | Direct Local Wi-Fi (XOR TCP/UDP) | Yes | Instant (after first-tap trust) |
| **TP-Link Tapo** (L535 & KLAP v2 bulbs/plugs) | Direct Local Wi-Fi (KLAP v2) | Yes | Prompts once to save TP-Link login on-device |
| **Home Assistant / Shelly / WLED / Hue** | Local LAN HTTP / Webhook | Yes | Instant (after first-tap trust) |
| **Aqara / IFTTT / LIFX** | HTTPS Webhook | Cloud | Works on TapNC Android & iPhone (Web Link mode) |

---

## Security & Privacy Architecture

TapNC is designed with defense-in-depth for physical NFC triggers:

- **Trusted Sticker Pinning**: Every external tap verifies the sticker's hardware UID and a constant-time SHA-256 hash of its payload against either the phone's local trust store or the signed-in user's own Firestore tag catalog. Unfamiliar or modified stickers never run silently—they pause and display the exact actions and target IPs for explicit approval.
- **On-Device Encrypted Credential Vault**: TP-Link Tapo credentials are encrypted with an Android Keystore AES-256-GCM key, excluded from device backups (`android:allowBackup="false"`), never written onto NFC tags, and automatically redacted from diagnostic logs.
- **Strict Network Boundaries**: Direct Kasa/Tapo commands accept only private RFC-1918 local Wi-Fi IPv4 addresses. Outbound webhooks reject loopback, cloud metadata (`169.254.169.254`), embedded URL credentials, and non-HTTP(S) schemes, and disable automatic HTTP redirects.
- **Per-User Cloud Isolation**: `firestore.rules` enforces default-deny access with strict per-user ownership checks, schema validation, and append-only execution logs. Guest Tap Mode performs zero Firestore calls.

See [SECURITY.md](SECURITY.md) for full details and vulnerability reporting instructions.

---

## Getting Started (Build from Source)

### Prerequisites
- **Android Studio** (Ladybug or newer) with Android SDK 36 and **JDK 17**
- An Android device with **NFC hardware** (Android 7.0 / API 24+) and **NTAG215** tags for physical testing
- A **Firebase project** if you want Cloud Firestore sync, Google Sign-In, and Firebase AI Logic

### 1. Clone the Repository
```bash
git clone https://github.com/<your-username>/<your-repo>.git
cd <your-repo>
```

### 2. Configure Your Own Firebase Project (Required for Your Own Forks/Builds)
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

## Contributing

Contributions, bug reports, and new smart-light presets are very welcome! Please read [CONTRIBUTING.md](CONTRIBUTING.md) and our [Code of Conduct](CODE_OF_CONDUCT.md) before opening a pull request.

## License

This project is licensed under the **MIT License**—see [LICENSE](LICENSE) for details.
