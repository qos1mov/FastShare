# Final report

State at the end of the final production mission. Numbers are measured after the last code change; device behaviour is NOT VERIFIED until reported from real phones.

## Exit criteria

| Criterion | Evidence | Status |
|-----------|----------|--------|
| Backend unit + integration green | 241 unit + 7 integration passed (248 together) | met |
| ruff, mypy, bandit, pip-audit | clean; bandit 0 findings; pip-audit no known vulnerabilities | met |
| Backend coverage | line 93.1% (1403/1507), branch 88.7% (275/310); CI gate requires 90/85 | met |
| Migrations up and down | test DB: upgrade head, downgrade base (0 tables), upgrade head; downgrade -1 and upgrade head with data | met |
| Repository validator | OK, 259 tracked files | met |
| Android ktlint, unit and Robolectric tests | 351 tests, 0 failures, 0 errors, 0 skipped | met |
| Android lint | 0 errors, 0 warnings; two ids justified in android/app/lint.xml | met |
| Debug and signed release builds | assembleDebug/assembleRelease green locally; CI signs the release, apksigner verify OK, certificate equals FASTSHARE_RELEASE_CERT_SHA256 | met |
| docs/API.md equals /openapi.json | contract test in the backend suite | met |
| No emulator host, TODO/FIXME, skips, debug prints or secrets | docs/REVIEW.md | met |
| No GAP in HAND_TRANSFER | 14 COVERED, 15 FIXED, 7 NOT VERIFIED, 0 GAP | met |
| Backend reachable publicly with passing smoke | scripts/smoke_public.py over the Funnel URL: SMOKE PASSED | met |
| Release APK delivered | GitHub release on every push to main; also published by the home server and zipped to the user's drive | met |
| Clean-clone build from docs | docs/REVIEW.md | met |
| Mandatory in-app update | backend serves the newest release as mandatory; app blocks with no Later action; tested with mutants | met (install on a phone NOT VERIFIED) |
| CI, CodeQL, dependency review, Dependabot | CI green on main (one workflow per push); CodeQL runs on pull requests and weekly; dependency review on pull requests | met |
| Merge and release | the user asked for direct pushes to main; each push publishes a release | done at the user's request |

## NOT VERIFIED (needs real phones, camera or hands)

- Install of the release APK, and the mandatory update flow installing over an installed app.
- Gallery send and Hand Mode (grab on one phone, drop on the other) between two phones.
- Camera deny, allow and permanent denial; camera in use by another app.
- Killing the app or airplane mode mid-transfer on a phone.
- Large (over 20 MB) and HEIC photos from a real camera; received photo keeps its date.
- Rotation and process death on a device (the screen is locked to portrait).
- Emulator runs and LeakCanary: no emulator or device in this environment.

## Known limits

- Phones on v0.1.130 or older cannot download the new update in-app (old allowlist); they need one manual install of a newer APK. After that every release arrives in-app.
- The server runs only while the PC is on and awake.
- AndroidX upgrades are left to Dependabot PRs because they change CameraX behaviour that needs a phone.
- A Google Play build would have to drop self-update (docs/PLAY_STORE.md).
