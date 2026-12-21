# Contributing to TapNC

Thank you for your interest in contributing to **TapNC**! Contributions of all kinds—bug fixes, new local smart-home device controllers, documentation improvements, and tests—are warmly welcomed.

## How to Contribute

1. **Fork the repository** and create a feature branch from `main`:
   ```bash
   git checkout -b feat/your-feature-name
   ```
2. **Keep changes focused and modular**:
   - Follow standard Kotlin and Jetpack Compose / Material 3 conventions.
   - Maintain accessible `48.dp` minimum touch targets and meaningful `contentDescription` labels on interactive controls.
   - Respect target NFC tag capacity limits (**144B NTAG213**, **504B NTAG215**, **888B NTAG216**) when changing tag payload formats.
3. **Verify security & privacy**:
   - Never hardcode API keys, passwords, personal IPs, or signing keystores.
   - Never write credentials onto NFC tags or print secrets to logs.
   - Any new outbound network or NFC tag execution path must preserve sticker trust pinning, URL/LAN validation, and diagnostic log sanitization.
4. **Run the unit test suite** before opening a PR:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```
5. **Open a Pull Request** using the repository's PR template describing what changed, why, and how it was tested.

## Reporting Bugs

Please use the **Bug Report** issue template and include:
- Phone model and Android version
- Smart device, hub, or platform (if applicable) and NFC chip type (e.g., NTAG213, NTAG215, NTAG216, MIFARE, DESFire)
- Exported TapNC Diagnostic Log with **Privacy-Safe Export** enabled (masks secrets, LAN IPs, MAC addresses, Tag UIDs, and User IDs)

## AI-Assisted Contributions

AI-assisted pull requests are welcome as long as you:
- Disclose AI assistance in your pull request description.
- Review and understand every line of code you submit, verify there are no secrets or personal data included, and run `./gradlew :app:testDebugUnitTest`.

## Community Standards

By participating in this project, you agree to abide by our [Code of Conduct](CODE_OF_CONDUCT.md).
