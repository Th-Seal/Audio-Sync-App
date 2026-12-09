# Design

## Context

Véase `proposal.md` para la motivación. Actualmente `SyncPlaybackEngine.schedulePlayAt()` espera todo `waitMs` antes de instanciar `MediaExtractor`, `MediaCodec` y `AudioTrack`, de modo que el arranque del pipeline ocurre después de `targetHostTimeMs`. Luego `startDriftMonitor()` mide el error contra el reloj de pared a los 250 ms usando `AudioTrack.getTimestamp()`/`playbackHeadPosition`, y ante un error > 20 ms dispara `DriftAction.HardSeek` en `DriftCorrectionController`, destruyendo `AudioTrack` y reiniciando la pista en bucle.

## Goals / Non-Goals

**Goals:**
- Eliminar los cortes/saltos audibles en el Host (y clientes Android) durante el arranque y la reproducción continua.
- Pre-abrir `MediaExtractor`/`MediaCodec`/`AudioTrack` y precargar el primer bloque PCM antes de llamar `track.play()` en `targetLocalMs`.
- Mantener medición fiel de posición ante `MediaExtractor.seekTo(..., SEEK_TO_CLOSEST_SYNC)` y `MediaCodec.INFO_OUTPUT_FORMAT_CHANGED`.
- Evitar `HardSeek` en el reloj maestro (Host) y durante la ventana de estabilización inicial en clientes.

**Non-Goals:**
- Cambiar el protocolo WebSocket ni el motor Web Audio del cliente navegador (`assets/web/app.js`).
- Reemplazar `MediaCodec`/`AudioTrack` por una dependencia externa (ExoPlayer/Media3).

## Decisions

1. **Pre-calentamiento del pipeline antes de `targetLocalMs`**
   - Al entrar en `schedulePlayAt()`, lanzar la preparación en `Dispatchers.IO` de inmediato: abrir `MediaExtractor`, hacer `seekTo` al sync frame previo si `startPosMs > 0`, configurar `MediaCodec`, iniciar `AudioTrack` en estado listo (con `play()` ejecutado recién cuando falte ~0 ms para `targetLocalMs`, o pre-llenando los primeros frames PCM antes de `play()`).
   - Alternativa considerada: restar una constante fija de latencia al `targetHostTimeMs`. Descartada porque el tiempo de apertura de `MediaExtractor`/`MediaCodec` varía según archivo y dispositivo (MP3 vs FLAC/AAC).

2. **Alineación exacta de posición decodificada y manejo de `INFO_OUTPUT_FORMAT_CHANGED`**
   - Si `seekTo(SEEK_TO_CLOSEST_SYNC)` aterriza antes de `startPosMs`, descartar buffers PCM cuyo `presentationTimeUs / 1000` sea anterior a `startPosMs` (o ajustar `streamFramesBasePosMs` al timestamp exacto del primer frame escrito en `AudioTrack`) para que el conteo de frames coincida con el audio realmente enviado al DAC.
   - Procesar `MediaCodec.INFO_OUTPUT_FORMAT_CHANGED` leyendo `MediaFormat.KEY_SAMPLE_RATE` y `KEY_CHANNEL_COUNT` reales de `codec.outputFormat` antes de crear/recrear el `AudioTrack` y actualizar `activeSampleRateHz`.

3. **Estabilización de deriva y protección contra bucle `HardSeek`**
   - Introducir un período de gracia inicial tras `track.play()` (ej. 800 ms) antes de evaluar `DriftAction`, y exigir confirmaciones consecutivas o error sostenido antes de emitir `HardSeek`.
   - Además, cuando `SyncPlaybackEngine` opera en modo Host (o mediante política de `DriftCorrectionController` / `SyncPlaybackEngine`), el Host es la referencia maestra: una vez iniciada la reproducción, no debe autodestruir su `AudioTrack` con `HardSeek` ante latencia de DAC; si el Host se desfasa al inicio, solo ajusta su velocidad suavemente o re-ancla una sola vez si se indica explícitamente, preservando audio continuo sin saltos.

## Risks / Trade-offs

- [Pre-llenar `AudioTrack` antes de `play()` en algunos OEM] → Llenar como máximo 1–2 buffers pequeños antes de `track.play()` y esperar `targetLocalMs` con `delay()` corto; si el dispositivo exige `play()` antes de `write()`, iniciar con volumen `0f` / silencio breve y unmute en `targetLocalMs` o abrir `MediaCodec` + decodificar el primer frame en memoria antes de `play()`. (Decodificar el primer frame en memoria + crear `AudioTrack` antes de `targetLocalMs` es portable en todos los Android API 29+ sin depender de peculiaridades de `write()` antes de `play()`).
- [Recrear `AudioTrack` al recibir `INFO_OUTPUT_FORMAT_CHANGED`] → Diferir la creación definitiva de `AudioTrack` hasta recibir el primer `INFO_OUTPUT_FORMAT_CHANGED` o el primer buffer de salida válido de `MediaCodec`, evitando crear un `AudioTrack` descartable.
