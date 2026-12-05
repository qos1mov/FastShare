# FastShare

**Physical cross-device photo sharing for Android**

FastShare lets you pick up a photo on one phone with an on-device hand gesture and drop it on a paired phone. A classic "Send without gesture" path works on every device.

> **Honest limitation:** true pixel-perfect screen-to-screen dragging is not possible with public Android APIs. FastShare combines on-device hand tracking (MediaPipe), server-side gesture correlation between paired devices and explicit receiver authorization, and documents every limitation.

## Download

Signed APKs are published on the [Releases page](https://github.com/qos1mov/FastShare/releases) by the `release` job on every push to `main` (see `docs/RELEASE.md`). Verify a download with the `.sha256` file next to it.

## Repository

https://github.com/qos1mov/FastShare

## Current status (2026-12-05)

| Area | Status |
|------|--------|
| FastAPI backend (devices, pairing, transfers, WebSocket, gesture correlation) | Implemented, unit and integration tested |
| Android app (gallery, transfers, Hand Mode, updates) | Implemented, unit and Robolectric tested |
| CI (12 jobs, SHA-pinned actions) | Implemented, actionlint clean; first GitHub run pending push |
| Signed release automation | Implemented; blocked until the `FASTSHARE_PROD_URL` repository variable is set |
| Emulator and physical-device testing | Not verified (no device attached) |

Full matrix: `docs/PROJECT_STATUS.md`. Measured numbers: `docs/TESTING.md`.

## Structure

```
android/     Kotlin + Jetpack Compose app
backend/     Python FastAPI service
scripts/ci/  repository validation
docs/        architecture, API, security, privacy, build, release, testing
.github/     CI and release workflow
```

## Backend quick start

```bash
cd backend
python3 -m venv .venv
PYO3_USE_ABI3_FORWARD_COMPATIBILITY=1 .venv/bin/python -m pip install -r requirements-dev.txt
.venv/bin/python -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

## Android

```bash
cd android
./gradlew assembleDebug
```

Set `ANDROID_HOME` or `sdk.dir` in an untracked `local.properties`. Details: `docs/BUILD.md`.

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [API](docs/API.md)
- [Security](docs/SECURITY.md)
- [Privacy](docs/PRIVACY.md)
- [Build](docs/BUILD.md)
- [Release](docs/RELEASE.md)
- [Testing](docs/TESTING.md)
- [Troubleshooting](docs/TROUBLESHOOTING.md)
- [Device compatibility](docs/DEVICE_COMPATIBILITY.md)
- [Roadmap](docs/IMPLEMENTATION_ROADMAP.md)

## License

Apache License 2.0
