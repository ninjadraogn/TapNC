# Security Policy

## Supported Versions

Security fixes are applied to the latest commit on the `main` branch.

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for suspected security vulnerabilities.

Instead, report vulnerabilities privately via GitHub **Security Advisories** (*Security → Advisories → Report a vulnerability*) on this repository. Include:
- A clear description of the issue and affected files or NFC/network flows
- Steps to reproduce (e.g., crafted NDEF payload, intent, or network setup)
- Impact assessment and any suggested remediation

We aim to acknowledge reports within **72 hours** and provide a coordinated fix or mitigation promptly.

## Security Architecture Highlights

- **Physical Sticker Trust Pinning**: External NFC taps verify the sticker's hardware UID and a constant-time SHA-256 hash of its payload against the phone's local trust store or the signed-in user's own tag catalog. Unfamiliar or modified stickers pause and show their exact actions and target addresses before anything runs.
- **On-Device Encrypted Credential Vault**: Smart home tokens (Home Assistant, SwitchBot Token & Secret, Alexa Voice Monkey, SmartThings, Hubitat, TP-Link Tapo) and user-supplied AI API keys are encrypted with Android Keystore AES-256-GCM keys, excluded from backups (`android:allowBackup="false"`), and never written onto physical NFC tags.
- **Strict Network & App-Launch Boundaries**:
  - Direct local-LAN controllers (Kasa, Tapo, Roku, Sonos, Hubitat, ESPHome, openHAB) accept only private RFC-1918 Wi-Fi IPv4 addresses (or `.local` mDNS hostnames where supported) and reject embedded URL credentials (`user:pass@host`).
  - Outbound webhooks and custom AI endpoints reject loopback/cloud-metadata addresses, public cleartext `http://`, unsafe URI schemes (`javascript:`, `file:`, `intent:`, `tel:`, `sms:`), malformed headers, and automatic HTTP redirects.
  - App-launch actions validate strict package syntax and block system package installers and self-relaunch loops.
  - NFC JSON parsing enforces strict size (8 KB) and action-count (12 actions) caps.
- **Hardened Diagnostic Debug Log**:
  - **Plain-text only**: Entries never execute code, render HTML, or turn untrusted tag text into clickable links.
  - **Anti-forging & injection stripping**: Automatically strips terminal escape sequences (ANSI/OSC), hidden Unicode bidirectional override characters, NUL/control bytes, forged single-line newlines, and neutralizes spreadsheet formula prefixes (`=`, `+`, `-`, `@`) on export.
  - **Automatic Secret & Privacy Redaction**: Always strips API keys, Bearer/Basic headers, SwitchBot HMAC signatures, URL passwords, and emails. **Privacy-Safe Export** (ON by default) also masks private LAN IPs, MAC addresses, NFC tag UIDs, and cloud user IDs before sharing to public issue trackers.
  - **Security Audit Filter**: Blocked unfamiliar stickers, unsafe URLs/schemes, malformed headers, and disallowed app targets are logged under the dedicated `SECURITY` category.
- **Per-User Cloud Isolation**: Optional Cloud Firestore sync enforces default-deny security rules (`firestore.rules`) with per-user ownership checks, schema validation, and append-only execution logs.
