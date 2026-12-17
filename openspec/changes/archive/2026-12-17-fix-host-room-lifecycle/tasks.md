# Tasks

## 1. Host Foreground Service & Manifest Compatibility

- [x] 1.1 Actualizar `HostSessionService` y `AndroidManifest.xml` para separar `ACTION_STOP` (silencioso) de `ACTION_STOP_FROM_NOTIFICATION` y restringir `foregroundServiceType` a `mediaPlayback` en Android 14+; verificado en `HostSessionServiceRobolectricTest` (commit `87ad9b4`).

## 2. Session Transition Serialization & Server Port Fallback

- [x] 2.1 Refactorizar `AudioSyncViewModel` (`sessionTransitionMutex`, `tearDownSessionsLocked`, ejecución en `Dispatchers.IO`) y `HostKtorServer.start()` (rango de respaldo `8765..8775` + `0`); verificado con `AudioSyncViewModelHostLifecycleTest` y `.\gradlew.bat testDebugUnitTest` (commit `87ad9b4`).

## 3. Release Packaging

- [x] 3.1 Compilar y verificar el APK release firmado (`v1.0.1`, commit `ea55713`) publicado en GitHub Releases.
