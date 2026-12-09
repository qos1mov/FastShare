# Changelog

Every push to `main` publishes a signed release `v0.1.N` (see docs/RELEASE.md). Each release is a mandatory in-app update.

## Unreleased

- Backend image: multi-stage, non-root (uid 10001), base pinned by digest, HEALTHCHECK on /healthz, migrations run before start; compose stack binds only 127.0.0.1.
- CI: CodeQL (Python, workflows), dependency review on pull requests, weekly Dependabot updates; CODEOWNERS, PR and issue templates, SECURITY.md, CONTRIBUTING.md.
- Android lint: 0 errors, 0 warnings; the two remaining warning ids are justified in android/app/lint.xml.
- Docs: CHANGELOG, third-party notices, operations runbook, Play Store checklist.

## v0.1.133 onward

- Hand Mode preload: the sender encrypts and uploads a preview and the photo on grab; the receiver verifies the hash before saving.
- Direct Wi-Fi path: NSD discovery of paired phones, a pinned TLS server and client, raced against the server relay; the server publishes a first-wins certificate pin per device.
- Motion and feel: the held photo follows the palm pose with a One Euro filter and short prediction, spring motion for grab, landing and a failed send, glass behind the photo, haptics and ringer-aware sound.
- Smoothness: sub-pixel `graphicsLayer` carry with no recomposition per frame, zero-allocation overlays, AGSL ring shader with warm-up, sound bank, blur pool, adaptive effects and a frame-budget monitor.
- Brand: new monochrome app icon (adaptive, with a themed layer), system splash, and a short animated splash.
- CI: CodeQL now runs on pull requests and weekly instead of on every push, so a push to `main` starts one workflow.
- Docs: stale status files removed; `docs/PROJECT_STATUS.md` rewritten.

## v0.1.132

- Every newer release blocks the app until it is installed: no Later action, back is consumed, the check runs on every resume. An offline first check still opens the app.
- The APK can come from the app's own server (`/api/v1/app/apk`) or from GitHub release assets; hash, package, version and signing certificate are still verified.
- Settings page and bottom bar removed. The app opens on Gallery; a floating round button switches between Gallery and Devices.
- Server: a timer publishes each new signed release (`latest.json`) after checking its hash, signature and certificate.
- Backend: `latest.json` fields validated without `assert` (bandit B101).

## v0.1.130

- `scripts/smoke_public.py`: end-to-end smoke test against a running backend (health, pairing, transfer with sha256 check, 401, 429 with Retry-After).

## v0.1.129

- Tests for receiver decline, server-only clock for the drop window, expiry of abandoned held transfers, lifecycle rules of the hand layer, cancelled sessions and send without gesture on every Hand Mode support level. No GAP left in docs/HAND_TRANSFER.md.
