# Proposal

## Why

Reproducir música simultáneamente en varios celulares y tablets cercanos suele producir ecos molestos o requerir hardware propietario e Internet, ya que cada dispositivo tiene distinto reloj y distinta latencia física de audio. Esta aplicación permite agrupar dispositivos Android y clientes Web en la misma red local (Wi-Fi o Hotspot) para reproducir audio elegido desde un solo Host en sincronía precisa, combinando auto-calibración acústica y ajuste manual de retraso.

## What Changes

- Se introduce una arquitectura híbrida offline-first (Ruta C) para **Android (API 29+)** donde el dispositivo **Host** ejecuta una app Android que levanta un servidor local HTTP y WebSocket sin depender de Internet, aceptando tanto **clientes con la App Android** como **invitados desde cualquier navegador Web móvil o de tablet**.
- Se habilita la vinculación multicanal de sesiones sobre la misma red local mediante:
  - **NFC (HCE Type 4 Tag)**: acercar teléfonos para unir directamente clientes con la app abierta o abrir automáticamente el reproductor Web en Android desbloqueados sin la app.
  - **Código QR**: enlace local equivalente para tablets sin NFC, invitados iOS o escaneo por cámara.
  - **Descubrimiento en red local (NSD/mDNS) y respaldo manual por IP:Puerto**.
- Se implementa reproducción sincronizada de **archivos de audio locales** seleccionados en el Host (`MP3`, `WAV`, `AAC/M4A`, `FLAC`, `OGG`), con pre-carga previa en clientes, sincronía de reloj estilo NTP sobre WebSocket, control coordinado de reproducción (`Play`, `Pause`, `Seek`, cambio de pista) y corrección continua de deriva, aislando la capa de transporte de audio para no obstruir futuras fuentes de streaming.
- Se incorpora calibración híbrida en tres niveles: sincronía automática de reloj de red, **auto-sincronización acústica ("El Host Escucha")** mediante una ronda automática de *chirps* capturada por el micrófono del Host (para Android y clientes Web sin usar micrófono en el navegador), y **controles bidireccionales de retoque manual (`-10`, `-1`, `+1`, `+10 ms` y slider)** con modo de comparación en pares, pulso seco de prueba y persistencia por dispositivo.
- **Reservado explícitamente fuera de alcance v1 (con puntos de extensión preservados en diseño y contratos):**
  - Retransmisión de música desde servicios de streaming con decodificación en vivo a frames en el Host.
  - Escucha acústica cruzada multi-micrófono entre clientes Android para descontar distancia física en espacios amplios.

## Capabilities

### New Capabilities
- `session-discovery-linking`: Creación de salas locales en el Host Android y vinculación de clientes Android y Web mediante NFC (HCE Type 4 Tag), código QR, descubrimiento NSD/mDNS en red local o ingreso manual.
- `synchronized-local-playback`: Sincronización de reloj Host-cliente estilo NTP, selección y pre-carga HTTP de archivos de audio locales, transporte desacoplado listo para futuras fuentes y reproducción coordinada con corrección continua de deriva.
- `acoustic-and-manual-calibration`: Auto-sincronización acústica secuencial mediante micrófono único en el Host ("El Host Escucha"), validación de confiabilidad de señal, ajuste manual fino bidireccional (`-/+ ms`) en vivo, aislamiento por pares, modo clic de prueba y memoria de compensación por dispositivo.

### Modified Capabilities
<!-- No existen capacidades previas en openspec/specs/. -->

## Impact

- **Nuevo proyecto Android (Kotlin + Jetpack Compose, minSdk 29 / Android 10+)**: incluye capa de servidor embebido (`Ktor` HTTP + WebSocket), servicio en primer plano (`ForegroundService`) y controles `MediaSession`, motor de audio nativo (`AudioTrack`, `AudioRecord`), servicios NFC (`HostApduService` + `NfcAdapter` Reader Mode), descubrimiento `NsdManager`, generación/lectura QR y persistencia local (`DataStore`).
- **Cliente Web embebido (HTML/JS ligero con Web Audio API)**: servido directamente por el Host sobre HTTP local para dispositivos invitados vía QR o NFC sin instalar la app.
- **Dependencias clave previstas**: Ktor Server/Client, Kotlinx Serialization, Jetpack Compose + Material 3, ZXing (QR), Coroutines y FFT/DSP ligero para correlación cruzada de *chirps*.
- **Impacto en red y permisos**: requiere red Wi-Fi compartida o Hotspot del Host; permisos Android de audio/almacenamiento multimedia, micrófono (solo Host para auto-calibración), NFC, red Wi-Fi/multicast y notificaciones de servicio en primer plano.
