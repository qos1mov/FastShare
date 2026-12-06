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

## Stage A baseline (2026-12-06, HEAD ec0062f plus the uncommitted Hand Transfer work)

Measured before the Stage A commits; those commits contain exactly the code measured here. Local services: PostgreSQL 55440 (`/tmp/fs-pg`), Redis 56390, both bound to 127.0.0.1.

| Check | Command | Result | Counts |
|-------|---------|--------|--------|
| ruff format | `backend/.venv/bin/python -m ruff format --check .` | exit 0 | 35 files formatted |
| ruff check | `backend/.venv/bin/python -m ruff check .` | exit 0 | all checks passed |
| mypy | `backend/.venv/bin/python -m mypy app` | exit 0 | 23 source files, no issues |
| pytest unit | `backend/.venv/bin/python -m pytest -q` | exit 0 | 140 passed, 7 deselected (9.68 s) |
| alembic | `alembic upgrade head` with FASTSHARE_DATABASE_URL on 55440 | exit 0 | head `0002` |
| pytest integration | `pytest -q -m integration -rs` with FASTSHARE_TEST_DATABASE_URL / FASTSHARE_TEST_REDIS_URL | exit 0 | 7 passed, 0 skipped (2.71 s) |
| Gradle chain | `./gradlew clean ktlintCheck lint testDebugUnitTest assembleDebug assembleRelease` | GRADLE_EXIT=0, BUILD SUCCESSFUL in 14m 50s | log `/tmp/fs-gradle-baselineA.log` |
| ktlint | ktlintMainSourceSetCheck, ktlintTestSourceSetCheck, ktlintKotlinScriptCheck | pass | - |
| Android unit tests | JUnit XML in `app/build/test-results/testDebugUnitTest` (25 files) | 0 failures, 0 errors, 0 skipped | 246 tests: 237 JVM + 9 Robolectric (ScreensUiTest) |
| Android lint | `app/build/reports/lint-results-debug.xml` | 0 errors, 0 fatal | 25 warnings (14 GradleDependency, 4 TypographyEllipsis, 3 ObsoleteLintCustomCheck, 1 each ModifierParameter, LockedOrientationActivity, DiscouragedApi, DataExtractionRules, AutoboxingStateCreation), 1 info |
| APKs | `app/build/outputs/apk/` | built | debug 99,523,786 B; release R8-minified, unsigned (keystore env vars unset) 80,043,076 B |
| repo_validate | `backend/.venv/bin/python scripts/ci/repo_validate.py` | exit 0 | 169 tracked files scanned |
| actionlint | `actionlint .github/workflows/*.yml` | NOT RUN (tool missing on the VPS) | follow-up: install with checksum verification |
| Hardware | camera, hand tracking, two-phone drop | NOT VERIFIED | no device attached |

Count deltas: backend 134 to 140 unit (+2 test_correlation slow-upload window, +4 test_download_retry). Android `@Test` count was 187 at 5b273da, 234 at ec0062f (HandDropLogicTest, HandDropSessionTest, RealDropPortTest, SourceReleaseWindowTest, WhoopMotionTest, DisplayGeometryTest) and 246 with the Stage A work (ReceiverChoiceTest 5, TerminalRearmTest 6, HandDropSessionTest +1).

Triage: all 13 uncommitted files were kept and finished (audit B-1 receiver choice, B-2 stopped-session results dropped, B-6 window after slow upload, B-7 download retry grant, B-8 re-arm after a finished gesture, B-10 named landing photo). None reverted. No TODO, FIXME, @Ignore, pytest.skip, print(, 10.0.2.2, readBytes or `!!` in them. en/uz string keys match (app_name is translatable=false).

## Stage B progress (2026-12-06, HEAD 4ce71c2)

Local services as in Stage A (PostgreSQL 55440, Redis 56390, 127.0.0.1 only). No device attached.

| Check | Result | Counts |
|-------|--------|--------|
| ruff format / ruff check / mypy app | exit 0 | 37 files formatted; 23 source files, no issues |
| pytest unit | exit 0 | 151 passed, 7 deselected (+8 test_rate_limits, +3 test_api_doc_contract) |
| alembic upgrade head + pytest -m integration | exit 0 | 7 passed |
| Gradle `ktlintCheck testDebugUnitTest lintDebug assembleDebug assembleRelease` | GRADLE_EXIT=0 (4m 37s, log /tmp/fs-gradle-chainB2.log) | 32 suites, 275 tests (266 JVM + 9 Robolectric), 0 failures/errors/skipped |
| Android lint | 0 errors | 25 warnings, 1 info (unchanged) |

Android count deltas: 246 to 262 (+4 GestureStateMachineExhaustiveTest, +2 TerminalRearmTableTest, +4 StallWatchdogTest, +1 ReceiverChoiceTableTest, +3 HandDropSessionTransitionTableTest, +2 StallCancelDedupeTest), then 275 (+7 RetryPolicyTest, +6 TransferRepositoryReceiveTest).

Mutation spot-checks (each file backed up, mutated, restored and compared with cmp):

| Mutant | Result |
|--------|--------|
| HandDropSession.cancelHeld without the carriesPhoto guard | killed: StallCancelDedupeTest 2 failures |
| HandDropSession.onSenderState without `if (before == next) return` | equivalent (coordinator ignores CANCELLED to CANCELLED; haptic NONE) |
| RetryPolicy: IOException not retryable | killed: 3 failures |
| RetryPolicy: Retry-After ignored | killed: 2 failures |
| transfers router without the per-device limit dependency | killed: 2 failures |
| ratelimit acquire rounding floor instead of ceil | killed: 2 failures |

A Gradle run with `-x downloadHandModel` fails in mergeDebugAssets before any test runs; such a run is never counted as a killed mutant.
