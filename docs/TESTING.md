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

## Production hardening (2026-12-07)

Each number below was measured on the `nix` host at the commit named in the row.

| Check | Commit | Result |
| --- | --- | --- |
| Android `ktlintCheck testDebugUnitTest lintDebug assembleDebug` | 21cb685 | 334 tests, 0 failures, 0 skipped; lint 0 errors, 17 warnings (14 GradleDependency, 3 ObsoleteLintCustomCheck) |
| Backend ruff, mypy (strict), `pytest -q` | d415c95 | clean; 216 passed, 7 deselected |
| Backend `pytest -q -m integration` (PostgreSQL 55440, Redis 56390) | d415c95 | 7 passed |
| Backend coverage, unit + integration (`--cov=app --cov-branch`) | 6f84a54 | line 92.9%, branch 88.3% (CI gate: 90 / 85) |
| pip-audit `-r backend/requirements.txt` | 9437ef5 | no known vulnerabilities |
| bandit `backend/app` | 9437ef5 | no issues |
| Mutation: pairing-claim limiter removed, security headers removed | d415c95 | both mutants fail `test_security_hardening.py` |
| Alembic round trip on the test DB (`downgrade base`, `upgrade head`, `downgrade -1`, `upgrade head`) | 6f84a54 | exit 0, then 7 integration passed |
| Restore drill (`deploy/home-server/restore_drill.sh`) | b7e2f13 | every table row count equal to live (`MISMATCH=0`), alembic 0002 |

Coverage was not re-measured after d415c95 added the limiter and headers; CI enforces the gate on every push.

### Load test

`scripts/load/run_isolated.sh` starts a separate backend on 127.0.0.1:8010 against the throwaway test PostgreSQL and Redis (rate limits raised only there), runs `scripts/load/load_test.py`, then stops it. It never touches the production server.

Run at b7e2f13: 40 paired devices, 200 full transfers (create, 64 KB PNG upload, accept, download with SHA-256 check, complete), 20 concurrent, one uvicorn worker.

| Stage | p50 | p95 | p99 |
| --- | --- | --- | --- |
| create | 166 ms | 249 ms | 276 ms |
| upload | 226 ms | 359 ms | 388 ms |
| accept | 149 ms | 215 ms | 265 ms |
| download | 162 ms | 215 ms | 233 ms |
| complete | 140 ms | 208 ms | 228 ms |
| full transfer | 850 ms | 1172 ms | 1247 ms |

200/200 succeeded, 0 errors, 23 transfers/s, server RSS about 110 MB. Latency here is mostly queueing of 20 concurrent flows on one worker on the same host; it excludes the phone network and Funnel, which dominate the 3-6 s users see on real phones.

### Not verified

Phone behaviour of the gallery send, the hand drop and the receiver-with-a-pick case on v0.1.125 is NOT VERIFIED until tested on two real phones.

## Stage B close-out (2026-12-07)

Measured on nix after the last code change (72674ba). PostgreSQL 55440 and Redis 56390 recreated on 127.0.0.1 after a reboot.

| Check | Result |
| --- | --- |
| Backend ruff format / ruff check / mypy app | clean (44 files; 23 source files) |
| Backend pytest unit | 223 passed, 7 deselected (+4 test_decline_and_clock, +3 test_held_expiry) |
| Backend alembic upgrade head + pytest -m integration | 7 passed |
| repo_validate | OK, 234 tracked files |
| Gradle ktlintFormat, then ktlintCheck testDebugUnitTest lintDebug assembleDebug assembleRelease | GRADLE_EXIT=0 (log /tmp/fs-gradle-stageB3.log) |
| Android JUnit XML | 342 tests, 0 failures, 0 errors, 0 skipped (ScreensUiTest 13, HandShareLifecycleTest 4, HandDropSessionCancelTest 2) |
| Android lint | 0 errors, 13 warnings (10 GradleDependency, 3 ObsoleteLintCustomCheck) |
| Release APK | R8 minified, unsigned locally (keystore env vars unset in this run) |

Mutation spot-checks (each file backed up, mutated, restored, compared with cmp, no mutation marker left):

| Mutant | Result |
| --- | --- |
| reject without the receiver guard | killed (test_decline_and_clock) |
| release window without its lower bound | killed (test_decline_and_clock) |
| cleanup never expires / keeps the blob | both killed (test_held_expiry) |
| HandShareLifecycle ignores ON_STOP / cancels on the receiver | both killed |
| GalleryHandFooter gated on capability / ignores sending | both killed (ScreensUiTest) |
| CancellationException swallowed in the save block / in ReceiverDropCoordinator | both killed (HandDropSessionCancelTest); a first attempt did not compile and was not counted |
<!-- stage-gh -->
## Final run (Stages C-H)

Backend: 241 unit + 7 integration passed; line 93.1%, branch 88.7%; bandit 0, pip-audit clean; migrations up/down on the test DB. Android: 351 tests, 0 failures/errors/skips; lint 0 errors, 0 warnings. Validator OK (259 files). Clean clone: backend 241 passed, Android 351 passed. Public smoke passed. Details: docs/REVIEW.md, docs/FINAL_REPORT.md.

## Hand Mode preload: crypto layer (2026-12-07)

Measured on nix. Baseline before this work at a53b6f1: backend 241 unit + 7 integration, bandit 0, repo_validate OK (261 files); Android 351 tests, 0 failures/errors/skips, lint 0 errors 0 warnings, GRADLE_EXIT=0 (log /tmp/fs-gradle-baseH.log).

| Check | Result |
| --- | --- |
| `testDebugUnitTest --tests com.fastshare.app.preload.*` | GRADLE_EXIT=0; ContentCipherTest 9, KeyWrapTest 4, 0 failures/errors/skips; 0 Kotlin warnings |
| Mutant: final-chunk flag removed from the nonce | killed (droppingTheLastChunkFails) |
| Mutant: chunk counter removed from the nonce | killed (swappedChunksFail) |
| Mutant: HPKE context ignored on wrap and unwrap | killed (aKeyWrappedForOnePreloadOrDeviceDoesNotOpenAnother) |

Each mutant ran on a backed-up file restored by a trap; cmp equal afterwards and zero mutation markers left.

## Hand Mode preload: device public keys (2026-12-08)

Measured on nix after the last change of this step.

| Check | Result |
| --- | --- |
| Backend ruff format / ruff check / mypy app / bandit | clean |
| Backend pytest unit | 246 passed, 7 deselected (+5 test_device_keys) |
| Alembic upgrade head, downgrade -1, upgrade head (0003) | exit 0 |
| Backend pytest -m integration | 9 passed (+2 test_integration_device_keys) |
| Contract fixture device_list.json | only `public_key: null` added; Android network.* and drop.* tests 76 passed, 0 failures/skips |
| Mutant: memory repo lets a second key replace the first | killed (test_a_different_key_cannot_replace_the_first, 204 == 409) |
| Mutant: PostgreSQL UPDATE without the first-key condition | killed (test_pg_public_key_first_wins); a first attempt selected no test and was not counted |

## Hand Mode preload: backend fan-out, streaming relay, first claim wins (2026-12-08)

Measured on nix after the last change of this step. Preloads live in process memory only (single uvicorn worker), so no Alembic migration is needed for them (migration 0004: NOT APPLICABLE).

| Check | Result |
| --- | --- |
| Backend ruff format / ruff check / mypy app (25 files) / bandit | clean |
| Backend pytest unit | 261 passed, 9 deselected (+8 test_preloads, +7 test_relay) |
| Backend pytest -m integration | 9 passed |
| docs/API.md vs /openapi.json | 29 operations, contract tests pass |
| repo_validate | OK, 268 tracked files |
| Mutant: claim accepted when preload is not open | killed (test_first_claim_wins_and_others_discard) |
| Mutant: losing recipients' wrapped keys kept after claim | killed (test_server_forgets_losing_keys_and_never_holds_plain_key) |
| Mutant: non-recipient allowed to read/claim | killed (test_first_claim_wins_and_others_discard, 409 == 404) |
| Mutant: TTL purge keeps relay ciphertext | killed (test_ttl_purge_forgets_preload, 4 == 0) |
| Mutant: relay reader waits for the whole upload | killed (test_reader_gets_chunks_before_the_upload_ends) |

Each mutant ran on a backed-up file restored by a trap; cmp equal afterwards and zero mutation markers left.

## Hand Mode preload: Android receive cache, key bundle, socket frames (2026-12-08)

Measured on nix after the last change of this step.

| Check | Result |
| --- | --- |
| `testDebugUnitTest --tests preload.* --tests network.*` | GRADLE_EXIT=0; 37 tests, 0 failures/errors/skips (+4 PreloadCacheTest, +2 KeyBundleTest); 0 Kotlin warnings; ktlintFormat clean |
| Mutant: TTL boundary `>=` changed to `>` | killed (ttlPurgeRemovesOnlyExpiredEntries) |
| Mutant: preload id validation removed (path escape) | killed (idsCannotEscapeTheCacheDirectory) |
| Mutant: app-start purge removes nothing | killed (appStartPurgesEverythingLeftByAnEarlierProcess) |
| Mutant: key bundle length check removed | killed (badLengthIsRejected) |

The plaintext SHA-256 values travel inside the HPKE-sealed key bundle, so the server never learns them. Each mutant ran on a backed-up file restored by a trap; cmp equal afterwards and zero mutation markers left.

## Hand Mode preload: Android receive flow (2026-12-08)

| Check | Result |
| --- | --- |
| `testDebugUnitTest --tests preload.*` | GRADLE_EXIT=0; 24 tests, 0 failures/errors/skips (+5 PreloadReceiverTest); 0 Kotlin warnings; ktlintFormat clean |
| Mutant: SHA-256 check disabled | killed (hashMismatchIsNeverSaved) |
| Mutant: pending entry kept on integrity failure | killed (tamperedCiphertextIsNeverSavedAndBoomerangs) |
| Mutant: cache kept after the drop | killed (verifiedPhotoIsSavedAndTheCacheIsWiped) |

The photo is published only after the decrypted bytes match the sealed SHA-256; any failure discards the pending entry and reports saved=false (boomerang). Mutants ran on a backed-up file restored by a trap; cmp equal, zero markers left.

## Hand Mode preload: Android API client (2026-12-08)

| Check | Result |
| --- | --- |
| `testDebugUnitTest` (all) | GRADLE_EXIT=0; 57 result files, 375 tests, 0 failures/errors/skips; ktlintFormat clean |

Seven Retrofit endpoints mirror backend/app/api/v1/preloads.py and PUT /devices/me/public-key. The public key must be base64url without padding (the server pattern rejects '='). The test stub UnsupportedApi fails on every new endpoint so an unexpected call fails a test.

## Hand Mode preload: device HPKE keyset (2026-12-08)

| Check | Result |
| --- | --- |
| `testDebugUnitTest --tests preload.* --tests device.*` | GRADLE_EXIT=0; 27 tests, 0 failures/errors/skips (+3 DeviceKeysTest); ktlintFormat clean |
| Mutant: public key encoded with padding | killed (publishedKeyMatchesTheServerPattern) |
| Mutant: keyset reloaded on every access | killed (keysetIsLoadedOnceAndStable) |

AndroidDeviceKeyset (AndroidKeysetManager with an Android Keystore master key) cannot run under Robolectric: NOT VERIFIED until a phone run. Mutants ran on backed-up files restored by a trap; cmp equal, zero markers left.

## Hand Mode preload: receiver inbox (2026-12-08)

| Check | Result |
| --- | --- |
| `testDebugUnitTest --tests preload.*` | GRADLE_EXIT=0; +5 PreloadInboxTest; ktlintFormat clean |
| Mutant: discard does not wipe | killed (discardWipesTheCopy) |
| Mutant: pull failure swallowed | killed (failedPullIsReportedNotDropped) |
| Mutant: discard does not stop a running pull | first survived; test strengthened, then killed (discardWaitsForARunningPullBeforeWiping) |
| Durable preloads (`PgPreloadRepo`, migration 0004) | integration 14 passed (5 in `test_integration_preloads.py`); alembic upgrade/downgrade/upgrade OK, head 0004; mutant removing `with_for_update()` killed 3/3 by `test_pg_update_waits_for_a_claim_held_by_another_worker` (deterministic: a second connection holds the row lock and claims first) |
| AppContainer preload wiring (`SuspendPreloadPort`, `preparePreload`) | full chain GRADLE_EXIT=0 (log /tmp/fs-gradle-wire.log): 385 tests, 0 failures/errors/skips; lint 0/0; release unsigned APK 80 168 488 B (was 80 053 800 B: Tink is now reachable and kept by R8; HPKE and android-keystore strings present in dex). Keystore keyset on a real phone: NOT VERIFIED |
| Source-chosen `preload_id` (32 lowercase hex, 409 on reuse, never overwritten) | backend 262 unit + 15 integration passed; ruff/mypy/bandit clean; mutants killed: memory overwrite (`test_source_chosen_id_is_validated_and_never_reused`), pg IntegrityError not mapped (`test_pg_duplicate_id_is_refused_and_never_overwrites`); cmp OK, 0 MUTATED markers |
| `ContentCipher.sealedSize` + Android `PreloadCreateRequest.preload_id` | preload.* + network.* 50 tests, 0 failures/errors/skips (log /tmp/fs-gradle-size.log); mutants killed: empty input as 0 chunks, floor chunk count (`sealedSizeMatchesEncryptForEverySize`); cmp OK, 0 MUTATED markers |
| `PreloadSender` (fresh id + key per grab, per-peer sealed bundle, exact sizes, discard on failed upload) | preload.* 37 tests, 0 failures/errors/skips (log /tmp/fs-gradle-sender.log); mutants killed: no discard (`failedUploadDiscardsAndRethrows`), no size check (`wrongDeclaredSizeIsRefusedBeforeCreate`), shared wrap context (`eachPeerOpensOnlyItsOwnBundleAndGetsThePhotoBack`, 0 compile errors); cmp OK, 0 MUTATED markers |
| `testDebugUnitTest --tests com.fastshare.app.drop.*` (preload hook on grab) | GRADLE_EXIT=0; 62 tests in 14 files, 0 failures/errors/skips; PreloadHookWiringTest 4. Mutants killed: no start on grab, no discard on cancel, swallowed preload failure, release discards (cmp OK, 0 MUTATED markers). |
| Real grab-time preload hook (`ApiPreloadHook`, `ApiPreloadSenderPort`, `PreviewEncoder`, wired into `HandDropSession`/`HandShareLayer`): `testDebugUnitTest --tests preload.* --tests drop.*` | GRADLE_EXIT=0; 104 tests in 23 files, 0 failures/errors/skips; PreloadHookPartsTest 5. Mutants killed (0 compile errors each): offline peer allowed, no-peer guard removed, preview sample boundary `>`; cmp OK, 0 MUTATED markers. WebP encoding and EXIF rotation on a phone: NOT VERIFIED (Robolectric has no real codec). |
| Preload counts as ready only after the full part is written and closed (`PreloadCache.markComplete`/`isComplete`, used by `PreloadReceiver.onDrop`): `testDebugUnitTest --tests preload.*` | GRADLE_EXIT=0; 44 tests in 9 files, 0 failures/errors/skips; new `aPartWrittenButNotMarkedIsNotComplete`, `dropDuringTheFullDownloadNeverClaims` (deterministic: drop fires inside the first read of the full part). Mutants killed (0 compile errors each): `has(FULL)` instead of `isComplete`, `markComplete` removed, discard keeps the flag; cmp OK, 0 MUTATED markers. Fixed defect: a half-downloaded full part used to be claimed, wasting the preload and forcing a boomerang. |
| Claim failure before key release falls back (`PreloadReceiver.Outcome.NotClaimed`), cancellation rethrown, `PreloadCache.latestComplete()`: `testDebugUnitTest --tests preload.*` | GRADLE_EXIT=0; 47 tests in 9 files, 0 failures/errors/skips; new `failedClaimFallsBackWithoutTouchingMedia`, `cancelledClaimIsRethrown`, `latestCompletePicksTheNewestFinishedPreloadOnly`. Mutants killed (0 compile errors each): claim error rethrown instead of NotClaimed, CancellationException rethrow removed, latestComplete ignores the completion flag; cmp OK, 0 MUTATED markers. |
| Receiver palm-open tries the preload first (`ReceiverDropCoordinator.preload`, `PreloadDrop`, `CachedReceiverPreload`, `DropEvent.PreloadSaved`); sender `onPreloadFailure` now wired (was a silent `{}` default): `testDebugUnitTest --tests drop.* --tests preload.*` | GRADLE_EXIT=0; 114 tests in 24 files, 0 failures/errors/skips; new `ReceiverPreloadWiringTest` (5). Mutants killed (0 compile errors each): release also runs after Saved, fallback after Failed, fallback reason dropped, in-flight guard removed; cmp OK, 0 MUTATED markers. `CachedReceiverPreload` outcome mapping has no dedicated test yet (next step). |
| `CachedReceiverPreload` outcome mapping on the real cache, Tink keyset and cipher: `testDebugUnitTest --tests preload.*` | GRADLE_EXIT=0; 52 tests in 9 files, 0 failures/errors/skips; `PreloadReceiverTest` 13 (new: no complete preload falls back without a claim, verified photo Saved, tampered data Failed not Fallback, offline claim Fallback(error), receiver cannot be built Fallback(error)). Mutants killed (0 compile errors each): Failed mapped to Fallback, NotClaimed error dropped, receiver build error rethrown; cmp OK, 0 MUTATED markers. |
| Preload TTL purge runs on its own (`PreloadJanitor`, started in `MainActivity.onStart`, stopped in `onStop`; swallowed errors in `preparePreload` and the inbox pull now logged): `ktlintCheck testDebugUnitTest` | GRADLE_EXIT=0; 419 tests in 65 files, 0 failures/errors/skips; `PreloadJanitorTest` 4 on virtual time (expired copy gone after 60 s with no call and present at 59.999 s, stop halts purging, second start keeps one loop, failure reported and loop continues). Mutants killed (0 compile errors each): purge once, stop not cancelling, start guard removed, loop stops on error; cmp OK, 0 MUTATED markers. Activity wiring NOT VERIFIED on a phone (no Activity lifecycle in unit tests). |
| Duplicate `preload_offer` (socket replay) starts one pull only: `testDebugUnitTest --tests preload.*` | Red first: without the guard `PreloadInboxTest > duplicateOfferStartsOnePull FAILED` (0 compile errors), which is the killed mutant for this rule. After the fix GRADLE_EXIT=0; 57 tests in 10 files, 0 failures/errors/skips. |
| Backend claim races and closed preloads: `pytest tests/test_preloads.py` + full backend chain | Claim now reads the clock under the row lock (it used a time taken before `FOR UPDATE` could wait). New tests: claim after discard refused (409), claim after TTL before purge refused (404 from `_load`), claim that expires while waiting for the lock refused (409). Mutants killed (py_compile OK each): state check removed (3 tests FAILED), expiry check removed (`test_claim_that_expires_while_waiting_for_the_lock_is_refused` FAILED); cmp OK, 0 MUTATED markers. ruff/mypy clean, 265 unit + 15 integration passed, alembic OK, bandit 0 findings (venv recreated after reboot). |
| Signed-release R8 after the sender path made more of Tink reachable: `ktlintCheck testDebugUnitTest lintDebug assembleDebug assembleRelease` | First run failed in `minifyReleaseWithR8`: missing `android.crypto.hpke.Hpke`/`Message` (Tink X-Wing, guarded by `XWingHpkeConscryptEncrypt.isSupported()`; FastShare never uses X-Wing). Fix: `-dontwarn` for exactly those two classes (R8 `missing_rules.txt`). Lint then flagged `android.media.ExifInterface` in `PreviewEncoder`; switched to `androidx.exifinterface` 1.3.7 (already transitive, now declared). After both: GRADLE_EXIT=0; 420 tests in 65 files, 0 failures/errors/skips; lint 0 errors 0 warnings; 0 Kotlin warnings; release APK 80201256 B with `HpkePrivateKey` in the new dex. Tink in a signed release on a phone NOT VERIFIED. |
| LAN TLS certificate pin (`PUT /api/v1/devices/me/tls-pin`, migration 0005, `tls_pin` in the peer list and Android `PeerDevice`): backend chain + full Android chain | Backend: ruff/mypy clean, 268 unit + 16 integration passed, bandit 0, alembic 0005 upgrade/downgrade/upgrade OK, API.md 30 operations matches OpenAPI, `device_list` fixture gains `tls_pin: null`. Mutants killed: memory first-pin check removed (`test_first_pin_wins_and_same_pin_is_idempotent` FAILED), Postgres WHERE removed (`test_pg_tls_pin_first_wins` FAILED); a first memory mutant broke syntax and was discarded, not counted. Android: GRADLE_EXIT=0, 420 tests 0 failures/skips, lint 0/0, release APK 80201256 B. The LAN NSD + pinned mTLS transport was added afterwards (3a8afc7..7848d0f; opaque Keystore key fix fa8c16f) and is covered by `com.fastshare.app.lan.*` JVM tests; a handshake with a real Keystore key and NSD discovery on two phones NOT VERIFIED. |
