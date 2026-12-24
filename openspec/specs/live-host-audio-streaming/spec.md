# live-host-audio-streaming Specification

## Purpose

Habilita un modo adicional de transmisión en vivo que captura el audio interno reproducido en el Host (desde cualquier app multimedia o una app específica como Spotify o YouTube Music), lo codifica en Opus con marcas de tiempo del reloj maestro y lo reproduce de forma sincronizada en clientes Android conectados sin reemplazar el modo de archivo local existente.

## Requirements

### Requirement: Coexisting live streaming mode alongside local file playback
El Host SHALL ofrecer un selector de modo entre reproducción de archivo local (`PREBUFFERED_FILE`) y streaming en vivo por captura del Host (`CHUNKED_STREAM`) sin eliminar ni degradar el flujo existente de archivos locales.

#### Scenario: Switching from local file mode to live streaming mode
- **WHEN** el Host cambia de modo archivo local a modo streaming en vivo mientras una pista local está cargada o reproduciéndose
- **THEN** el Host detiene limpiamente la reproducción local, notifica a los clientes el cambio de modo a `CHUNKED_STREAM` y solicita el permiso del sistema `MediaProjection` antes de iniciar la captura

#### Scenario: Returning from live streaming mode to local file mode
- **WHEN** el Host detiene el streaming en vivo o regresa al modo archivo local
- **THEN** el Host libera `AudioRecord`, el codificador Opus y `MediaProjection`, notifica a los clientes la finalización del stream y permite seleccionar y reproducir archivos locales normalmente

### Requirement: Host internal audio capture with global and per-app filtering
El Host SHALL capturar audio interno mediante `AudioPlaybackCapture` (Android 10+ / API 29+) en un `ForegroundService` con `mediaProjection`, permitiendo elegir entre captura global de audio multimedia (excluyendo el UID de Audio Sync) o captura filtrada al UID de una aplicación específica descubierta mediante `<queries>`.

#### Scenario: Capturing all media audio by default
- **WHEN** el usuario inicia el streaming en vivo con la opción predeterminada "Todo el audio multimedia"
- **THEN** el Host configura `AudioPlaybackCaptureConfiguration` con `USAGE_MEDIA` y `USAGE_GAME`, excluye el UID de la propia app Audio Sync y comienza a capturar bloques PCM de 48 kHz estéreo de 20 ms

#### Scenario: Filtering capture to a specific music app
- **WHEN** el usuario selecciona una aplicación instalada descubierta por `<queries>` (por ejemplo Spotify o YouTube Music)
- **THEN** el Host configura `AudioPlaybackCaptureConfiguration` con `addMatchingUid(selectedUid)` para capturar únicamente el audio emitido por esa aplicación

#### Scenario: User denies MediaProjection consent
- **WHEN** el usuario cancela o rechaza el diálogo del sistema de `MediaProjection`
- **THEN** el Host no inicia el stream, muestra un mensaje explicativo no bloqueante y mantiene la sala operativa

### Requirement: Live signal and capture-blocking detection
El Host SHALL monitorear la energía PCM capturada junto con `AudioManager.isMusicActive` para informar en tiempo real si el stream está transmitiendo audio, si la música está en pausa o si la aplicación origen está bloqueando la captura.

#### Scenario: Active audio signal detected
- **WHEN** los bloques PCM capturados superan el umbral de energía (`-60 dBFS`)
- **THEN** la interfaz del Host muestra estado de transmisión activa con indicador de nivel de señal

#### Scenario: Source app paused or idle
- **WHEN** los bloques PCM son silencio durante más de 2 segundos y `AudioManager.isMusicActive` es falso
- **THEN** la interfaz del Host indica que está esperando audio de la app de música

#### Scenario: Source app blocks capture or Host media volume is zero
- **WHEN** los bloques PCM son ceros digitales durante más de 2 segundos mientras `AudioManager.isMusicActive` es verdadero
- **THEN** la interfaz del Host muestra una advertencia indicando que se detecta reproducción en el sistema pero la captura recibe silencio (posible bloqueo de captura por la app/pista o volumen multimedia en cero)

### Requirement: Low-latency Opus encoding and timestamped broadcast
El Host SHALL codificar cada bloque PCM de 20 ms a formato **Opus** mediante `MediaCodec`, etiquetar cada frame con secuencia monotónica y `targetMasterTimeMs` futuro según el reloj maestro, y distribuir los frames binarios únicamente a clientes Android autenticados sin que un cliente lento bloquee a los demás.

#### Scenario: Encoding and broadcasting Opus frames
- **WHEN** el motor de captura produce un bloque PCM de 20 ms (48 kHz estéreo)
- **THEN** el Host lo codifica a Opus, calcula `targetMasterTimeMs = nowMasterMs + targetBufferMs`, empaqueta `[seq, targetMasterTimeMs, opusPayload]` y lo envía por WebSocket binario a los clientes Android conectados

#### Scenario: Dropping stale frames for slow clients
- **WHEN** un cliente Android conectado acumula retraso en el envío de red por congestión Wi-Fi
- **THEN** el servidor descarta frames antiguos pendientes para ese cliente sin bloquear ni retrasar el broadcast hacia los demás clientes

### Requirement: Synchronized Android client stream playback and drift correction
Cada cliente Android conectado SHALL decodificar los frames Opus recibidos, programar su reproducción mediante un jitter buffer en `localPlayTimeMs = targetMasterTimeMs - clockOffsetMs + calibratedDeviceOffsetMs`, y aplicar corrección continua de deriva reutilizando `SessionClockEngine`, `DriftCorrectionController` y `DeviceOffsetRepository`.

#### Scenario: Aligned playback across multiple Android clients
- **WHEN** dos o más clientes Android reciben el mismo flujo Opus etiquetado con `targetMasterTimeMs`
- **THEN** cada cliente decodifica a PCM 48 kHz estéreo, espera al instante `localPlayTimeMs` en su jitter buffer y reproduce en `AudioTrack` en modo `STREAM` manteniendo sincronía con su offset calibrado

#### Scenario: Late frame or packet loss handling
- **WHEN** un frame llega después de su `localPlayTimeMs` o se detecta un salto en `seq`
- **THEN** el cliente descarta los frames vencidos sin acumular latencia y rellena huecos de 20 ms con silencio suave o PLC para evitar artefactos bruscos

#### Scenario: Live manual offset adjustment during streaming
- **WHEN** el usuario ajusta el offset manual en milisegundos desde el mezclador o el cliente mientras el stream está activo
- **THEN** el cliente actualiza `calibratedDeviceOffsetMs` en vivo y el jitter buffer re-alinea el consumo de frames sin reiniciar la sesión

### Requirement: Android-only scope and Host speaker latency notice
El sistema SHALL restringir el modo de streaming en vivo a clientes Android, notificar claramente a clientes Web conectados que este modo no está soportado en navegador, e informar al usuario del Host sobre la limitación de Android respecto al altavoz local en `T = 0` durante la captura de apps externas.

#### Scenario: Web client connected during live streaming mode
- **WHEN** el Host activa el modo streaming en vivo mientras existe un cliente Web conectado en la sala
- **THEN** el cliente Web recibe el estado de modo `CHUNKED_STREAM` y muestra un aviso claro de que el streaming en vivo requiere la app Android, sin intentar decodificar los frames binarios

#### Scenario: Host speaker echo guidance
- **WHEN** el Host inicia el modo streaming en vivo
- **THEN** la interfaz del Host muestra una recomendación breve explicando que el altavoz local suena en `T = 0` (sin retraso) y sugiriendo usar audífonos/adaptador en el Host si se desea evitar eco en la misma habitación
