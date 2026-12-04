# FastShare Project Audit

Baseline commit: `ce2f8ed` (main, equal to origin/main at audit time).
Audit date: 2026-12-04. Every finding below was read in the actual source, not copied from older docs.

## 1. Baseline evidence (verbatim)

### Android unit tests (`./gradlew testDebugUnitTest`)

```
GestureStateMachineTest > openHandAwayFromReceiverCancels FAILED
GestureStateMachineTest > grabRequiresConsecutiveFrames FAILED
GestureStateMachineTest > releaseNearReceiverInitiatesTransfer FAILED
6 tests completed, 3 failed
```

Assertion messages:

- `expected:<HOLDING> but was:<APPROACHING_PHOTO>` (grabRequiresConsecutiveFrames)
- `expected:<APPROACHING_PHOTO> but was:<HAND_DETECTED>` (releaseNearReceiverInitiatesTransfer)
- `expected:<HOLDING> but was:<APPROACHING_PHOTO>` (openHandAwayFromReceiverCancels)

### Android lint (`./gradlew lintDebug`)

`0 errors, 33 warnings`. By issue: GradleDependency 12, UnusedResources 11, ObsoleteLintCustomCheck 3, UnusedAttribute 1, SelectedPhotoAccess 1, ObsoleteSdkInt 1, MonochromeLauncherIcon 1, LockedOrientationActivity 1, DiscouragedApi 1, DataExtractionRules 1.

### Android build (`./gradlew assembleDebug`)

Succeeds. The output is `app/build/outputs/apk/debug/app-debug.apk` (21,099,494 bytes).

### CI (GitHub Actions, qos1mov/FastShare)

The last 10 runs on main all failed (one was cancelled).

- **Runs 47294126275 and 47293463178 (0 s, no logs):** "This run likely failed because of a workflow file issue". Reproduced locally with PyYAML: `ScannerError: while scanning a simple key in ci.yml line 33 ... could not find expected ':' line 34`. The inline `python -c "` body starts at column 1 and breaks the `run: |` block scalar.
- **Earlier runs (18-27 s):** job `android`, step `Setup Android SDK`. `sdkmanager tools` reports `Warning: Failed to find package 'tools'`, then `Error: The process '.../sdkmanager' failed with exit code 1` (android-actions/setup-android@v3).

### Environment

- JDK: OpenJDK 17.0.21.
- Android SDK: platforms android-36 and android-37.0; build-tools 35.0.0, 36.0.0 and 37.0.0.
- Gradle: wrapper 8.11.1. AGP 8.7.2, Kotlin 2.0.21.
- Backend Python: 3.14.9 (backend/.venv).
- Docker: not installed.
- Local services: PostgreSQL 18.6 (pg_ctl), Valkey 9.1.2 (redis-server).
- Devices: `adb devices` lists none.
- GitHub: `gh` is authenticated as `mrdevs2011`, with repo permissions `push: true, admin: true` on the private repo qos1mov/FastShare. `git push --dry-run origin main` reports `Everything up-to-date`.

## 2. Android defects

### Gesture

- **G1 (critical)** `gesture/GestureStateMachine.kt:69` sets `lastObservationTimeMs` before `handleTrackingLoss` computes `nowMs - lastObservationTimeMs` (:162). The elapsed time is therefore always 0, so TRACKING_LOST can never be reached and a held photo is never cleared when the hand disappears.
- **G2** `GestureStateMachine.kt:76-80`: from IDLE, TRACKING_LOST or CANCELLED, a frame that already has `nearPhotoId` only reaches HAND_DETECTED. Its photo proximity is discarded, which causes failure `expected:<APPROACHING_PHOTO> but was:<HAND_DETECTED>`. The test's expectation matches the roadmap spec (approaching a photo is a property of the frame), so the logic is wrong, not the test.
- **G3** `GestureStateMachine.kt:105`: GRABBING is a transient state that needs an extra frame to reach HOLDING. After the grab is confirmed on frame N, the machine still reports GRABBING on frame N and only reports HOLDING on frame N+1. Combined with G2, the third closed frame leaves the machine in APPROACHING_PHOTO. The tests expect HOLDING once the configured minimum number of grab frames is met, which matches the spec (`minFramesForGrab` consecutive frames confirm a grab).
- **G4** No protection against duplicate, out-of-order or backwards timestamps. Any timestamp is accepted.
- **G5** Opening the hand away from a receiver while HOLDING cancels after only `minFramesForRelease` frames. Tracking-loss cancellation is broken (G1), so only an open palm can cancel.
- **G6** Receiver proximity has no hysteresis: a single frame with `nearReceiverId == null` drops APPROACHING_RECEIVER back to MOVING (:135).
- **G7** `TRANSFER_INITIATED` is terminal, but `CANCELLED` re-enters HAND_DETECTED on the next frame (:78). There is no explicit transition table.
- **G8** The machine is never driven by real input. `ui/handtransfer/HandTransferScreen.kt:51` keeps `gestureState` constant.

### Hand tracking and camera

- **H1** MediaPipe is commented out (`app/build.gradle.kts:91`). No CameraX code exists; the CameraX artifacts are declared but unused.
- **H2** `HandTransferScreen.kt:94-107` shows a placeholder box instead of a camera preview, and its text says the pipeline is pending.

### Network

- **N1** `network/FastShareApi.kt:59`: the base URL `http://10.0.2.2:8000/` is hardcoded and used as the default for every build type.
- **N2** `FastShareApi.kt:62-63`: `HttpLoggingInterceptor` runs at BASIC level in release builds too.
- **N3** `FastShareApi.create()` builds a new OkHttpClient each time it is called. It is called from `GalleryScreen.kt:53`, `DevicesScreen.kt:46` and the `DeviceSession` default argument (`DeviceSession.kt:17`).
- **N4** `res/xml/network_security_config.xml:5-9` allows cleartext to 10.0.2.2, localhost and 127.0.0.1 in all builds, including release.
- **N5** No retry policy, no error classification, no WebSocket client, no connectivity handling.

### Identity and session

- **D1** `device/DeviceSession.kt:19`: the bearer token is stored in plain SharedPreferences.
- **D2** `DeviceSession.kt:39`: the app version is hardcoded as `"0.1.0"` instead of BuildConfig.
- **D3** No recovery on 401 and no token expiry handling. The `expires_in` value is parsed but never used.

### Transfer

- **T1** `transfer/TransferRepository.kt:37`: `readBytes()` loads the whole image into memory. The 50 MB limit is checked only after loading (:39).
- **T2** `TransferRepository.kt:75`: a new `OkHttpClient()` is created per download.
- **T3** `TransferRepository.kt:77`: the download URL is built from the hardcoded `DEFAULT_BASE_URL`, not from configuration.
- **T4** `TransferRepository.kt:80-82`: the blocking `execute()` call is not cancelled with the coroutine, `bytes()` reads the full body, and the response is never closed.
- **T5** The SHA-256 of the downloaded file is never verified before saving.
- **T6** `TransferRepository.kt:96-104`: if the write fails after `insert`, the IS_PENDING MediaStore entry is left behind. The client-supplied `filename` is used unsanitized as DISPLAY_NAME.
- **T7** No idempotency, no double-submit guard, no progress, no history.

### Gallery and UI

- **U1** `ui/gallery/GalleryScreen.kt:111`: the transfer target is `online.firstOrNull()`. The user cannot choose the receiver, so a photo can go to an arbitrary online device. If no device is online, it creates an unbound transfer (`Uploading (no target)`).
- **U2** `gallery/GalleryRepository.kt:22`: hard limit of 200 images, no pagination, no handling of partial access on Android 14 or later (lint `SelectedPhotoAccess`), no handling of deleted URIs.
- **U3** `GalleryScreen.kt:182`: `AsyncImage(model = image.uri)` loads images without an explicit thumbnail size.
- **U4** `ui/devices/DevicesScreen.kt:84-90`: an unbounded `while(true)` loop polls every 15 s while the screen is composed. Line 113 shows the internal URL to users.
- **U5** Hardcoded English strings: GalleryScreen.kt:97,100,105,112,122-125,135,140,157,164,170; DevicesScreen.kt:61,68,97,113,132,164; HandTransferScreen.kt:68,74,83-86,103,105,111,127,137,142; SettingsScreen.kt:13. There is no Uzbek locale.
- **U6** `ui/settings/SettingsScreen.kt` is a placeholder with one Text.
- **U7** `AndroidManifest.xml:39`: portrait orientation is locked (lint warnings). No dataExtractionRules.
- **U8** `FastShareApp.kt:8`: the Application class is empty, with no shared dependency container.

### Build and release

- **B1** `app/build.gradle.kts`: release has no signingConfig. `proguard-rules.pro` has no keep rules for Moshi reflection (`KotlinJsonAdapterFactory`) or Retrofit, so R8 would likely break JSON parsing in release (assembleRelease not yet verified).
- **B2** No ktlint or formatting check, and only one test class.

## 3. Backend defects

- **S1 (high)** `app/main.py:17-23`: CORS uses `allow_origins=["*"]` together with `allow_credentials=True`.
- **S2 (high)** `app/services/store.py:16`: raw bearer tokens are used as dictionary keys. They never expire, there is no rotation and no revocation.
- **S3 (high)** `app/api/devices.py:17-20`: registration is unauthenticated with no rate limit, so it can be abused without bound.
- **S4 (high)** `app/api/devices.py:29-31`: any registered device can list every online device, including names (no pairing scope).
- **S5 (critical)** `app/api/transfers.py:94-96`: any authenticated device that knows an unbound transfer id can accept it and bind itself as the target. `transfers.py:40-42` leaks unbound transfer metadata to any device (the authorization branch is `pass`).
- **S6 (critical)** `transfers.py:115`: for an unbound transfer, the download check is skipped entirely, so any authenticated device can download it, and only an id is needed.
- **S7** `transfers.py:100-107`: reject has no state check. A COMPLETED or FAILED transfer can be set to REJECTED, and the source can never cancel.
- **S8** `transfers.py:117-129`: download is allowed in READY and OFFERED states (before accept). No single-use grant, no replay protection, and the state never reaches COMPLETED.
- **S9** `models/transfer.py` declares `expires_at`, but nothing enforces it and no cleanup deletes files in `/tmp/fastshare_uploads`.
- **S10** `transfers.py:46-82`: the upload is chunked but has no MIME allowlist and no magic-byte check. The declared `size_bytes` is not compared with the received size. `UPLOAD_DIR` is created at import time.
- **S11** `models/transfer.py:21-25`: `target_device_id` is optional, `checksum_sha256` is not checked to be 64 hex characters, and `filename` has no length or character validation (it is reflected in the download `filename=`).
- **S12** `store.py`: no locking. Check-then-set races are possible on accept and reject.
- **W1 (high)** `main.py:85-93`: `drag_state` is broadcast to every connected device when the target is missing or offline.
- **W2** `main.py:95-103`: `transfer_offer` relays any `transfer_id` and `filename` without checking that the sender owns the transfer, which allows forged offers.
- **W3** `main.py:107-108`: `except Exception: pass` swallows every error silently. There is no schema validation, no message size limit, no ping timeout, and no auth timeout (the socket is accepted before auth and waits indefinitely).
- **W4** `main.py:29`: a global in-process dictionary holds connections, which cannot support more than one worker.
- **P1** `requirements.txt`: `python-jose` and `passlib` are imported nowhere. `websockets==14.1` and `pydantic==2.10.3` are pinned versions that may lack Python 3.14 wheels.
- **P2** No tests, no lint or type configuration, no config module (hardcoded limits and paths), no health or readiness split, no structured logging.
- **P3** The `Dockerfile` runs as root with no healthcheck. `docker-compose.yml` has only the API, with no Postgres, Redis or object store.
- **C1 (API contract)** `/v1/version` returns fields that do not match the update metadata the roadmap requires (no apkUrl, SHA-256 or cert). Android `FastShareApi.upload` returns `Map<String, Any>`, an untyped contract.

## 4. Documentation drift

- `README.md:20-22` and `docs/STATUS.md:16,21` mark the gesture tests and CI as Done. At baseline, 3 of 6 tests fail and every recent CI run fails.
- `docs/ARCHITECTURE.md:37` names Kotlin/Ktor as the backend, but it is FastAPI.
- `docs/SECURITY.md:14-18` claims short-lived tokens, receiver accept before download and token binding. None of these are implemented (see S2, S6 and S8).

## 5. Fix log

Each entry records the defect id, the commit and the test that proves the fix. This section is filled in as fixes land.

## 6. CI failure root cause (confirmed 2026-12-04)

Classification: code problem in `.github/workflows/ci.yml`, not an external block. `gh api repos/qos1mov/FastShare/actions/permissions` returns `{"enabled":true,"allowed_actions":"all","sha_pinning_required":false}`.

- Runs 47294126275 and 47293463178 (0 s, `log not found`): actionlint v1.7.7 reports `.github/workflows/ci.yml:33:0: could not parse as YAML: yaml: line 33: could not find expected ':' [syntax-check]`. The inline Python body at line 33 starts at column 1 and ends the `run: |` block scalar.
- Run 47293070783 and earlier: job `android`, step `Setup Android SDK` (android-actions/setup-android@v3) runs `sdkmanager tools`, which logs `Warning: Failed to find package 'tools'` and then `Error: The process '/usr/local/lib/android/sdk/cmdline-tools/16.0/bin/sdkmanager' failed with exit code 1`. The obsolete `tools` package no longer exists in current cmdline-tools.

Fix plan: rewrite ci.yml (plan step 9), moving the backend smoke test into pytest instead of inline Python, and install SDK packages explicitly (`platforms;android-36`, `build-tools;36.0.0`) without the `tools` package.

## 7. Stage B1 fix record (GestureStateMachine)

- G1: elapsed time is now read from the last confident-hand timestamp before the clock is advanced; tracking loss beyond `trackingLostTimeoutMs` cancels a held photo (tests at timeout, -1 ms, +1 ms).
- G2: a first frame near a photo enters APPROACHING_PHOTO, and a closed first frame already counts toward the grab.
- G3: HOLDING is reached on the frame that completes `minFramesForGrab`.
- G4: duplicate and backwards timestamps are dropped and never restart a timeout.
- G5/G6: release and receiver loss require consecutive frames; receiver and grab scores use hysteresis.
- G7: explicit `LEGAL_TRANSITIONS` table; RELEASED and CANCELLED are terminal until `reset()`.

Test expectation changes and why:
- State names follow the plan: GRABBING becomes GRAB_CONFIRMING, APPROACHING_RECEIVER becomes NEAR_RECEIVER, TRANSFER_INITIATED becomes RELEASED.
- `grabRequiresConsecutiveFrames`: after two closed frames the expected state is GRAB_CONFIRMING instead of APPROACHING_PHOTO, because the plan adds that explicit confirming state. The final expectation (HOLDING on the third frame) is unchanged.
- The old tests fed timestamp 1000 twice (`obs()` default `t = 1000` and `repeat` with `i = 0`). Under the G4 fix the second frame is a duplicate and is dropped, so the rewritten tests use strictly increasing timestamps. The final expectations (HOLDING, CANCELLED on opening away from a receiver, release near a receiver) are unchanged.

## 6. CI failure root cause (confirmed 2026-12-04)

Classification: code problem in `.github/workflows/ci.yml`, not an external block. `gh api repos/qos1mov/FastShare/actions/permissions` returns `{"enabled":true,"allowed_actions":"all","sha_pinning_required":false}`.

- Runs 47294126275 and 47293463178 (0 s, `log not found`): actionlint v1.7.7 reports `.github/workflows/ci.yml:33:0: could not parse as YAML: yaml: line 33: could not find expected ':' [syntax-check]`. The inline Python body at line 33 starts at column 1 and ends the `run: |` block scalar.
- Run 47293070783 and earlier: job `android`, step `Setup Android SDK` (android-actions/setup-android@v3) runs `sdkmanager tools`, which logs `Warning: Failed to find package 'tools'` and then `Error: The process '/usr/local/lib/android/sdk/cmdline-tools/16.0/bin/sdkmanager' failed with exit code 1`. The obsolete `tools` package no longer exists in current cmdline-tools.

Fix plan: rewrite ci.yml (plan step 9), moving the backend smoke test into pytest instead of inline Python, and install SDK packages explicitly (`platforms;android-36`, `build-tools;36.0.0`) without the `tools` package.
