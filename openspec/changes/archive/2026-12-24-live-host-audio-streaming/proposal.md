# Proposal

## Why

Actualmente Audio Sync solo permite reproducir archivos de audio almacenados localmente en el Host. Muchos usuarios reproducen música desde aplicaciones de streaming como Spotify o YouTube Music y desean compartir ese audio en sincronía hacia otros dispositivos Android en la misma red local, sin reemplazar el modo de archivo local existente.

## What Changes

- Agregar un **modo adicional de Streaming en vivo (Captura del Host)** seleccionable desde la sala del Host, manteniendo intacto el modo actual de archivo local pre-cargado (`PREBUFFERED_FILE`).
- Implementar captura de audio interno en el Host mediante `MediaProjection` + `AudioPlaybackCapture` (Android 10+ / API 29+), soportando tanto captura global de audio multimedia (`USAGE_MEDIA`/`USAGE_GAME`, excluyendo la propia app) como filtrado por aplicación específica (ej. Spotify, YouTube Music) descubierta vía `<queries>`.
- Agregar detección en vivo del estado de la señal capturada combinando energía RMS de PCM y `AudioManager.isMusicActive` para distinguir entre transmisión activa, música en pausa y apps/pistas que bloquean la captura.
- Implementar codificación y decodificación de baja latencia en **Opus** (`MediaCodec`, 48 kHz estéreo, frames de 20 ms) y distribución de frames binarios etiquetados con `targetMasterTimeMs` sobre el servidor Ktor hacia clientes Android conectados.
- Implementar el motor de reproducción de flujo continuo (`CHUNKED_STREAM`) en clientes Android con jitter buffer ordenado por timestamp maestro, `AudioTrack` en modo `STREAM`, corrección de deriva continua (`DriftCorrectionController`) y aplicación del offset calibrado por dispositivo (`DeviceOffsetRepository`).
- Mostrar un aviso claro en la UI sobre la limitación de Android respecto al altavoz del Host en `T = 0` durante captura de apps externas, y notificar a clientes Web conectados que el modo streaming en vivo es exclusivo para clientes Android.

## Capabilities

### New Capabilities
- `live-host-audio-streaming`: Captura de audio interno del Host (global o filtrada por aplicación), detección de señal/bloqueo, codificación y transporte en vivo con Opus, y reproducción sincronizada por jitter buffer en clientes Android coexistiendo con el modo de archivo local.

### Modified Capabilities
<!-- Sin cambios en requisitos de capacidades existentes: el modo de archivo local (`synchronized-local-playback`), el descubrimiento (`session-discovery-linking`) y la calibración (`acoustic-and-manual-calibration`) conservan intactos sus requisitos actuales. -->

## Impact

- **Android Manifest & Servicio**: `app/src/main/AndroidManifest.xml` (permiso `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `foregroundServiceType="mediaPlayback|mediaProjection"` en `HostSessionService`, y bloque `<queries>` para apps de música) y `HostSessionService.kt`.
- **Protocolo y Servidor**: `ProtocolModels.kt` (mensajes de control para modo streaming y formato binario de frames Opus), `HostKtorServer.kt` y `HostSessionManager.kt` (canal/broadcast binario con descarte de backpressure para clientes lentos).
- **Transporte y Audio**: implementación de `TransportKind.CHUNKED_STREAM` sobre `AudioTransport.kt`, nuevos `HostAudioCaptureEngine`, `OpusCodecEngine` (`MediaCodec`), `LiveStreamJitterBuffer` y `SyncStreamPlaybackEngine` reutilizando `SessionClockEngine`, `DriftCorrectionController` y `DeviceOffsetRepository`.
- **UI**: `HostRoomScreen.kt`, `ClientPlayerScreen.kt` y `AudioSyncViewModel.kt` (selector de modo Local vs Streaming, selector de app origen, indicador de señal/bloqueo y aviso de compatibilidad en cliente Web).
- **Dependencias**: sin nuevas librerías externas obligatorias; se utilizan APIs nativas de Android API 29+ (`AudioPlaybackCapture`, `MediaProjection`, `MediaCodec` Opus, `AudioTrack`).
