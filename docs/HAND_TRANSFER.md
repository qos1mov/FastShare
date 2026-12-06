# Hand Transfer edge cases

Coverage matrix for Stage B of the final production mission. Status: COVERED (existing test), ADDED (test added in Stage B), FIXED (defect fixed and tested in Stage B), GAP (open, the Stage B step that closes it), NOT VERIFIED (needs a physical phone; reason given). Paths are relative to `android/app/src/main/java/com/fastshare/app/` unless they start with `backend/`.

| Edge case | Where handled | Test | Status |
|-----------|---------------|------|--------|
| Camera permission denied | ui/handtransfer/HandTransferScreen.kt: cameraLauncher, HandStatusCard (grant button) | ui/ScreensUiTest.kt | GAP (step 3: no Settings path after permanent denial) |
| Permission revoked mid-session | HandTransferScreen.kt: hasCamera read once in remember | none | GAP (step 3: re-check on ON_RESUME) |
| Camera in use by another app | camera/HandTrackingController.kt: start (bind exception only) | none | GAP (step 3: CameraState error mapping) |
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
| Network switch / airplane mode / server 5xx | transfer/TransferRepository.kt: send, downloadVerified | none | GAP (step 4: typed errors, retry) |
| Partial download | TransferIo.copyVerifying size check; PendingMedia discard | TransferIoTest.kt, TransferRepositoryReceiveTest.kt | COVERED (step 4 adds partial-body test) |
| Retry with backoff | backend accept/download in DOWNLOADING | backend/tests/test_download_retry.py | GAP (step 4: client side has no retry) |
| Idempotency | TransferRepository.send: Idempotency-Key is a new UUID per call | none | GAP (step 4: a retry creates a new transfer) |
| Duplicate events | GestureStateMachine duplicate timestamps; ReceiverReleaseDetector | GestureStateMachineTest.kt | COVERED |
| Replay | backend release one-shot, single-use grant | test_correlation.py, test_download_retry.py | COVERED (step 5 extends) |
| Clock skew | server clock decides the window; client timestamps are local only | none | GAP (step 5: document and test) |
| Large photos | TransferIo 64 KB streaming, maxUploadBytes 50 MB | TransferIoTest.kt | GAP (step 4: 50 MB constant-memory test) |
| HEIC/JPEG/PNG/WebP | mimeType passed through, no re-encode | none | GAP (step 4: per-MIME test) |
| EXIF | bytes copied unchanged (EXIF kept) | none | GAP (step 4: document decision) |
| Storage full | copyVerifying IOException -> discard | none | GAP (step 4: typed error) |
| MediaStore API 26-35 | transfer/PendingMedia.kt: IS_PENDING on 29+ | TransferRepositoryReceiveTest.kt (fake writer) | GAP (step 4: 26-28 entry visible while writing) |
| Rate limits on drop routes | backend/app/ratelimit.py used only by /devices/register | backend/tests/test_devices.py | GAP (step 5) |
| Non-gesture fallback | HandTransferScreen.kt: HandModeUnavailable; Send screen | ui/ScreensUiTest.kt | GAP (step 4: test for every HandModeSupport) |

Comment drift (resolved): HandDropSession said lost tracking opens the window, but GestureStateMachine turns a lost hand that carries a photo into CANCELLED (HOLDING -> TRACKING_LOST is not a legal transition). CANCELLED is the intended behaviour: the session withdraws the held transfer, and the KDoc now says so.

Mutation spot-checks (Stage B): removing `if (previous.carriesPhoto)` in HandDropSession.cancelHeld turns StallCancelDedupeTest red (2 failures). Removing `if (before == next) return` in onSenderState is an equivalent mutant: SourceDropCoordinator.onTransition ignores CANCELLED -> CANCELLED and HapticCues returns NONE for equal states, so no observable behaviour changes.
