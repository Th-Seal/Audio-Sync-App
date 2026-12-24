# Design

## Context

`Audio-Sync-App` (Android `minSdk = 29`, `targetSdk = 35`) implementa actualmente una arquitectura en 3 capas:
1. **Capa 1 — Reloj maestro NTP** (`SessionClockEngine`) sobre WebSocket en `HostKtorServer`.
2. **Capa 2 — Transporte de audio desacoplado** (`AudioTransport.kt`), actualmente solo con `PrebufferedFileTransport` (`TransportKind.PREBUFFERED_FILE`), dejando `TransportKind.CHUNKED_STREAM` reservado.
3. **Capa 3 — Calibración acústica y manual** (`HostAcousticCalibrator`, `DeviceOffsetRepository`, `DriftCorrectionController`).

Ver `proposal.md` para la motivación. El diseño introduce el modo `CHUNKED_STREAM` para capturar audio de apps externas en el Host (como Spotify y YouTube Music) y transmitirlo en Opus a clientes Android sin alterar el modo local.

## Goals / Non-Goals

**Goals:**
- Reutilizar al 100% `SessionClockEngine`, `DeviceOffsetRepository`, `DriftCorrectionController` y el descubrimiento/vinculación de sala existentes.
- Mantener una latencia de extremo a extremo predecible (~160–220 ms de buffer objetivo) con bajo consumo de ancho de banda Wi-Fi/Hotspot (~128–192 kbps por cliente mediante Opus).
- Aislar completamente el pipeline de streaming en vivo detrás de `TransportKind.CHUNKED_STREAM` para que el modo de archivo local no sufra regresiones.
- Evitar dependencias nativas externas (JNI/libopus) aprovechando `MediaCodec` (`audio/opus`) disponible nativamente desde Android 10 (API 29).

**Non-Goals:**
- Soporte de clientes Web en modo streaming en vivo (solo clientes Android).
- Interceptar, silenciar o retrasar el altavoz local del Host cuando el audio proviene de apps externas con DRM (limitación del sistema operativo Android sin root).
- Integración con APIs privadas/extractores de Spotify o YouTube Music.

## Decisions

### 1. Captura interna con `MediaProjection` + `AudioPlaybackCapture`
- **Decisión**: Usar `AudioPlaybackCaptureConfiguration` dentro de `HostSessionService` ampliado con `foregroundServiceType="mediaPlayback|mediaProjection"`.
- **Por qué**: Es la única API oficial de Android (API 29+) capaz de capturar audio de apps nativas como Spotify o YT Music sin root. Excluir `Process.myUid()` evita bucles de retroalimentación si el Host emite tonos.
- **Alternativa descartada**: ExoPlayer/Media3 o WebView embebido — permiten retrasar el altavoz del Host, pero no pueden reproducir streams con DRM de Spotify ni YouTube Music.

### 2. Descubrimiento de apps vía `<queries>` (sin `QUERY_ALL_PACKAGES`)
- **Decisión**: Declarar un bloque `<queries>` en `AndroidManifest.xml` con los paquetes de música populares (`com.spotify.music`, `com.google.android.apps.youtube.music`, `com.google.android.youtube`, `com.apple.android.music`, `deezer.android.app`, `com.soundcloud.android`) y el intent `ACTION_MAIN` + `CATEGORY_APP_MUSIC`, ofreciendo "Todo el audio multimedia" como opción predeterminada.
- **Por qué**: Cumple con las restricciones de visibilidad de paquetes de Android 11+ (`targetSdk = 35`) sin requerir el permiso sensible `QUERY_ALL_PACKAGES`.

### 3. Codec Opus mediante `MediaCodec` (`audio/opus`, 48 kHz estéreo, 20 ms)
- **Decisión**: Usar `MediaCodec` nativo de Android (API 29+) configurado a 48 kHz, 2 canales, 128–160 kbps, frames de 20 ms (960 samples/canal = 3,840 bytes PCM entrada → ~320–400 bytes Opus salida).
- **Por qué**: Reduce ~10x el ancho de banda frente a PCM crudo (1.53 Mbps/cliente), haciendo viable múltiples clientes en un Hotspot móvil, sin añadir binarios C++/NDK al APK.
- **Alternativa descartada**: PCM sin comprimir (satura Hotspot con 4+ clientes) y `libopus` vía JNI (añade complejidad de build NDK innecesaria cuando `minSdk = 29` ya incluye Opus en `MediaCodec`).

### 4. Formato de frame binario y transporte por WebSocket dedicado/multiplexado
- **Decisión**: Enviar frames binarios (`Frame.Binary`) sobre el WebSocket existente (o ruta `/ws-stream` autenticada con el mismo token) con cabecera fija de 14 bytes en Big-Endian:
  - `magic/version` (2 bytes: `0x41 0x53` / v1)
  - `seq` (4 bytes `Int`)
  - `targetMasterTimeMs` (8 bytes `Long`)
  - `opusPayload` (resto de bytes)
  Con una cola acotada por cliente (`Channel(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)`).
- **Por qué**: Reutiliza el servidor Ktor CIO y la autenticación de sala existentes; `DROP_OLDEST` garantiza que un cliente con mala señal Wi-Fi nunca bloquee ni retrase a los demás.
- **Alternativa descartada**: UDP Multicast — muchos routers domésticos y Hotspots Android bloquean o degradan multicast Wi-Fi.

### 5. Reproducción en clientes Android: Jitter Buffer + `AudioTrack` (`MODE_STREAM`)
- **Decisión**: Implementar `LiveStreamJitterBuffer` (cola ordenada por `seq` / `localPlayTimeMs`) que alimenta un `AudioTrack` en `MODE_STREAM` con `PERFORMANCE_MODE_LOW_LATENCY`. Cada frame se programa en:
  `localPlayTimeMs = targetMasterTimeMs - clockOffsetMs + calibratedDeviceOffsetMs`.
  Se reutiliza `DriftCorrectionController` comparando `AudioTimestamp` contra el reloj esperado para micro-ajustes de `PlaybackParams.speed` (0.98x–1.02x) y salto directo si el error supera 50 ms.
- **Por qué**: Mantiene la misma matemática de sincronía y calibración que `SyncPlaybackEngine` sin requerir un archivo completo en disco.

### 6. Detección de señal y bloqueo de captura
- **Decisión**: En cada ciclo de captura, calcular si el bloque es silencio digital (`allZeros` o RMS < `-60 dBFS`) durante una ventana de 2.5 segundos y cruzarlo con `AudioManager.isMusicActive`:
  - `ACTIVE`: energía > umbral.
  - `IDLE_PAUSED`: silencio + `!isMusicActive`.
  - `BLOCKED_OR_MUTED`: silencio + `isMusicActive`.

## Risks / Trade-offs

- **[Eco del altavoz del Host en `T = 0`]** → Android no permite retrasar la salida de Spotify/YT Music hacia el altavoz del Host. Mitigación: aviso claro en la UI sugiriendo audífonos/adaptador en el Host si está en la misma habitación, manteniendo los clientes Android sincronizados entre sí.
- **[Apps o pistas que bloquean `AudioPlaybackCapture`]** → Algunas apps fijan `allowAudioPlaybackCapture="false"` devolviendo silencio sin error. Mitigación: detección automática `BLOCKED_OR_MUTED` con guía visible al usuario.
- **[Variabilidad de `MediaCodec` Opus entre fabricantes]** → Algunos dispositivos requieren headers CSD/OpusHead explícitos en `MediaFormat` al configurar el decoder. Mitigación: construir explícitamente el `MediaFormat` con `csd-0` (OpusHead 19 bytes), `csd-1` (pre-skip) y `csd-2` (seek pre-roll) según la especificación de Android `MediaCodec` para Opus, y cubrir el empaquetado/desempaquetado con tests unitarios.
- **[Microcortes en Hotspot Wi-Fi]** → Picos de latencia >180 ms pueden vaciar el jitter buffer. Mitigación: permitir configurar el buffer objetivo (ej. 180 ms por defecto, 280 ms en modo estable) y rellenar huecos de 20 ms con silencio suave.
