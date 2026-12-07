# Contributing

## Rules

- Small conventional commits (`feat(...)`, `fix(...)`, `test(...)`, `docs(...)`) with a body that says why.
- Every behaviour change comes with a test that fails without it.
- No skipped or ignored tests, no `TODO`/`FIXME`, no debug prints, no secrets, no emulator host literal. `scripts/ci/repo_validate.py` enforces most of this.
- No `assert` in `backend/app` (bandit B101 fails CI); use explicit checks.
- Strings go to both `values/strings.xml` and `values-uz/strings.xml` (StringParityTest).
- Every push to `main` publishes a release that phones must install, so open a pull request for anything not ready to ship.

## Checks

Backend (from `backend/`, always through the venv interpreter):

    P=.venv/bin/python
    $P -m ruff format --check . && $P -m ruff check . && $P -m mypy app && $P -m pytest -q
    $P -m bandit -q -r app

Integration tests need PostgreSQL and Redis; see [docs/TESTING.md](docs/TESTING.md).

Android (from `android/`, one Gradle build at a time):

    ./gradlew ktlintFormat
    ./gradlew ktlintCheck testDebugUnitTest lintDebug assembleDebug assembleRelease

Repository rules (from the root):

    backend/.venv/bin/python scripts/ci/repo_validate.py

Build details are in [docs/BUILD.md](docs/BUILD.md).
