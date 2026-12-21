## Summary
Describe the changes in this pull request and link any related issue (`Closes #...`).

## Checklist
- [ ] `./gradlew :app:testDebugUnitTest` passes locally
- [ ] No hardcoded API keys, passwords, personal IPs, or signing keystores included
- [ ] NFC payload changes respect target tag capacity limits (144B NTAG213 / 504B NTAG215 / 888B NTAG216)
- [ ] External NFC / network changes preserve tag trust pinning, URL/LAN validation, and diagnostic log sanitization
- [ ] New UI controls meet 48dp touch targets and accessibility labels
- [ ] AI assistance disclosed below (if any AI coding tools were used to write or edit this PR)

## AI Assistance Disclosure
*(State "None" or briefly describe how AI tools were used and how the output was reviewed/tested.)*
