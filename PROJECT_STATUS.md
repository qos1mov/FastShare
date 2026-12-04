# FastShare Session Status

This file exists for session recovery. Detailed status: `docs/PROJECT_STATUS.md`; measured numbers: `docs/TESTING.md`; defects: `docs/PROJECT_AUDIT.md`.

- Baseline commit: `ce2f8ed`. All later work is local commits on main; nothing is pushed yet.
- Latest commits this session: 419af72, 8a5908f, 83a9ebd, fbff836.
- Push identity: gh account `mrdevs2011` has push and admin on qos1mov/FastShare.
- Current stage: Stage 7, ci.yml rewrite with SHA-pinned actions and release.yml (actionlint to /tmp). Then Stage 8 docs, Stage 9 self-review, Stage 10 final verification, push and green CI. Nothing pushed yet.
- Measured 2026-12-04: Android 178 unit tests, 0 failures; lint 0 errors, 35 warnings (7 UnusedResources). Backend 110 unit + 7 integration, ruff format, ruff check and mypy clean.
- Backend env names: migrations read FASTSHARE_DATABASE_URL; integration tests read FASTSHARE_TEST_DATABASE_URL and FASTSHARE_TEST_REDIS_URL. Plain DATABASE_URL / REDIS_URL are not read.
- Backend tools: call backend/.venv/bin/ruff, pytest, mypy and alembic by path; `source .venv/bin/activate` did not put them on PATH in the agent shell.
- Hardware: no phone attached (adb devices empty); every on-device item is NOT VERIFIED.
- Local test services: PostgreSQL on 55440 (`/tmp/fs-pg`), Redis on 56390. Restart them before long runs.
- Untracked `ROADMAP.MD` is the user's directive; never commit or modify it.
- Gradle: one build at a time via nohup to /tmp/fs-gradle-*.log. Put `cd` inside the nohup bash -c and use absolute paths afterwards.
- Android after Stage 5: 187 unit tests (178 plain + 9 Robolectric), lint 0 errors and 0 UnusedResources.
- Release APK (measured 2026-12-04): unsigned, minified, ABIs arm64-v8a, armeabi-v7a, x86, x86_64; armeabi-v7a MediaPipe JNI present.
