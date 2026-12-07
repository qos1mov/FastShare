# Hostile review (Stage G)

Scope: every change from baseline `667cb21` to the review commit (54 files). Method: scan of all added lines, read-through of the changed code, and a clean clone built only from the documented commands.

## Scan of added lines

| Pattern | Hits | Verdict |
|---------|------|---------|
| `TODO` / `FIXME` | 1 | The rule text in CONTRIBUTING.md ("no TODO/FIXME"); no hit in android/, backend/ or scripts/ |
| `println(` | 0 | - |
| `print(` | 1 | `scripts/smoke_public.py` reports each step (`ok   ...`); it is the script's output, not debugging |
| `@Ignore`, `pytest.skip`, `xfail`, `@Disabled` | 0 | - |
| Emulator host literal | 0 | - |
| Real Funnel host name | 0 | replaced by `<host>.<tailnet>.ts.net`; it remains in git history from before (history is never rewritten) |
| `assert` | 55 | all in tests; `backend/app` has none (bandit B101 failed CI once and was fixed in `65c6361`) |
| `nosec`, `noqa`, `@Suppress` | 0 | - |
| Private keys, GitHub/Tailscale tokens, password literals | 0 | - |
| The five untracked user files | 0 commits | untouched |

## Findings fixed during the work

| Finding | Fix |
|---------|-----|
| Two asserts in `app_version.py` failed bandit in CI and blocked the release | if-guard instead (`65c6361`) |
| Update APK allowlist accepted only github.com on port 443, so the own server (port 8443) and `release-assets.githubusercontent.com` were rejected | own API host, port and path `/api/v1/app/apk` allowed, plus release-assets (`7c08cf8`) |
| Server always answered `latestVersionCode=1`, so phones were never offered an update | release timer publishes `latest.json`; backend serves it as mandatory (`2711bcb`, `ab8ea3a`) |
| Backend image ran as root, unpinned, without healthcheck or migrations | multi-stage, non-root, digest-pinned, HEALTHCHECK, migrations first (`1469b95`) |
| 13 lint warnings unexplained | justified in `android/app/lint.xml` (`92f6052`) |
| README and PRIVACY described an older state | rewritten (`fed70f3`) |
| A mutation that left a test-file-name rule untested survived | test now creates the badly named file (`2711bcb`) |

## Clean clone (`git clone` into /tmp/fs-clean, commands from README and CONTRIBUTING only)

- Backend: `pip install -r requirements-dev.txt` passed; ruff format/check and mypy clean; pytest 241 passed (integration tests need the databases and are run separately).
- Android (`ANDROID_HOME=/opt/android-sdk`): ktlintCheck, testDebugUnitTest, lintDebug, assembleDebug passed; 351 tests, 0 failures, 0 errors, 0 skipped; lint 0 errors, 0 warnings.
- Signed release is built only by CI (signing secrets never leave CI and the build host).
- One pytest warning comes from third-party code (fastapi's opentelemetry import and starlette's httpx testclient), not from FastShare.

## Known host quirk

Rootless podman in a home directory with a restrictive default ACL cannot run the non-root image; see TROUBLESHOOTING.md. The image itself was verified in an ACL-free storage root: /healthz 200, uid 10001, healthcheck OK.
