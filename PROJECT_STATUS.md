# FastShare Session Status

This file exists for session recovery. Detailed status: `docs/PROJECT_STATUS.md`; measured numbers: `docs/TESTING.md`; defects: `docs/PROJECT_AUDIT.md`.

- Baseline commit: `ce2f8ed`. All later work is local commits on main; nothing is pushed yet.
- Latest commits this session: c07953e (ci.yml rewrite), 8403570 (repo_validate.py), 61ac3de (model download timeouts), 8247048 (Bluetooth permissions removed), after the ktlint commits 0734240, 53af423, 0cc0120.
- Push identity: gh account `mrdevs2011` has push and admin on qos1mov/FastShare.
- Current stage: Stage 7, ci.yml rewrite with SHA-pinned actions and release.yml (actionlint to /tmp). Then Stage 8 docs, Stage 9 self-review, Stage 10 final verification, push and green CI. Nothing pushed yet.
- Measured 2026-12-04: Android 178 unit tests, 0 failures; lint 0 errors, 35 warnings (7 UnusedResources). Backend 110 unit + 7 integration, ruff format, ruff check and mypy clean.
- Backend env names: migrations read FASTSHARE_DATABASE_URL; integration tests read FASTSHARE_TEST_DATABASE_URL and FASTSHARE_TEST_REDIS_URL. Plain DATABASE_URL / REDIS_URL are not read.
- Backend tools: run them as backend/.venv/bin/python -m ruff|mypy|pytest|alembic. `.venv/bin/activate` exports VIRTUAL_ENV=/home/muhamad/MR/FastShare/backend/.venv, a path that no longer exists, so activating puts nothing on PATH. The console-script shebangs point at the correct DEV path.
- Hardware: no phone attached (adb devices empty); every on-device item is NOT VERIFIED.
- Local test services: PostgreSQL on 55440 (`/tmp/fs-pg`), Redis on 56390. Restart them before long runs.
- Untracked `ROADMAP.MD` is the user's directive; never commit or modify it.
- Gradle: one build at a time via nohup to /tmp/fs-gradle-*.log. Put `cd` inside the nohup bash -c and use absolute paths afterwards.
- Android after Stage 5: 187 unit tests (178 plain + 9 Robolectric), lint 0 errors and 0 UnusedResources.
- Baseline re-verified 2026-12-04 after ktlint and after 61ac3de/8247048: backend ruff, mypy, 110 unit, alembic, 7 integration green; Android clean ktlintCheck testDebugUnitTest lintDebug assembleDebug assembleRelease GRADLE_EXIT=0, 178 + 9 tests, 0 failures.
- Release APK (measured 2026-12-04): unsigned, minified, ABIs arm64-v8a, armeabi-v7a, x86, x86_64; armeabi-v7a MediaPipe JNI present.
