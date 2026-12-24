# Tasks

## 1. Manifest, Permissions, and App Discovery

- [x] 1.1 Update `app/src/main/AndroidManifest.xml` to add `FOREGROUND_SERVICE_MEDIA_PROJECTION`, extend `HostSessionService` with `android:foregroundServiceType="mediaPlayback|mediaProjection"`, and declare `<queries>` for music streaming apps (`com.spotify.music`, `com.google.android.apps.youtube.music`, `com.google.android.youtube`, `com.apple.android.music`, `deezer.android.app`, `com.soundcloud.android`, and `CATEGORY_APP_MUSIC`). Verify with `./gradlew compileDebugKotlin`.
- [x] 1.2 Implement `CaptureAppDiscovery` to list installed music apps (label, packageName, uid) with "Todo el audio multimedia" as the default option, and add unit tests in `CaptureAppDiscoveryTest` verifying filtering and fallback behavior (`./gradlew testDebugUnitTest --tests "*CaptureAppDiscoveryTest"`).

## 2. Protocol, Binary Frame Codec, and Server Broadcast

- [x] 2.1 Extend `ProtocolModels.kt` with live streaming control messages (`StreamModeState`, `StartLiveStream`, `StopLiveStream`, stream audio config: `OPUS`, `48000`, `2`, `20ms`, `targetBufferMs`) and implement `LiveAudioFrameCodec` (14-byte header `[magic/version, seq, targetMasterTimeMs]` + `opusPayload`). Add unit tests in `ProtocolSerializationTest` and `LiveAudioFrameCodecTest` verifying round-trip serialization and malformed frame rejection (`./gradlew testDebugUnitTest --tests "*ProtocolSerializationTest" --tests "*LiveAudioFrameCodecTest"`).
- [x] 2.2 Extend `HostKtorServer.kt` and `HostSessionManager.kt` to broadcast binary Opus frames exclusively to authenticated `ClientType.ANDROID` peers using bounded per-client queues (`BufferOverflow.DROP_OLDEST`) while notifying `ClientType.WEB` peers of `CHUNKED_STREAM` mode. Add tests in `HostKtorServerTest` verifying Android binary delivery, slow-client drop isolation, and Web exclusion (`./gradlew testDebugUnitTest --tests "*HostKtorServerTest"`).

## 3. Host Audio Capture, Signal Detection, and Opus Encoding

- [x] 3.1 Implement `CaptureSignalMonitor` combining PCM RMS / all-zeros detection (2.5 s window) with `AudioManager.isMusicActive` to emit `ACTIVE`, `IDLE_PAUSED`, and `BLOCKED_OR_MUTED` states, and verify all three transitions in `CaptureSignalMonitorTest` (`./gradlew testDebugUnitTest --tests "*CaptureSignalMonitorTest"`).
- [x] 3.2 Implement `OpusMediaCodecEncoder` and `OpusMediaCodecDecoder` (`MediaCodec` `audio/opus`, 48 kHz stereo, 20 ms frames, explicit `OpusHead` CSD-0/CSD-1/CSD-2 builder) and add unit tests for `OpusMediaFormatBuilderTest` verifying CSD headers and format configuration (`./gradlew testDebugUnitTest --tests "*OpusMediaFormatBuilderTest"`).
- [x] 3.3 Implement `HostAudioCaptureEngine` (`AudioPlaybackCaptureConfiguration` with global `USAGE_MEDIA`/`USAGE_GAME` + `excludeUid(myUid)` or `addMatchingUid(selectedUid)`, 20 ms `AudioRecord` reads, master clock timestamping, Opus encoding) and integrate `MediaProjection` lifecycle into `HostSessionService.kt`. Verify compilation and service lifecycle tests (`./gradlew testDebugUnitTest --tests "*HostSessionServiceRobolectricTest"`).

## 4. Android Client Jitter Buffer and Synchronized Stream Playback

- [x] 4.1 Implement `LiveStreamJitterBuffer` (ordered by `seq`/`localPlayTimeMs`, late-frame drop, gap/PLC silence synthesis, dynamic offset updates) and add unit tests in `LiveStreamJitterBufferTest` covering in-order playback, out-of-order arrival, late drops, and live offset shifts (`./gradlew testDebugUnitTest --tests "*LiveStreamJitterBufferTest"`).
- [x] 4.2 Implement `ChunkedStreamTransport` (implementing `AudioTransport` with `TransportKind.CHUNKED_STREAM`) and `SyncStreamPlaybackEngine` (`OpusMediaCodecDecoder` -> `LiveStreamJitterBuffer` -> `AudioTrack` `MODE_STREAM` + `DriftCorrectionController` + `DeviceOffsetRepository`), ensuring `PrebufferedFileTransport` remains unchanged. Verify with `./gradlew testDebugUnitTest --tests "*DriftCorrectionControllerTest" --tests "*PrebufferedFileTransportTest"`.

## 5. Host, Android Client, and Web Client UI Integration

- [x] 5.1 Update `AudioSyncViewModel.kt` and `HostRoomScreen.kt` to add the Local File vs Live Streaming mode selector, `MediaProjection` consent launcher, source app picker, live signal/blocked-capture status banner, and Host speaker `T = 0` echo guidance. Add Compose/ViewModel tests in `AudioSyncViewModelHostLifecycleTest` and `SessionScreensComposeTest` (`./gradlew testDebugUnitTest --tests "*AudioSyncViewModelHostLifecycleTest" --tests "*SessionScreensComposeTest"`).
- [x] 5.2 Update `ClientPlayerScreen.kt` (Android) to display live streaming status, buffer/drift telemetry, and live manual offset controls, and update `app/src/main/assets/web/app.js` + `index.html` to show a clear "Live streaming is Android-only" notice when the Host switches to `CHUNKED_STREAM`. Verify full test suite and debug APK build with `./gradlew testDebugUnitTest assembleDebug`.

## 6. End-to-End Verification

- [x] 6.1 Run `./gradlew testDebugUnitTest assembleDebug --no-daemon` and confirm all unit, Robolectric, and Compose tests pass and `app-debug.apk` builds cleanly with zero regressions in local file mode.
