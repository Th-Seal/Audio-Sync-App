# Tasks

## 1. Configuración del proyecto Android y contratos base

- [x] 1.1 Inicializar proyecto Android Gradle en Kotlin + Jetpack Compose (`minSdk 29`, `targetSdk 35`) con permisos de red, Wi-Fi, NFC, micrófono, audio multimedia y servicio en primer plano; verificar compilación inicial con `./gradlew assembleDebug`.
- [x] 1.2 Agregar dependencias base (`Ktor Server CIO`, `Ktor Client`, `Kotlinx Serialization`, `ZXing`, `CameraX`, `DataStore Preferences` y `JUnit5/MockK`) y verificar resolución limpia de dependencias mediante `./gradlew dependencies`.
- [x] 1.3 Definir los modelos de protocolo compartido (`SessionJoinInfo`, `PeerState`, `ClockPing/Pong`, `TrackMeta`, `PlayAtCommand`, `CalibrationPlan`, `OffsetUpdate` con `calibrationMode` y `listenerDeviceId` extensibles) y la interfaz desacoplada `AudioTransport`; verificar con pruebas unitarias de serialización/deserialización JSON y compatibilidad de campos por defecto (`./gradlew testDebugUnitTest`).

## 2. Servidor local del Host, servicio en segundo plano y cliente Web

- [ ] 2.1 Implementar `HostSessionService` como `ForegroundService` (`mediaPlayback`/`connectedDevice`) con `WifiLock` y `MediaSession` para mantener activo el servidor local y la reproducción con pantalla apagada; verificar mediante prueba instrumentada de ciclo de vida del servicio y notificación activa.
- [x] 2.2 Construir el servidor embebido Ktor con validación de token de sesión, WebSocket bidireccional de control/reloj, registro en vivo de participantes y entrega HTTP con soporte `Range` (`/api/tracks/{id}`); verificar con pruebas unitarias de Ktor `testApplication` cubriendo tokens válidos/inválidos y descargas parciales.
- [x] 2.3 Implementar el cliente Web ligero embebido en `assets/web/` (`index.html`, `styles.css`, `app.js`) con gestor de desbloqueo de `AudioContext`, cliente WebSocket, reloj NTP local, pre-carga `AudioBuffer` y controles `-10/-1/+1/+10 ms`; verificar en pruebas de navegador local contra el servidor Ktor sirviendo HTTP plano sin Internet.

## 3. Vinculación multicanal: NFC HCE Type 4, QR, NSD y respaldo manual

- [x] 3.1 Implementar `NdefHceService` (`HostApduService`) para el AID NFC Forum Type 4 Tag (`D2760000850101`) sirviendo `CC (E103)` y el mensaje `NDEF RTD_URI (E104)` dinámico de la sala, activando `CardEmulation.setPreferredService` en primer plano; verificar con pruebas unitarias de máquina de estados APDU (`SELECT AID`, `SELECT E103/E104`, `READ BINARY`).
- [ ] 3.2 Implementar lector NFC en pantalla *Unirse* del cliente Android usando `NfcAdapter.enableReaderMode` (`IsoDep`) para interceptar el enlace sin abrir el navegador y degradar limpiamente cuando NFC no exista o esté desactivado; verificar con pruebas unitarias de parseo NDEF/APDU y verificación física entre dos teléfonos Android (uno con app abierta y otro desbloqueado sin app abriendo navegador).
- [x] 3.3 Implementar generador de código QR (ZXing) en la pantalla de sala del Host, lector QR con CameraX en cliente Android, registro/descubrimiento `NsdManager` (`_audiosync._tcp.`) y formulario de ingreso manual `IP:Puerto + token`; verificar mediante pruebas unitarias de codificación/parseo de URI de sala y prueba en subred local descubriendo e ingresando sin NFC.
- [x] 3.4 Construir las pantallas Compose de inicio de sala (Host), pantalla de unión multicanal (Cliente) y roster en vivo de dispositivos conectados (Android/Web) con cierre de sala y expulsión individual; verificar mediante pruebas de UI Compose (`createComposeRule`) de estados de conexión, NFC no disponible y cierre de sesión.

## 4. Reloj maestro NTP local y motor de reproducción sincronizada

- [x] 4.1 Implementar `SessionClockEngine` con ráfagas iniciales de 12 pings RTT, pings periódicos cada `2 s`, filtrado por cuartil inferior de RTT y suavizado exponencial de `clockOffsetMs`; verificar con pruebas unitarias inyectando muestras simuladas con picos atípicos de latencia Wi-Fi.
- [x] 4.2 Implementar selector de pistas de audio local (`OpenDocument` para `MP3`, `WAV`, `AAC/M4A`, `FLAC`, `OGG`) y `PrebufferedFileTransport` como implementación v1 de `AudioTransport`, coordinando descarga previa y estado `READY` en clientes Android y Web; verificar con pruebas unitarias de validación de formato y error ante archivo corrupto/ilegible.
- [x] 4.3 Implementar `SyncPlaybackEngine` en Android (`MediaExtractor` + `MediaCodec` PCM -> `AudioTrack` con `AudioTimestamp` y `PlaybackParams`) y su par en `app.js` Web Audio API para `PLAY_AT`, `PAUSE`, `SEEK` y lazo de deriva (`<= 3 ms` zona muerta, `3-20 ms` micro-velocidad `0.985x-1.015x`, `> 20 ms` seek con micro-fade); verificar con pruebas unitarias de la máquina de cálculo de error temporal y selección de estrategia de convergencia.

## 5. Auto-calibración acústica ("El Host Escucha") y ajuste manual fino

- [x] 5.1 Implementar generador de chirp logarítmico (`1500-8000 Hz`, `100 ms`, `48 kHz` con ventana Hann) para Host, cliente Android y descarga/buffer Web, junto con el generador de pulso seco periódico para el modo de prueba a oído; verificar con pruebas unitarias de espectro/duración y reproducción audible de referencia.
- [x] 5.2 Implementar captura continua `AudioRecord` (`48 kHz`, `UNPROCESSED` con fallback `VOICE_RECOGNITION`) en el Host, orquestación secuencial `CHIRP_PLAN` (`500 ms` por ranura), motor DSP en Kotlin puro (FFT radix-2 + correlación cruzada normalizada) y validación de relación pico/ruido (SNR); verificar con pruebas unitarias sobre señales PCM sintéticas con retardos conocidos (`-120 ms` a `+180 ms`), ecos y ruido blanco descartado.
- [x] 5.3 Construir el panel Mezclador en Compose en el Host y controles sincronizados en clientes Android/Web con botones `-10`, `-1`, `+1`, `+10 ms`, slider, botón *Comparar con Host* (muteo temporal del resto) y toggle de *Pulso Seco*, más persistencia de offsets por `deviceId` en `DataStore`; verificar con pruebas unitarias de store/repositorio y pruebas de UI Compose de actualización bidireccional.

## 6. Verificación de integración multi-dispositivo y pruebas de campo

- [ ] 6.1 Ejecutar suite completa de pruebas unitarias e instrumentadas en un emulador/dispositivo (`./gradlew testDebugUnitTest connectedDebugAndroidTest`) y verificar 0 fallos.
- [ ] 6.2 Ejecutar prueba de extremo a extremo sin Internet en red Wi-Fi/Hotspot real con 1 Host Android, al menos 1 cliente Android (vinculado por NFC HCE y NSD) y 1 invitado Web (vinculado por QR y NFC sin app), verificando pre-carga, ronda automática "El Host Escucha", rechazo ante ruido simulado y ajuste fino `- / +` en vivo sin cortes audibles.
