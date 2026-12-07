# Releasing FastShare

## Automatic release on every push to main

The `release` job in `.github/workflows/ci.yml` runs only on `push` to `main`, and only after all 11 other jobs pass (repo validation, backend format, lint, typecheck, unit and integration tests, Android ktlint, lint, unit tests, assemble and APK validation). It is the only job with `contents: write`; the workflow default stays `contents: read`. Runs on `main` are never cancelled by a newer push, so a publish cannot be interrupted.

There is no separate tag-triggered workflow.

### Steps

1. Check that every required secret and variable is set, naming each missing one, and fail if any is.
2. Compute the version: `versionCode = 10100 + github.run_number`, `versionName = 0.1.<versionCode - 10000>`, tag `v<versionName>`. If the tag already exists on the remote (a rerun), publishing is skipped with a warning and the step summary says so.
3. Decode the keystore into `$RUNNER_TEMP`, restore the hand-model cache.
4. `./gradlew assembleRelease` with the version properties, `-PfastshareRequireProdUrl=true` and the production URL.
5. Verify: `apksigner verify --print-certs` digest equals `FASTSHARE_RELEASE_CERT_SHA256`; `aapt2 dump badging` shows the computed versionCode and versionName; the APK contains `lib/` ABIs and `assets/hand_landmarker.task`.
6. Rename to `FastShare-<versionName>.apk`, write `FastShare-<versionName>.apk.sha256`.
7. `gh release create <tag> --target <commit> --generate-notes` with both files.
8. Write a step summary (tag, sha256, cert digest, ABIs) and delete the decoded keystore, both with `if: always()`.

Each push to main therefore runs two release builds: the unsigned one in `android-assemble` and the signed one in `release`. The signed build cannot reuse the unsigned artifact because it needs the production URL and version properties. setup-gradle caching and the model cache keep the added time down.

`run_number` belongs to the workflow, not the commit. If `ci.yml` is renamed or replaced, the counter restarts and the job would compute a tag that already exists; it then skips publishing with a warning instead of overwriting a release. Bump the base (`10000`) or the minor version in that case.

## Secrets and variables (names only)

| Name | Kind | Content |
|------|------|---------|
| `FASTSHARE_KEYSTORE_BASE64` | secret | base64 of the PKCS12 keystore |
| `FASTSHARE_KEYSTORE_PASSWORD` | secret | keystore password |
| `FASTSHARE_KEY_ALIAS` | secret | key alias |
| `FASTSHARE_KEY_PASSWORD` | secret | key password (equal to the keystore password for PKCS12) |
| `FASTSHARE_RELEASE_CERT_SHA256` | variable | expected signing certificate SHA-256 |
| `FASTSHARE_PROD_URL` | variable | production API base URL, `https://...` ending in `/` |

The release job refuses to publish without `FASTSHARE_PROD_URL`, so no APK ever ships pointing at the `https://fastshare.invalid/` placeholder. Set it with:

```bash
gh variable set FASTSHARE_PROD_URL -R qos1mov/FastShare --body 'https://<real-host>/'
```

## Keystore

The release keystore (PKCS12, RSA 4096, alias in the secret) was generated on 2026-12-05 and lives only on the maintainer VPS in `~/.fastshare/release/` (directory 0700, files 0600), next to `credentials.env`. It is never committed; `scripts/ci/repo_validate.py` fails the build if a `.jks`, `.keystore` or `.p12` file is tracked.

**Back it up offline now.** Android only installs an update over an existing app when both are signed by the same key. If this keystore is lost or regenerated, every installed copy must be uninstalled to update, losing local app data.

Public signing certificate SHA-256:

```
345e7853ab2199875441cbe56b238bfb976c833e96fc3e66a72e1e63f2933829
```

The app also refuses an in-app update whose signing certificates differ from the installed app's (`UpdateVerifier`), and the backend can announce the expected digest through `app_signing_cert_sha256` (`signingCertSha256` in `/api/v1/app/version`).

## Rotating the key

Do not rotate without a migration plan. Android supports key rotation only through APK Signature Scheme v3 lineage (`apksigner rotate`), which needs the old key. With the old key lost, rotation is impossible and users must reinstall.

## Verifying a published release

```bash
gh release download v0.1.<n> -R qos1mov/FastShare -D /tmp/fs-rel
cd /tmp/fs-rel && sha256sum -c FastShare-0.1.<n>.apk.sha256
$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs FastShare-0.1.<n>.apk
```

The SHA-256 digest printed by apksigner must equal the value above.

The +100 offset exists because local test builds already used versionCode 10014-10020 on real phones; Android refuses to install a lower versionCode over a higher one, so every CI release must stay above them.
