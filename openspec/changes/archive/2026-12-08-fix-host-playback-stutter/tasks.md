# Tasks

## 1. Drift Control & Stabilization Policy

- [x] 1.1 Actualizar `DriftCorrectionController` para soportar ventana de estabilización inicial, confirmación de deriva sostenida antes de emitir `HardSeek`, y modo sin auto-reinicio destructivo para el Host; verificar con pruebas unitarias en `DriftCorrectionControllerTest`.

## 2. Pre-Warm & Exact Decoder Alignment

- [x] 2.1 Refactorizar `SyncPlaybackEngine.schedulePlayAt` y `decodeAndStreamFile` para pre-abrir `MediaExtractor`, `MediaCodec` y los primeros frames PCM antes de esperar `targetLocalMs` y llamar `track.play()` en el instante objetivo; verificar mediante compilación y prueba de ciclo de reproducción.
- [x] 2.2 Manejar `MediaCodec.INFO_OUTPUT_FORMAT_CHANGED` (tasa de muestreo/canales reales) y alinear `streamFramesBasePosMs` al timestamp real entregado tras `SEEK_TO_CLOSEST_SYNC` descartando frames previos a `startPosMs`; verificar con pruebas unitarias de alineación/posición.
- [x] 2.3 Configurar el rol Host vs Cliente en `AudioSyncViewModel` al iniciar reproducción sincronizada y validar con `.\gradlew.bat testDebugUnitTest` que toda la suite pasa sin fallos ni omisiones.

## 3. Release Verification

- [x] 3.1 Compilar el APK release (`.\gradlew.bat assembleRelease`), verificar firma con `apksigner.bat verify --verbose --print-certs` y exportar a `descarga-celular/` listo para prueba en dispositivo físico.
