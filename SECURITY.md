# Security Policy

## Supported Versions

Security fixes are applied to the latest version on the default branch.

## Reporting a Vulnerability

If you discover a security vulnerability in **TapNC**, please **do not** open a public GitHub issue with exploit details.

Instead:
1. Use GitHub's **Private Vulnerability Reporting** ("Security" tab → "Report a vulnerability") if enabled on this repository, or
2. Contact the repository maintainer privately through GitHub with:
   - A clear description of the issue and potential impact
   - Steps to reproduce or a minimal proof of concept
   - Any suggested remediation

We aim to acknowledge security reports within 72 hours and coordinate a fix before public disclosure.

## Built-In Security Model

TapNC applies the following safeguards by default:

- **NFC Sticker Trust Pinning**: Unrecognized or modified NFC stickers never execute silently in the background. Both signed-in and Guest Tap Mode require constant-time SHA-256 UID+payload verification or explicit user confirmation.
- **Exported Component Hardening**: External NFC entry points validate `ACTION_NDEF_DISCOVERED`, a non-empty hardware UID, and `Ndef` tech support before reading or forwarding intents.
- **Credential Protection**: Local smart-bulb credentials (e.g., TP-Link Tapo) are encrypted with Android Keystore (AES-256-GCM), excluded from backups (`android:allowBackup="false"`), never written to NFC stickers, and never logged.
- **Network & URL Validation**: Direct Kasa/Tapo LAN controllers accept only private RFC-1918 IPv4 addresses. Outbound webhooks block loopback, cloud metadata (`169.254.169.254`), embedded credentials, and unsafe URI schemes, and disable automatic HTTP redirects.
- **Cloud Data Isolation**: `firestore.rules` enforces default-deny rules with strict per-user ownership and schema validation.
