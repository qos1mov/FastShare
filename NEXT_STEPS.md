# FastShare Next Steps

Resume from the first unchecked item. Every checked box is backed by a commit and a measured run recorded in `docs/TESTING.md`. Last updated 2026-12-06.

- [x] Stage A: audit, push rights, CI failure causes (YAML parse error at ci.yml:33, obsolete `sdkmanager tools`)
- [x] Gesture state machine fix, 51 tests
- [x] Backend restructure and security, durable stores, 19 contract fixtures
- [x] Android networking and identity, gallery and streaming transfer, CameraX + MediaPipe pipeline (hardware not verified)
- [x] Paired drop correlation: backend (15 tests, including replay and asyncio.gather concurrency) and Android DropTest (14 fake-event tests); fallback labelled in en and uz (83a9ebd, fbff836)
- [x] Update system: checker, verifier, installer, startup gate (UpdateGateTest 5), UpdateFlow (419af72, 8a5908f)
- [x] Capability profile gating Hand Mode; Gallery and transfer never gated (8a5908f)
- [x] Stage 3: Robolectric Compose UI tests at fontScale 2.0 (9 tests, sdk 34, one uz case) (843f733)
- [x] Stage 4: removed the 7 resources lint reported as unused (4 strings in both locales, unused adaptive icon set); UnusedResources 0 (f7bcad3)
- [x] Stage 5: R8 keep rules (Moshi reflection, Retrofit, MediaPipe, protobuf, litertlm dontwarn), minified assembleRelease green, ABIs arm64-v8a, armeabi-v7a, x86, x86_64
- [x] Stage 6: ktlint plugin 12.1.2 with ktlint 1.3.1, android_studio style, Composable naming allowed (0734240 plugin, then a formatting-only commit); ktlintCheck, 187 tests, lint 0 errors and assembleDebug green afterwards
- [x] Stage 7a: baseline re-verified after the ktlint commit (backend 110 unit + 7 integration; Android 178 + 9 Robolectric; full Gradle run GRADLE_EXIT=0); DownloadHandModel timeouts and IOException wrapping (61ac3de); unused Bluetooth permissions removed (8247048)
- [x] Stage 7b: scripts/ci/repo_validate.py (secrets, keystores, password literals, emoji, files over 5 MB; binary skipped) with 24 tests in backend/tests/test_repo_validate.py; OK on 149+ tracked files (8403570)
- [x] Stage 7c: ci.yml rewritten (c07953e): 11 jobs, all actions SHA-pinned (checkout v7.0.1, setup-python v7.1.0, setup-java v6.3.0, setup-android v4.0.4, setup-gradle v6.4.1, cache v6.1.0, upload-artifact v7.0.2, download-artifact v8.0.2), always() summaries; not yet run on GitHub
- [x] Stage 7d: configurable version and prod URL guard (705b06b); release signed only when the 4 keystore env vars are set (53b24da)
- [x] Stage 7e: release keystore generated at ~/.fastshare/release (outside git), 4 secrets and FASTSHARE_RELEASE_CERT_SHA256 set; local signed build verified
- [x] Stage 7f: auto-release job in ci.yml on push to main (393c58e), tag-collision warning (1d11e77); actionlint 1.7.12 clean (checksum verified)
- [x] Stage 8: docs BUILD, RELEASE, PRIVACY, TROUBLESHOOTING; API.md matches the 20 operations in /openapi.json (5b273da); SECURITY, TESTING, DEVICE_COMPATIBILITY, README, ARCHITECTURE updated
- [x] FASTSHARE_PROD_URL repository variable set; it equals the Funnel URL (checked 2026-12-07)
- [x] Automatic mandatory updates: release_sync timer on the server, own-host APK route, blocking update screen; no Settings page, no bottom bar, floating Gallery/Devices switch
- [ ] Back up ~/.fastshare/release offline (user action)
- [ ] Stage 9: self-review of ce2f8ed..HEAD
- [ ] Stage 10: final verification, push to origin main, green CI

## Final production mission (FastShare_FINAL_PRODUCTION_PROMPT.md)

- [x] Stage A (2026-12-06): baseline and triage; Hand Transfer work committed; measured table in docs/TESTING.md (backend 140 unit + 7 integration, Android 246 tests incl. 9 Robolectric, GRADLE_EXIT=0, repo_validate OK; actionlint not run, tool missing)
- [x] Stage B: finish and harden Hand Transfer (no GAP left in docs/HAND_TRANSFER.md: 14 COVERED, 15 FIXED, 7 NOT VERIFIED)
  - [x] StallWatchdog: a stalled camera times a held photo out; repeated CANCELLED withdraws once (07d52d5)
  - [x] Exhaustive gesture, rearm, receiver choice and session tables; docs/HAND_TRANSFER.md matrix (90ca4c5, a95c3e4)
  - [x] Client RetryPolicy: create keeps one Idempotency-Key, download restarts, failed PUT not replayed, 429 Retry-After (f2443ed)
  - [x] Backend per-device limit on /api/v1/transfers, 429 + Retry-After; registration Retry-After (6fd6ff4)
  - [x] docs/API.md == /openapi.json contract test, Rate limits section (d398fe0)
  - [x] Emulator host literal removed from tracked code: debug default http://127.0.0.1:8000/ with adb reverse; repo_validate rule host
  - [x] Idempotency-Key reused with a different payload returns 409 (9bc45e1); keyset pagination of GET /api/v1/devices (7305156)
  - [x] Camera permission: CameraAccessPolicy (ASK/BLOCKED), Open Settings after a permanent denial, re-check on ON_RESUME; StringParityTest for values/ vs values-uz/
  - [x] Typed camera failures: in use, disabled, no front camera, model (039cc60)
  - [x] Camera lifecycle: TrackingResourcesTest, HandShareLifecycle (20045f0), held expiry after process death (139606e), coroutine cancel (72674ba); orientation portrait-locked
  - [x] DropChainTest: full drop and cancel through real HandDropSession/RealDropPort/TransferRepository over a fake backend (Android 286 tests)
  - [x] Large file constant-memory, per-MIME, EXIF decision, storage full, typed UI errors, MediaStore 26-28 (6515d95, 6e4409e, 633735d, 08df31f, 90ebab2); decline and clock skew (b796b58); send without gesture for every HandModeSupport (c247eb6)
- [x] Step 4: home server via Tailscale Funnel: systemd user units active, public smoke passed (scripts/smoke_public.py, cd46e33), CI release v0.1.129 signed APK verified (apksigner OK, cert matches FASTSHARE_RELEASE_CERT_SHA256, Funnel URL in dex, no loopback, cleartext off); phone checklist NOT VERIFIED until the user reports
- [ ] Stage C: backend production hardening
- [ ] Stage D: Android production hardening (incl. the 25 lint warnings)
- [ ] Stage E: CI/CD and release (push to a branch, green GitHub CI)
- [ ] Stage F: documentation and compliance
- [ ] Stage G: self-review and independent verification
- [ ] Stage H: final verification and ship
<!-- stage-gh -->
- [x] Stages C-H: Docker image, CodeQL/dependency review/Dependabot, lint 0 warnings, CHANGELOG/notices/OPERATIONS/PLAY_STORE, hostile review and clean clone (docs/REVIEW.md), docs/FINAL_REPORT.md
- [ ] Phone checklist in docs/FINAL_REPORT.md (user action; NOT VERIFIED until reported)
