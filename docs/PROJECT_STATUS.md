# FastShare Project Status

Last updated: 2026-12-09 (after v0.1.150). Automated checks and on-device behaviour are kept apart: **nothing here has been run on a physical phone yet**, so every device column is "Not verified". Measured numbers: `docs/TESTING.md`. Release history: `CHANGELOG.md`. Final exit criteria: `docs/FINAL_REPORT.md`.

| Area | Implemented | Automated tests | On a phone |
|------|-------------|-----------------|------------|
| Backend: devices, hashed tokens, pairing, transfers, WebSocket, gesture correlation, update metadata, preload parts | Yes | Unit + integration (Postgres, Redis); line coverage over 90% | n/a |
| Gallery, Devices, pairing by code, send without gesture | Yes | Unit + Robolectric | Not verified |
| Hand Mode: MediaPipe tracking, One Euro filter, drop correlation | Yes | Unit | Not verified |
| Encrypted speculative preload on grab, receiver verifies before saving | Yes | Unit + integration | Not verified |
| Direct Wi-Fi path (NSD discovery, pinned TLS) racing the server relay | Yes | Unit | Not verified |
| Motion and feel: sub-pixel carry, spring landing, glass tiers, haptics, ringer-aware sound, reduced-motion | Yes | Unit | Not verified |
| Mandatory in-app update with hash, package and signing-certificate checks | Yes | Unit (mutants killed) | Not verified |
| Brand: monochrome adaptive icon (with themed layer), system splash, animated `BrandSplash` | Yes | Build and lint | Not verified |
| CI (one workflow per push), signed release, home-server republish, public smoke test | Yes | Runs on GitHub | n/a |
| CodeQL (pull requests, weekly), dependency review, Dependabot | Yes | Runs on GitHub | n/a |

Latest local run (Android, at d6463fd): ktlint, lint, 544 unit tests (0 failures, 0 skipped), debug and release builds all green.

## Known limits
- Phone behaviour (smoothness, Wi-Fi path, haptics, glass on Android 12/13+, splash) is NOT VERIFIED; it needs the `docs/HARDWARE_TEST_PROTOCOL.md` run on two phones.
- Self-update cannot ship on Google Play (`docs/PLAY_STORE.md`).
- The home server runs only while its PC is on and awake.
- Phones on v0.1.130 or older need one manual install of a newer APK.
