# FastShare Security

Every mitigation below names the test that proves it. Backend tests live in `backend/tests/`, Android tests in `android/app/src/test/java/com/fastshare/app/`. A row without a test says so.

## Principles

1. Every photo is private user data.
2. Camera frames never leave the device.
3. A transfer reaches only a paired device, and only after the receiver accepts it (or claims it with a correlated gesture).
4. Photos are not kept on the server after the transfer ends or expires.

## Threat model

| Threat | Mitigation | Proven by |
|--------|------------|-----------|
| Unauthenticated access | Every route except register, health and version needs a bearer token | `test_devices.py::test_endpoints_require_auth`, `test_transfers.py::test_create_requires_auth`, `test_correlation.py::test_release_requires_auth` |
| Token theft from the database | Only the SHA-256 of the opaque token is stored | `test_devices.py::test_raw_token_is_never_stored`, `test_devices.py::test_register_returns_opaque_token` |
| Long-lived or stolen tokens | Expiry, rotation and revocation | `test_devices.py::test_token_expiry_boundary`, `test_rotate_invalidates_old_token`, `test_revoke_disables_device`, `test_ws.py::test_revoked_token_closes_4401` |
| Registration flooding | Per-IP and global rate limits | `test_devices.py::test_registration_rate_limit`, `test_global_rate_limit` |
| Pairing abuse | Single-use, expiring codes; no self-pairing; revoked devices cannot pair | `test_devices.py::test_pairing_code_single_use`, `test_pairing_code_expires`, `test_cannot_pair_with_self`, `test_pairing_code_from_revoked_device`, `test_unknown_pairing_code` |
| Sending to strangers | Target must be a paired device; unpaired and unknown targets look the same | `test_transfers.py::test_target_is_required`, `test_unpaired_and_unknown_target_look_the_same`, `test_devices.py::test_list_is_scoped_to_paired_devices` |
| IDOR and ID guessing | Non-participants get 404 on every transfer route | `test_transfers.py::test_non_participant_gets_404_everywhere`, `test_guessed_transfer_id_matches_missing` |
| Unauthorized download | Download needs a single-use, expiring grant bound to one transfer, issued only on accept | `test_transfers.py::test_download_requires_valid_single_use_grant`, `test_grant_expires`, `test_grant_from_other_transfer_is_refused`, `test_integration.py::test_download_grant_single_use_and_expiry` |
| Path traversal | File names are sanitized; blobs use UUID keys | `test_transfers.py::test_path_traversal_filename_is_sanitized` |
| Malicious or corrupt upload | MIME vs magic bytes, declared SHA-256, size limit enforced while streaming, single upload | `test_transfers.py::test_mime_signature_mismatch`, `test_checksum_mismatch`, `test_oversize_upload_is_cut_off`, `test_short_upload_is_refused`, `test_second_upload_is_refused` |
| Tampered download | Receiver confirms the SHA-256 on complete | `test_transfers.py::test_receiver_checksum_mismatch_fails` |
| Duplicate creates | Idempotency-Key returns the same transfer | `test_transfers.py::test_idempotency_key_prevents_duplicates`, `test_integration.py::test_idempotency_key_returns_same_row` |
| Races between accept, reject and release | Exactly one winner | `test_transfers.py::test_concurrent_accept_and_reject`, `test_integration.py::test_concurrent_accept_and_reject_one_winner`, `test_correlation.py::test_concurrent_releases_have_one_winner` |
| Gesture hijack or replay | Only the source signals hand-left; only the target can release, inside the window; no second grant | `test_correlation.py::test_hand_left_only_by_source`, `test_wrong_receiver_cannot_claim`, `test_release_just_outside_window`, `test_duplicate_release_is_refused`, `test_release_replay_is_refused`, `test_normal_transfer_is_never_claimed_by_release` |
| Forged WebSocket offers | Source comes from the authenticated session; receivers cannot offer; auth timeout; frame size limit | `test_ws.py::test_forged_offer_is_refused`, `test_receiver_cannot_offer`, `test_offer_source_comes_from_session`, `test_auth_timeout_closes_4401`, `test_oversize_frame_closes_1009` |
| Stale data left on the server | Blobs deleted on reject, cancel and expiry | `test_transfers.py::test_reject_and_cancel_delete_blob`, `test_transfer_expires_on_access`, `test_cleanup_tolerates_failed_delete` |
| Malicious update source | APK URL served only for allowlisted https hosts | `test_app_version.py::test_unsafe_url_is_not_served`, `test_allowlisted_release_url_is_served` |
| Malicious update package | Update installed only if its SHA-256 matches and its signing certificates equal the installed app's | Android `update/UpdateVerifierTest`, `update/UpdateInstallerTest` |
| Secrets or keystores committed | CI fails on key headers, tokens, password literals and keystore files | `test_repo_validate.py::test_secret_patterns_trigger`, `test_keystore_files_trigger`, `test_password_literal_in_kts_triggers`; contract fixtures: `test_contract.py::test_fixtures_hold_no_secrets` |
| Release pointing at a placeholder server | `-PfastshareRequireProdUrl=true` fails the build on `https://fastshare.invalid/`; the release job requires `FASTSHARE_PROD_URL` | No unit test; verified by running the build (see `docs/TESTING.md`) |
| Man-in-the-middle | Release base URL must be https (build-time check) | No unit test; certificate pinning is not implemented |
| Man-in-the-middle on the direct Wi-Fi path | Mutual TLS between paired phones; each side accepts only the certificate whose SHA-256 the backend published for that peer (`tls_pin`, first pin wins); an unknown or wrong pin fails the handshake before any byte, and the photo bytes are still the sealed preload ciphertext checked by SHA-256 | `lan/PinnedTlsTest`, `lan/LanPartTransferTest` (wrong pin and unpaired client refused; two mutants killed), `lan/LanKeyManagerTest`; a real Keystore key on two phones NOT VERIFIED |
| Camera privacy | Frames processed on device only; camera runs only in Hand Mode | Design only; Not verified on a device |

## Release signing

The release key lives outside the repository (`docs/RELEASE.md`). The release job compares the APK signer digest with `FASTSHARE_RELEASE_CERT_SHA256` before publishing.

## Not yet done

- Certificate pinning on the Android client.
- Malware scanning of uploads.
- Audit logging of transfer events.
