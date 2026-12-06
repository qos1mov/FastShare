# Building FastShare

Versions below were measured on the development VPS (Arch Linux) on 2026-12-05.

## Toolchain

| Tool | Version |
|------|---------|
| JDK | OpenJDK 17.0.21 (CI: Temurin 17) |
| Gradle | 8.11.1 (wrapper) |
| Android Gradle Plugin | 8.7.2 |
| Kotlin plugin | 2.0.21 |
| compileSdk / targetSdk | 36 |
| minSdk | 26 |
| Build tools | 36.0.0 |
| Python (backend) | 3.14.9 (CI uses the same version) |

SDK packages needed: `platforms;android-36`, `build-tools;36.0.0`, `platform-tools`. Point Gradle at the SDK with `ANDROID_HOME` or an untracked `android/local.properties` (`sdk.dir=...`).

## Hand model download

`assets/hand_landmarker.task` is not in git. The `downloadHandModel` task in `android/app/build.gradle.kts` downloads it, checks the pinned SHA-256 and caches it in `~/.gradle/caches/fastshare`. It uses a 30 s connect and 60 s read timeout. A network error or checksum mismatch fails the build with a message naming the URL and the expected SHA-256; the task never falls back to a build without the model. CI caches the same directory keyed on the model SHA.

## Android commands

```bash
cd android
./gradlew clean ktlintCheck testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Outputs:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release-unsigned.apk` (no keystore env vars) or `app-release.apk` (signed)
- `app/build/outputs/mapping/release/mapping.txt` (R8 is on for release)

Gradle properties:

| Property | Default | Purpose |
|----------|---------|---------|
| `fastshareVersionCode` | `1` | positive integer |
| `fastshareVersionName` | `0.1.0` | must match `X.Y.Z` |
| `fastshareLocalUrl` | `http://127.0.0.1:8000/` | debug base URL (device loopback; run `adb reverse tcp:8000 tcp:8000`) |
| `fastshareProdUrl` | env `FASTSHARE_PROD_URL`, else `https://fastshare.invalid/` | release base URL, https only |
| `fastshareRequireProdUrl` | unset | when `true`, the build fails if the release URL is the `.invalid` placeholder |

Release signing is applied only when `FASTSHARE_KEYSTORE_PATH`, `FASTSHARE_KEYSTORE_PASSWORD`, `FASTSHARE_KEY_ALIAS` and `FASTSHARE_KEY_PASSWORD` are all set (see `docs/RELEASE.md`). Without them the release APK is unsigned.

Run one Gradle build at a time. For long builds on a remote shell, detach them so they survive the shell:

```bash
setsid nohup bash -c 'cd android && ./gradlew assembleRelease; echo GRADLE_EXIT=$?' > /tmp/fs-gradle.log 2>&1 < /dev/null &
```

## Backend

```bash
cd backend
python3.14 -m venv .venv
PYO3_USE_ABI3_FORWARD_COMPATIBILITY=1 .venv/bin/python -m pip install -r requirements-dev.txt
P=.venv/bin/python
$P -m ruff format --check . && $P -m ruff check . && $P -m mypy app && $P -m pytest -q
```

`PYO3_USE_ABI3_FORWARD_COMPATIBILITY=1` lets pydantic-core build on Python 3.14. Call the tools through `.venv/bin/python -m` rather than `source .venv/bin/activate` if the venv was moved (see `docs/TROUBLESHOOTING.md`).

Repository checks: `python3 scripts/ci/repo_validate.py` (secrets, emoji, files over 5 MB).
