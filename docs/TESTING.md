# FastShare Testing

Every number below was measured on the development VPS (Arch Linux, Python 3.14.9, OpenJDK 17.0.21) on 2026-12-05 at commit 5b273da. No emulator and no phone was used.

## Backend (`backend/`)

```bash
cd backend
P=.venv/bin/python
$P -m ruff format --check . && $P -m ruff check . && $P -m mypy app && $P -m pytest -q
```

| Command | Result |
|---------|--------|
| `ruff format --check .` | 34 files already formatted |
| `ruff check .` | All checks passed |
| `mypy app` (strict) | no issues found in 23 source files |
| `pytest -q` | 134 passed, 7 deselected (integration) |

Unit test files: `test_devices.py`, `test_transfers.py`, `test_ws.py`, `test_correlation.py` (15, including replay and an `asyncio.gather` concurrency test over `httpx.ASGITransport`), `test_contract.py`, `test_app_version.py`, `test_repo_validate.py` (24).

### Integration (PostgreSQL + Redis)

```bash
export FASTSHARE_DATABASE_URL=postgresql+asyncpg://fastshare@127.0.0.1:55440/fastshare
export FASTSHARE_TEST_DATABASE_URL=$FASTSHARE_DATABASE_URL
export FASTSHARE_TEST_REDIS_URL=redis://127.0.0.1:56390/0
$P -m alembic upgrade head && $P -m pytest -q -m integration
```

Result: alembic upgrade head exit 0; 7 passed. Without the test URLs the suite fails instead of skipping. CI runs the same suite against postgres:16 and redis:7 service containers.

### Live API

`uvicorn app.main:app` (port 8766, because 8765 was briefly taken): `/healthz` ok, `/readyz` ok with database, presence and blob_store true, `/api/v1/app/version` answers, `/openapi.json` lists 20 operations, all documented in `docs/API.md`.

## Repository

`python3 scripts/ci/repo_validate.py`: OK, 155 tracked files scanned.

## Android (`android/`)

```bash
cd android
./gradlew clean ktlintCheck testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Result: BUILD SUCCESSFUL, GRADLE_EXIT=0 (log `/tmp/fs-gradle-r2final.log`).

JUnit XML (`app/build/test-results/testDebugUnitTest`, 17 files): 187 tests, 0 failures, 0 errors, 0 skipped. Of these, 178 are plain JVM tests and 9 are `ScreensUiTest` (Robolectric, sdk 34, fontScale 2.0, one uz-locale case, 48dp touch-target assertions).

Test classes: camera/FrameStatsTest, core/CapabilityProfileTest, drop/DropTest, gesture/GestureClassifierTest, GestureStateMachineTest, HandObservationMapperTest, network/ContractTest, NetworkAndSessionTest, transfer/TransferIoTest, TransferRepositoryReceiveTest, update/UpdateCheckerTest, UpdateInstallerTest, UpdateVerifierTest, UpdateGateTest, and the Robolectric ScreensUiTest.

### Release builds

| Build | Result |
|-------|--------|
| `assembleRelease` without keystore env vars | `app-release-unsigned.apk`, versionCode 1, versionName 0.1.0; apksigner reports it unsigned |
| `assembleRelease -PfastshareVersionCode=10001 -PfastshareVersionName=0.1.1` with the keystore env vars | `app-release.apk`, v2 and v3 signatures verified, signer SHA-256 equals `FASTSHARE_RELEASE_CERT_SHA256`; aapt2 shows versionCode 10001, versionName 0.1.1 |
| `-PfastshareRequireProdUrl=true` without a URL | fails, naming `FASTSHARE_PROD_URL` |
| `-PfastshareVersionCode=0` or `-PfastshareVersionName=1.2` | fails with a clear message |

Both APKs contain `lib/` for arm64-v8a, armeabi-v7a, x86 and x86_64 and `assets/hand_landmarker.task`.

## Workflows

actionlint 1.7.12 (tarball SHA-256 verified against the release checksums file): no findings on `.github/workflows/ci.yml`. shellcheck is not installed on the VPS, so `run:` scripts were not shell-linted.

## Hardware

`adb devices` lists no device. Hand tracking, the two-phone drop and every device-specific behaviour are Not verified.
