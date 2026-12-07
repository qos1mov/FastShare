## What and why

<!-- One or two sentences: the change and the reason for it. -->

## Checks run after the last change

- [ ] Backend: ruff format --check, ruff check, mypy, pytest (unit), pytest -m integration, bandit
- [ ] Android: ktlintCheck, testDebugUnitTest, lintDebug, assembleDebug, assembleRelease
- [ ] `python scripts/ci/repo_validate.py`
- [ ] docs/API.md still matches /openapi.json (contract test)

## Not verified

<!-- Anything that needs a real phone, camera or hands. Write NOT VERIFIED and why. -->
