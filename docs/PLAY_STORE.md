# Google Play readiness

FastShare is distributed as a signed APK from GitHub releases and its own server. It is not on Google Play. This list records what a Play release would need.

| Item | Status |
|------|--------|
| targetSdk meets Play's current minimum | done (targetSdk 36) |
| Release signed, R8 minify on | done (CI release job) |
| Android App Bundle (`bundleRelease`) | not done: CI builds an APK |
| `REQUEST_INSTALL_PACKAGES` and in-app self-update | blocker: Play forbids apps updating themselves outside Play. A Play flavour must drop the permission, the update gate and the APK download, and rely on Play updates |
| Privacy policy URL | needed: publish docs/PRIVACY.md at a public URL |
| Data safety form | ready to fill from docs/PRIVACY.md: photos relayed and deleted after transfer or expiry; device name and random id stored; no ads, no analytics; camera frames stay on the phone |
| Camera permission rationale | in app (Hand Mode is optional; Gallery send works without it) |
| Store listing, screenshots, content rating | not done |
| Play App Signing | decide before upload; the current key lives only on the build host |
