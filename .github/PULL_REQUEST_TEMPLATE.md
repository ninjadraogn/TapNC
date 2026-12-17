## Summary
Describe the changes in this pull request and link any related issue (`Closes #...`).

## Checklist
- [ ] `./gradlew :app:testDebugUnitTest` passes locally
- [ ] No hardcoded API keys, passwords, personal IPs, or signing keystores included
- [ ] NFC payload changes respect the 504-byte NTAG215 limit
- [ ] External NFC / network changes preserve tag trust pinning and URL/LAN validation
- [ ] New UI controls meet 48dp touch targets and accessibility labels
