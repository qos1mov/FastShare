# FastShare Project Status

Last updated: 2026-12-04 (Stage A complete). Baseline commit: `ce2f8ed`.

Status categories are kept separate and are never combined: Implemented, Unit-tested, Integration-tested, Emulator-tested, Physical-device-tested, Not verified, Blocked.

## Baseline measurements (Stage A)

| Check | Result |
|-------|--------|
| `./gradlew testDebugUnitTest` | 6 tests, 3 failed (GestureStateMachineTest) |
| `./gradlew lintDebug` | 0 errors, 33 warnings |
| `./gradlew assembleDebug` | Success, app-debug.apk 21,099,494 bytes |
| `./gradlew assembleRelease` | Not run yet |
| Backend import (`import app.main`) | OK on Python 3.14.9 |
| Backend tests | None exist |
| CI (last 10 runs on main) | All failed (workflow YAML parse error; setup-android `sdkmanager tools` exit 1) |
| Physical devices | None attached (`adb devices` empty) |

## Dependency drift

The backend venv has fastapi 0.165.1, pydantic 2.14.4 and starlette 1.10.0 installed. `backend/requirements.txt` pins fastapi 0.115.6 and pydantic 2.10.3. The pins are to be reconciled in Stage F1.

## Feature status

| Feature | Status |
|---------|--------|
| Gallery (MediaStore read) | Implemented (no pagination, no partial-access handling); Not verified on device |
| Device registration | Implemented (insecure: raw token, no expiry); Not verified |
| Presence / heartbeat | Implemented (poll loop); Not verified |
| Transfer upload | Implemented (full-file readBytes); Not verified |
| Transfer download and save | Implemented (no checksum, new client per call); Not verified |
| Receiver authorization | Broken (unbound transfers claimable, see audit S5/S6) |
| GestureStateMachine | Implemented with defects G1-G7; Unit tests failing |
| CameraX pipeline | Not implemented |
| MediaPipe hand tracking | Not implemented (dependency commented out) |
| Cross-device spatial drop | Not implemented |
| Update system | Not implemented (version endpoint only) |
| Localization (uz/en) | Not implemented |
| Signed release | Blocked (no signing secrets) |

See `docs/PROJECT_AUDIT.md` for every defect with its file and line.
