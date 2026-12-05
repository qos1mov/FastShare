# FastShare Project Status

Last updated: 2026-12-05. Status categories are kept separate. No emulator run and no phone has been attached, so the emulator and physical-device columns are Not verified everywhere.

| Area | Implemented | Unit-tested | Integration-tested | Emulator-tested | Physical-device-tested | Blocked |
|------|-------------|-------------|--------------------|-----------------|------------------------|---------|
| Gesture state machine | Yes | Yes (51 tests) | n/a | Not verified | Not verified | No |
| Gesture classifier, landmark features | Yes | Yes (synthetic fixtures) | n/a | Not verified | Not verified | No |
| Camera mapping, observation mapper, frame stats | Yes | Yes | n/a | Not verified | Not verified | No |
| CameraX + MediaPipe controller, Hand Transfer screen | Yes | No (needs camera) | No | Not verified | Not verified | No |
| Capability profile (Hand Mode hidden or labelled, CPU delegate when degraded) | Yes | Yes (CapabilityProfileTest 17) | n/a | Not verified | Not verified | No |
| Backend devices, hashed tokens, pairing | Yes | Yes | Yes (Postgres) | n/a | n/a | No |
| Target-bound transfers, streamed upload checks, single-use grants | Yes | Yes | Yes (Postgres) | n/a | n/a | No |
| Paired drop correlation (window, wrong receiver, duplicate, replay, concurrent) | Yes | Yes (backend 15, Android DropTest 14) | No | Not verified | Not verified | No |
| Send without gesture fallback, labelled in en and uz | Yes | No | No | Not verified | Not verified | No |
| Authenticated WebSocket | Yes | Yes | No | Not verified | Not verified | No |
| API contract fixtures | Yes | Yes (19, parsed by Android ContractTest) | n/a | n/a | n/a | No |
| PostgreSQL / Redis stores, Alembic | Yes | n/a | Yes (7 integration tests) | n/a | n/a | No |
| S3 blob store | Yes | No | No | n/a | n/a | Yes (no S3 endpoint) |
| Android networking, Keystore token, 401 recovery | Yes | Yes | No | Not verified | Not verified | No |
| Streaming upload and verified download | Yes | Yes | No | Not verified | Not verified | No |
| Update check, startup gate, verified install | Yes | Yes (UpdateGateTest 5 plus checker, verifier, installer tests) | No | Not verified | Not verified | No |
| Robolectric UI tests at fontScale 2.0 | Yes | Yes (9 tests, sdk 34, one uz) | n/a | n/a | n/a | No |
| Model download task (pinned SHA-256, 30s/60s timeouts, loud failure naming URL and SHA) | Yes | n/a | n/a | n/a | n/a | No |
| Manifest permissions (unused Bluetooth removed) | Yes | n/a | n/a | Not verified | Not verified | No |
| R8 minified release (unsigned) | Yes | n/a | n/a | Not verified | Not verified | No |
| Repository validation (secrets, emoji, size) | Yes | Yes (test_repo_validate 24) | n/a | n/a | n/a | No |
| CI workflow (12 jobs, SHA-pinned, actionlint clean) | Yes | n/a | Not run on GitHub yet (pending push) | n/a | n/a | No |
| Configurable version, prod URL guard | Yes | n/a | Verified by local builds | n/a | n/a | No |
| Release signing (env-gated, v2 and v3) | Yes | n/a | Local signed build verified, digest matches | Not verified | Not verified | No |
| Auto-release job on push to main | Yes | n/a | Not run on GitHub yet | n/a | n/a | Yes (FASTSHARE_PROD_URL unset) |

Baseline re-verified 2026-12-04 after the ktlint commit and the fixes 61ac3de and 8247048: backend 110 unit and 7 integration tests pass; Android 187 unit tests (178 plain, 9 Robolectric) pass and the full Gradle run ends GRADLE_EXIT=0. After 8403570 the backend unit count is 134 (110 + 24 repo_validate tests).

Nothing has been pushed to origin main yet. Measured numbers live in `docs/TESTING.md`.

Measured 2026-12-05 at 5b273da: backend 134 unit and 7 integration pass; Android 187 (178 plain, 9 Robolectric) pass; full Gradle chain GRADLE_EXIT=0; actionlint clean. The first signed GitHub release is Blocked until FASTSHARE_PROD_URL is set. Back up ~/.fastshare/release offline: a lost key breaks in-place updates.
