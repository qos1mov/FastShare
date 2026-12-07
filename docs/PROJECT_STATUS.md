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

## Self-review of ce2f8ed..HEAD (2026-12-05)

Grep: `git grep -nE 'TODO|FIXME|readBytes|@Ignore|pytest\.skip|print\(|10\.0\.2\.2' -- . ':!ROADMAP.MD'`, plus each manifest permission checked against app code.

| Hit | Verdict |
|-----|---------|
| TODO, FIXME, @Ignore, pytest.skip, print( | No hits in code |
| readBytes | No hit in code. `docs/ENGINEERING_PLAN.md:13` states the rule (no readBytes on transfer paths); `docs/PROJECT_AUDIT.md` T1 records the old defect replaced by streaming |
| Emulator host address literal | Removed from tracked code: debug default is `http://127.0.0.1:8000/` with `adb reverse`; repo_validate rule `host` fails on it in code files |
| INTERNET | Required by OkHttp and Retrofit |
| CAMERA, READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED, READ_EXTERNAL_STORAGE | Used by Hand Mode and the gallery |
| REQUEST_INSTALL_PACKAGES | Used by `UpdateInstaller` and `InstallStatusReceiver` (PackageInstaller session the user confirms) |
| ACCESS_NETWORK_STATE | Unused by app code; removed from the app manifest. The merged manifest still gets it from transport-runtime and transport-backend-cct |
| BLUETOOTH, BLUETOOTH_CONNECT, BLUETOOTH_SCAN | Unused; removed earlier (8247048) |

- Stage B close-out (2026-12-07): HEAD 72674ba, 6 local commits ahead of origin/main (unpushed). Backend 223 unit + 7 integration; Android 342 tests, lint 0 errors / 13 warnings, GRADLE_EXIT=0. HAND_TRANSFER: 14 COVERED, 15 FIXED, 7 NOT VERIFIED, 0 GAP. Next: Step 4 (Funnel home server, signed APK), then Stages C-H.
<!-- stage-gh -->
Stages C-H are complete; exit criteria and evidence are in docs/FINAL_REPORT.md. Physical-device columns stay Not verified until phones report.
