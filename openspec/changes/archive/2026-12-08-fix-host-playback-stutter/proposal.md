# Proposal

## Why

La reproducción de audio en el dispositivo Host presenta "saltos" audibles continuos poco después de iniciar o re-posicionar una pista, porque `SyncPlaybackEngine` abre el decodificador y el `AudioTrack` después de la marca de tiempo objetivo y `DriftCorrectionController` interpreta la latencia inicial de decodificación/buffering (> 20 ms) como deriva real, disparando reinicios destructivos (`HardSeek`) en bucle.

## What Changes

- Pre-calentar `MediaExtractor`, `MediaCodec` y `AudioTrack` antes de `targetHostTimeMs` para que el primer bloque PCM esté listo al instante programado en `SyncPlaybackEngine`.
- Anclar `streamFramesBasePosMs` al timestamp real entregado por `MediaExtractor`/`MediaCodec` (descartando muestras previas a `startPosMs`) y manejar `MediaCodec.INFO_OUTPUT_FORMAT_CHANGED` para actualizar la tasa de muestreo real del `AudioTrack` (por ejemplo en pistas HE-AAC/SBR).
- Incorporar una ventana inicial de estabilización antes de permitir correcciones de deriva y proteger al motor frente a `HardSeek` repetitivos por latencia transitoria del pipeline de audio (`AudioTimestamp` / buffer inicial), priorizando ajuste suave de velocidad (`AdjustRate`) o re-anclaje limpio según corresponda.
- Mantener la coherencia con la sincronización hacia clientes Android y Web sin introducir saltos en la pista del Host.

## Capabilities

### New Capabilities

### Modified Capabilities
- `synchronized-local-playback`: Refinar `Coordinated playback and drift control` para garantizar pre-apertura del decodificador antes de la marca de tiempo objetivo, manejo correcto de cambios de formato PCM y estabilización de arranque sin reinicios abruptos (`HardSeek`) por latencia de buffering.

## Impact

- `app/src/main/java/com/audiosync/app/audio/SyncPlaybackEngine.kt`
- `app/src/main/java/com/audiosync/app/audio/DriftCorrectionController.kt`
- `app/src/main/java/com/audiosync/app/ui/AudioSyncViewModel.kt` (si requiere indicar rol Host/Cliente al motor de reproducción)
- Pruebas unitarias en `app/src/test/java/com/audiosync/app/audio/`
