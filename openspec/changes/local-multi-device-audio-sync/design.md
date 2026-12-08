# Design

## Context

Proyecto nuevo (greenfield) orientado exclusivamente a **Android (API 29+)** como aplicación nativa para Host y clientes, complementado con un reproductor Web ligero servido por el propio Host para dispositivos invitados sin la app instalada (ver `proposal.md` - Why y `specs/` para el contrato funcional).

Restricciones técnicas que moldean la arquitectura:
- Debe operar **100% offline** sobre Wi-Fi local o el Hotspot del Host sin depender de Internet ni de certificados HTTPS externos (los invitados Web acceden vía `http://<IP_HOST>:<PUERTO>/join?...`).
- En Android 10+ *Android Beam* fue retirado, por lo que la transferencia NFC teléfono-a-teléfono requiere **HCE (Host Card Emulation)** emulando un *NFC Forum Type 4 Tag*.
- En conexiones locales `http://`, los navegadores móviles restringen el acceso al micrófono (`getUserMedia`), pero sí permiten reproducir audio con **Web Audio API**, lo que favorece el modelo acústico donde únicamente graba el micrófono del Host ("El Host Escucha").

## Goals / Non-Goals

**Goals:**
- Lograr una arquitectura modular de 3 capas donde el transporte de archivos pre-cargados en v1 pueda reemplazarse en el futuro por flujo continuo (streaming decodificado en el Host) sin cambiar la capa de reloj, sesión ni calibración.
- Garantizar sincronía perceptualmente limpia (`<= 10 ms` tras calibración) combinando reloj NTP local, auto-calibración acústica con micrófono único del Host y retoque manual fino bidireccional (`-10`, `-1`, `+1`, `+10 ms`).
- Soportar vinculación multicanal homogénea mediante **NFC (HCE Type 4)**, **QR**, **NSD/mDNS** e ingreso manual hacia el mismo endpoint de sesión.
- Mantener vivo el servidor del Host y la reproducción en segundo plano mediante `ForegroundService` + `MediaSession`.

**Non-Goals:**
- **No** implementar captura o decodificación en tiempo real desde servicios de streaming externos (`AudioPlaybackCapture`, HLS/Opus live) en esta versión; solo se reserva el contrato `AudioTransport` para ello.
- **No** implementar escucha acústica cruzada multi-micrófono en v1; solo se reservan los campos `calibrationMode` y `listenerDeviceId` en los mensajes de calibración.
- **No** desarrollar app nativa para iOS, Windows o macOS (los dispositivos externos participan como invitados Web vía QR).

## Decisions

### 1. Stack Híbrido Android Nativo + Web Audio API Embebido
- **Decisión:** Construir la app Android en **Kotlin + Jetpack Compose** (`minSdk 29`), con servidor HTTP/WebSocket embebido en **Ktor (CIO/Netty)**, reproducción nativa con `AudioTrack` / `MediaExtractor` + `PlaybackParams`, captura de micrófono con `AudioRecord`, y servir el cliente Web (`index.html`, `app.js`, `styles.css`) directamente desde `assets/web/` del Host usando **Web Audio API** (`AudioContext` + `AudioBufferSourceNode`).
- **Alternativas consideradas:**
  - *Flutter / React Native:* requeriría puentes nativos igualmente complejos para `HostApduService` (HCE), `AudioRecord UNPROCESSED`, `AudioTrack` con `AudioTimestamp` y `NsdManager`, sin ofrecer ventaja al limitarnos a Android.
  - *WebRTC DataChannels para clientes Web:* agrega negociación ICE/SDP innecesaria en red LAN cuando en v1 el archivo se pre-carga por HTTP y el reloj/control viaja sobre WebSocket estándar en `http://`.

### 2. Arquitectura en 3 Capas Desacopladas (Aislamiento para Streaming Futuro)
- **Decisión:** Estructurar el dominio de reproducción en tres capas separadas:
  1. **Capa 1 — Sesión, Reloj y Offsets (`SessionClockEngine`):** gestiona tokens, lista de pares, estimación `clockOffsetMs` respecto al reloj monotónico del Host (`SystemClock.elapsedRealtime()`) y el registro `Map<deviceId, offsetMs>`.
  2. **Capa 2 — Contrato `AudioTransport` (`PrebufferedFileTransport` en v1):** en v1 expone pistas locales mediante HTTP con soporte `Range` (`/api/tracks/{trackId}?token=...`) y emite eventos `TrackPrepared(trackId, codecMeta, durationMs)`; los clientes descargan y decodifican en memoria/caché antes de marcar `READY`. En el futuro, una implementación `ChunkedStreamTransport` podrá entregar frames Opus/PCM con timestamp usando exactamente los mismos eventos de reloj y offsets de Capa 1 y Capa 3.
  3. **Capa 3 — Motor de Playout y Convergencia (`SyncPlaybackEngine`):** traduce `targetHostTimeMs` a tiempo local mediante `localPlayAtMs = targetHostTimeMs - clockOffsetMs + manualOffsetMs`.
- **Alternativas consideradas:** *Decodificar siempre PCM en el Host y enviar chunks desde v1.* Se descartó para v1 por mayor consumo de batería, ancho de banda Wi-Fi y complejidad innecesaria cuando las pistas ya viven en el almacenamiento del Host; dejar el límite `AudioTransport` evita reescritura al escalar a streaming.

### 3. Vinculación Multicanal: NFC HCE Type 4 + QR + NSD/mDNS + IP Manual
- **Decisión:** Unificar todos los canales sobre una misma URI de sala (`http://<HOST_IP>:<PORT>/join?token=<TOKEN>&name=<ROOM>`):
  - **NFC Emisor (Host):** `HostApduService` registrado para el AID estándar **NFC Forum Type 4 Tag (`D2760000850101`)**, sirviendo el *Capability Container* (`E103`) y el archivo NDEF (`E104`) con el registro `RTD_URI` dinámico de la sala activa. Mientras la pantalla de sala está en primer plano, invoca `CardEmulation.setPreferredService()` para evitar que Google Wallet intercepte el toque.
  - **NFC Receptor (Cliente Android):** cuando está en la pantalla *Unirse*, activa `NfcAdapter.enableReaderMode()` con `FLAG_READER_NFC_A or FLAG_READER_SKIP_NDEF_CHECK` y consulta directamente `IsoDep` (`SELECT AID` -> `SELECT E104` -> `READ BINARY`), uniendo al cliente dentro de la app sin lanzar el navegador. Si otro Android desbloqueado sin la app toca el Host, el sistema operativo lee el mismo Type 4 Tag estándar y abre el enlace directamente en su navegador.
  - **QR y Red Local:** generación local de QR con ZXing (mismo URI) + cámara CameraX/ZXing en cliente Android + anuncio mDNS vía `NsdManager` (`_audiosync._tcp.`) + formulario de `IP:Puerto` manual.
- **Alternativas consideradas:** *Android Beam / P2P NFC* (obsoleto y eliminado desde Android 10) o *solo QR* (menos ágil entre teléfonos con NFC, aunque QR sigue siendo indispensable para tablets sin antena NFC e invitados iOS).

### 4. Reloj Maestro NTP Local, Buffer de Adelanto y Convergencia Suave
- **Decisión:**
  - **Reloj Maestro:** Al conectar por WebSocket, el cliente ejecuta una ráfaga inicial de 12 mensajes `CLOCK_PING(t1_client)` -> `CLOCK_PONG(t1_client, t2_host, t3_host)` -> recepción `t4_client`, y luego pings continuos cada `2 s`. Se conservan las muestras del cuartil inferior de `RTT = (t4 - t1) - (t3 - t2)` y se suaviza `offset = ((t2 - t1) + (t3 - t4)) / 2` mediante filtro exponencial para inmunizar contra picos Wi-Fi.
  - **Colchón de adelanto y ajuste suave:** Cada orden `PLAY_AT(trackId, trackPosMs, targetHostTimeMs)` programa el arranque con `~500 ms` de adelanto. Esto absorbe el jitter de red y permite ajustar offsets hasta `+/- 400 ms` en vivo. Durante reproducción activa:
    - Si `|errorMs| <= 3 ms`: zona muerta (sin acción, evita oscilaciones).
    - Si `3 ms < |errorMs| <= 20 ms`: micro-ajuste de velocidad (`0.985x` o `1.015x` en `AudioTrack` / `AudioBufferSourceNode.playbackRate`) durante unos cientos de milisegundos hasta converger suavemente sin chasquidos.
    - Si `|errorMs| > 20 ms`: salto directo (`seek` / reprogramación de muestra exacta con micro-fade de `10 ms`).
- **Alternativas consideradas:** *Reiniciar el reproductor (`stop/seek/start`) en cada toque de `-1/+1 ms`.* Se descartó porque produce cortes audibles molestos justo cuando el usuario intenta afinar al oído.

### 5. Auto-Calibración Acústica ("El Host Escucha") + Mezclador Persistente
- **Decisión:**
  - **Señal de prueba:** Chirp logarítmico de `100 ms` (`1500 Hz -> 8000 Hz`, ventana Hann en bordes para evitar clics) pre-generado en PCM `48 kHz` y servido/embebido también como `WAV`/buffer en el cliente Web.
  - **Orquestación en una sola pista grabada:** El Host inicia `AudioRecord` a `48000 Hz` PCM mono 16-bit usando `AudioSource.UNPROCESSED` (fallback automático a `VOICE_RECOGNITION` si el fabricante no lo soporta, evitando cancelación de eco/AGC) durante `N_devices * 500 ms + 600 ms`. Programa una secuencia `CHIRP_PLAN` sincronizada por reloj: Host suena en `T0`, Cliente 1 en `T0 + 500 ms`, Cliente 2 en `T0 + 1000 ms`, etc.
  - **Cálculo DSP:** Sobre cada ventana esperada de `500 ms`, se ejecuta **correlación cruzada normalizada / GCC-PHAT** (mediante FFT radix-2 en Kotlin puro) contra la plantilla del chirp. Al restar `t_arrival_client_k - t_arrival_host - (k * 500 ms)`, **la latencia interna del micrófono del Host se cancela matemáticamente**.
  - **Confiabilidad y extensibilidad:** Solo si `peakToNoiseRatio >= umbral` (ej. `>= 6.0` sobre la mediana de energía fuera del pico) se actualiza `autoOffsetMs` del cliente y se envía `SET_OFFSET`; de lo contrario se mantiene el valor previo y se reporta qué dispositivo tuvo señal débil o ruido. Todos los mensajes llevan `calibrationMode = "HOST_LISTENS"` y `listenerDeviceId = "host"` para habilitar `CROSS_MIC` en el futuro sin cambiar el esquema base.
  - **Retoque manual y persistencia:** Tanto el Mezclador del Host como la pantalla de cada cliente comparten estado sobre WebSocket (`UPDATE_OFFSET`, `SOLO_COMPARE(deviceId?)`, `TEST_PULSE_MODE(enabled)`). El Host persiste `Map<deviceId, savedOffsetMs>` en `DataStore` local.
- **Alternativas consideradas:** *Tono fijo (`sine beep` 1 kHz) por detección de umbral de amplitud.* Descartado porque los ecos de sala y el ruido ambiente distorsionan el flanco de subida; el chirp con correlación cruzada comprime la energía en un pico temporal sub-milisegundo muy resistente a ruido.

## Risks / Trade-offs

- **[Ruido ambiente o altavoces lejanos durante auto-calibración]** → Se evalúa relación pico/ruido (SNR) por cada cliente antes de aplicar el resultado, conservando el offset previo si es ambiguo y ofreciendo el modo *Pulso Seco* + botones `- / + ms` como respaldo inmediato.
- **[Diferencias de hardware NFC (tablets sin NFC o gestores como Google Wallet interceptando HCE)]** → El Host registra `setPreferredService` mientras la sala está en primer plano y muestra simultáneamente **código QR + NSD + IP manual**, asegurando que ningún dispositivo quede fuera.
- **[Políticas agresivas de ahorro de batería en Android (Doze) o Hotspot cerrando sockets]** → Ejecutar servidor y motor Host en `ForegroundService` (`FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` / `CONNECTED_DEVICE`), mantener `WifiManager.WifiLock` mientras haya sala activa y enviar *heartbeats* periódicos en WebSocket con reconexión automática del cliente conservando `deviceId`.
- **[Navegadores Web (especialmente iOS Safari) bloqueando `AudioContext` sin gesto previo o suspendiendo audio al apagar pantalla]** → Mostrar botón explícito de *"Activar Audio"* al unirse por Web y adquirir *WakeLock* / aviso visible en el cliente Web cuando esté activo.
- **[Variación del retardo interno del decodificador MP3/M4A entre distintas marcas]** → En v1, como cada dispositivo compensa mediante la auto-calibración acústica + retoque manual en la pista activa (y las pistas se pre-decodifican en Web Audio / se alinean por `AudioTrack` en Android), el desfase residual queda absorbido; además, la Capa 2 `AudioTransport` queda aislada para introducir decodificación unificada en el Host cuando se escale a streaming.
