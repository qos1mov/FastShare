# Hand Transfer edge cases

Coverage matrix for Stage B of the final production mission. Status: COVERED (existing test), ADDED (test added in Stage B), FIXED (defect fixed and tested in Stage B), GAP (open, the Stage B step that closes it), NOT VERIFIED (needs a physical phone; reason given). Paths are relative to `android/app/src/main/java/com/fastshare/app/` unless they start with `backend/`.

| Edge case | Where handled | Test | Status |
|-----------|---------------|------|--------|
| Camera permission denied | ui/handtransfer/HandTransferScreen.kt: cameraLauncher + camera/CameraAccessPolicy (ASK / BLOCKED); BLOCKED shows Open Settings (ACTION_APPLICATION_DETAILS_SETTINGS) | camera/CameraAccessPolicyTest.kt (8-row table), ui/ScreensUiTest.kt handModeCameraBlockedOffersSettings | FIXED (system dialog behaviour NOT VERIFIED on a device) |
| Permission revoked mid-session | HandTransferScreen.kt: ON_RESUME re-reads the permission; a revoke stops the camera (running needs hasCamera), a grant clears BLOCKED | camera/CameraAccessPolicyTest.kt revokedInSettingsAfterAGrantAsksAgain | FIXED (Android kills the process on revoke; resume path NOT VERIFIED on a device) |
| Camera in use by another app | camera/HandTrackingController.kt: observes CameraInfo.cameraState; IN_USE / DISABLED stop Hand Mode with CameraFailureException, recoverable errors left to CameraX; NO_CAMERA and MODEL typed too; HandStatusCard shows one message per kind | camera/CameraFailureTest.kt, ui/ScreensUiTest.kt handModeCameraInUseShowsItsOwnMessage | FIXED (real camera contention NOT VERIFIED on a device) |
| No hand detected | gesture/GestureStateMachine.kt: onMissingHand | gesture/GestureStateMachineTest.kt | COVERED |
| Hand lost mid-pick | GestureStateMachine.kt: onMissingHand (carriesPhoto -> CANCELLED) | GestureStateMachineTest.kt | COVERED (real camera NOT VERIFIED) |
| Camera stalls, no frames while holding | gesture/StallWatchdog.kt; HandTransferScreen.kt polls every 200 ms and feeds GestureStateMachine.onTick | gesture/StallWatchdogTest.kt, drop/StallCancelDedupeTest.kt | FIXED (repeated CANCELLED ticks withdraw once, one CANCEL haptic, one CANCELLED status; real camera NOT VERIFIED) |
| Multiple hands | HandTrackingController.kt: setNumHands(1) | none | NOT VERIFIED (MediaPipe on device) |
| Low light | MediaPipe confidence -> minConfidence in GestureStateMachine | GestureStateMachineTest.kt (low confidence = no hand) | NOT VERIFIED (real sensor) |
| Front/back camera | HandTrackingController.kt: DEFAULT_FRONT_CAMERA only, mirror = true | gesture/HandObservationMapperTest.kt | NOT VERIFIED (front only by design) |
| Orientation change | HandObservationMapper.kt: rotationDegrees; rememberSaveable mode state | HandObservationMapperTest.kt | GAP (step 3: restore test) |
| Process death and restore | HandTransferScreen.kt: rememberSaveable modeActive, receiveMode, chosenReceiver | none | GAP (step 3) |
| App backgrounded during transfer | HandTransferScreen.kt: ON_STOP -> modeActive=false, onDispose stop + cancelHeld | none | GAP (step 3: test) |
| Screen off | same ON_STOP path | none | NOT VERIFIED (device) |
| Low memory | KEEP_ONLY_LATEST backpressure, 64 KB buffers | transfer/TransferIoTest.kt | NOT VERIFIED (device) |
| Thermal throttling | FrameStats (fps only) | camera/FrameStatsTest.kt | NOT VERIFIED (device) |
| Lifecycle leak: camera | HandTrackingController.kt: stop unbindAll | none | GAP (step 3: binder interface + test) |
| Lifecycle leak: MediaPipe | HandTrackingController.kt: stop closes landmarker on analysis thread | none | GAP (step 3: single close test) |
| Lifecycle leak: WebSocket | backend/app/api/v1/ws.py; Android client | backend/tests/test_ws.py | GAP (step 3: check the Android side) |
| Lifecycle leak: coroutines | rememberCoroutineScope, DropCoordinator jobs | drop/HandDropSessionTest.kt | GAP (step 3) |
| Double tap / rapid re-arm | gesture/TerminalRearm.kt; ReceiverDropCoordinator inFlight; ReceiverReleaseDetector cooldown | TerminalRearmTest.kt, HandDropSessionTest.kt | COVERED (exhaustive table: step 2) |
| Receiver offline | drop/ReceiverChoice.kt (offline peer still selectable; window on server) | ReceiverChoiceTest.kt | COVERED |
| Receiver declines | backend transfers.py: reject | backend/tests/test_transfers.py | GAP (step 5: explicit status tests) |
| Receiver timeout | backend held window (hand_left_at + window) | backend/tests/test_correlation.py | COVERED |
| Network switch / airplane mode / server 5xx | transfer/RetryPolicy.kt (I/O, 5xx, 429 retried; 4xx and checksum errors not); TransferRepository.kt | transfer/RetryPolicyTest.kt, TransferRepositoryReceiveTest.kt | FIXED (retry with backoff; typed UI errors still GAP; a real Wi-Fi to mobile switch NOT VERIFIED) |
| Partial download | TransferIo.copyVerifying size check; PendingMedia discard; RetryPolicy downloads again into a fresh entry | TransferIoTest.kt, TransferRepositoryReceiveTest.kt (bodyCutMidwayIsDownloadedAgainIntoAFreshEntry) | FIXED |
| Retry with backoff | backend accept/download in DOWNLOADING; client transfer/RetryPolicy.kt (3 attempts, 500 ms doubling, max 8 s, Retry-After on 429) | backend/tests/test_download_retry.py, RetryPolicyTest.kt | FIXED (backend 429 + Retry-After on drop routes is step 5) |
| Idempotency | TransferRepository.send: one Idempotency-Key for every create attempt; a failed PUT is not replayed (server marks it FAILED) and the transfer is cancelled | TransferRepositoryReceiveTest.kt (createIsRetriedWithTheSameIdempotencyKeyAfterA503, failedUploadIsNotReplayedAndTheTransferIsWithdrawn) | FIXED (backend reuse of a key with a different payload is step 5) |
| Duplicate events | GestureStateMachine duplicate timestamps; ReceiverReleaseDetector | GestureStateMachineTest.kt | COVERED |
| Replay | backend release one-shot, single-use grant | test_correlation.py, test_download_retry.py | COVERED (step 5 extends) |
| Clock skew | server clock decides the window; client timestamps are local only | none | GAP (step 5: document and test) |
| Large photos | TransferIo 64 KB streaming, maxUploadBytes 50 MB | TransferIoTest.kt, TransferIoLargeStreamTest.kt (50 MB generated stream; every read and write <= 64 KB; size and SHA-256 exact; a 128 KB buffer mutant fails) | COVERED |
| HEIC/JPEG/PNG/WebP | mimeType passed through, no re-encode; backend app/media.py detect_image_mime + HEIF-family rule | backend/tests/test_media_formats.py (byte-for-byte round trip per format, mime units) | COVERED (gallery pick per MIME on a device NOT VERIFIED) |
| EXIF | Decision: bytes are copied unchanged, so EXIF (camera, time and GPS location when recorded) is kept; see docs/PRIVACY.md | backend/tests/test_media_formats.py test_jpeg_exif_segment_is_kept | COVERED (decision documented) |
| Storage full | copyVerifying IOException -> discard | none | GAP (step 4: typed error) |
| MediaStore API 26-35 | transfer/PendingMedia.kt: IS_PENDING on 29+; on 26-28 StagedMediaEntry writes to cacheDir/incoming and inserts into MediaStore only on publish (discard deletes the temp file) | TransferRepositoryReceiveTest.kt (fake writer), StagedMediaEntryTest.kt (no insert before publish, exact bytes, temp removed on publish/discard/failed insert, SDK 26 and 28 stage; SDK-bound and temp-delete mutants fail) | FIXED (real MediaStore on an API 26-28 device NOT VERIFIED) |
| Rate limits on drop routes | backend/app/api/v1/transfers.py: per-device token bucket on every transfer route, 429 + Retry-After; client RetryPolicy honours it | backend/tests/test_rate_limits.py, backend/tests/test_api_doc_contract.py | FIXED (in-process buckets; a shared Redis limiter for several workers is Stage C) |
| Non-gesture fallback | HandTransferScreen.kt: HandModeUnavailable; Send screen | ui/ScreensUiTest.kt | GAP (step 4: test for every HandModeSupport) |

Comment drift (resolved): HandDropSession said lost tracking opens the window, but GestureStateMachine turns a lost hand that carries a photo into CANCELLED (HOLDING -> TRACKING_LOST is not a legal transition). CANCELLED is the intended behaviour: the session withdraws the held transfer, and the KDoc now says so.

Mutation spot-checks (Stage B): removing `if (previous.carriesPhoto)` in HandDropSession.cancelHeld turns StallCancelDedupeTest red (2 failures). Removing `if (before == next) return` in onSenderState is an equivalent mutant: SourceDropCoordinator.onTransition ignores CANCELLED -> CANCELLED and HapticCues returns NONE for equal states, so no observable behaviour changes.
