# FastShare

**Physical cross-device photo sharing for Android**

FastShare lets you pick up a photo on one phone with an on-device hand gesture and drop it on a paired phone. A classic "Send without gesture" path works on every device.

> **Honest limitation:** true pixel-perfect screen-to-screen dragging is not possible with public Android APIs. FastShare combines on-device hand tracking (MediaPipe), server-side gesture correlation between paired devices and explicit receiver authorization, and documents every limitation.

## Download

Signed APKs are published on the [Releases page](https://github.com/qos1mov/FastShare/releases) by the `release` job on every push to `main` (see `docs/RELEASE.md`). Verify a download with the `.sha256` file next to it.

Direct, always-latest APK: https://github.com/qos1mov/FastShare/releases/latest/download/FastShare.apk

## Repository

https://github.com/qos1mov/FastShare

## Current status

| Area | Status |
|------|--------|
| FastAPI backend (devices, pairing, transfers, WebSocket, gesture correlation, update metadata) | Implemented, unit and integration tested (line coverage over 90%) |
| Android app (Gallery, Devices, Hand Mode, mandatory updates) | Implemented, unit and Robolectric tested; lint 0 warnings |
| CI, CodeQL, dependency review, Dependabot | CI runs on every push to `main` and publishes a signed release; CodeQL runs on pull requests and weekly |
| Home server over Tailscale Funnel | Running; public smoke test in `scripts/smoke_public.py` |
| Physical-device testing | Not verified until reported from real phones |

Full matrix: `docs/PROJECT_STATUS.md`. Measured numbers: `docs/TESTING.md`. Changes: `CHANGELOG.md`.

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
- [Operations](docs/OPERATIONS.md)
- [Deploy](docs/DEPLOY.md)
- [Google Play readiness](docs/PLAY_STORE.md)
- [Third-party notices](THIRD_PARTY_NOTICES.md)
- [Device compatibility](docs/DEVICE_COMPATIBILITY.md)
- [Project status](docs/PROJECT_STATUS.md)
- [Final report](docs/FINAL_REPORT.md)
- [Changelog](CHANGELOG.md)

## License

Apache License 2.0
