# Audio Sync

Aplicación para **Android (API 29+ / Android 10+)** que vincula inalámbricamente varios celulares y tablets en una misma red local (**Wi-Fi o Hotspot**, 100% sin Internet) para reproducir audio local elegido desde un **Host** en sincronía precisa, combinando auto-calibración acústica y ajuste manual de retraso en milisegundos.

## Características principales (v1.0.3)

- **Dos modos de operación coexistentes:**
  1. **Modo Archivo Local (`PREBUFFERED_FILE`):** el **Host Android** sirve archivos locales (`MP3`, `WAV`, `AAC/M4A`, `FLAC`, `OGG`) mediante servidor HTTP/WebSocket embebido (`Ktor`) dentro de un `ForegroundService` con `WifiLock` y `MediaSession`, con soporte para **clientes Android** y **clientes Web**.
  2. **Modo Streaming en vivo — Captura del Host (`CHUNKED_STREAM`, solo clientes Android):** captura el audio interno del Host mediante `MediaProjection` + `AudioPlaybackCapture` (Android 10+ / API 29+), ya sea de **todo el audio multimedia** o filtrado por una app específica (como **Spotify** o **YouTube Music**), codifica bloques PCM de 20 ms (48 kHz estéreo) a **Opus** vía `MediaCodec` y distribuye frames binarios etiquetados con `targetMasterTimeMs` hacia clientes Android sincronizados mediante jitter buffer y `AudioTrack`.
- **Vinculación multicanal:**
  - **NFC (HCE Type 4 Tag):** toque espalda con espalda para unir directamente otro Android con la app abierta, o abrir el reproductor Web automáticamente en un Android desbloqueado sin la app.
  - **Código QR:** para tablets sin NFC, invitados iOS o cámara.
  - **Descubrimiento en red local (`NsdManager` / mDNS)** e **ingreso manual (`IP:Puerto` + token)**.
- **Sincronización híbrida en 3 capas:**
  1. **Reloj maestro estilo NTP** sobre WebSocket con filtrado de picos de latencia Wi-Fi.
  2. **Auto-sincronización acústica ("El Host Escucha"):** ronda secuencial de *chirps* logarítmicos (`48 kHz`) capturados por el micrófono del Host con correlación cruzada FFT y validación SNR.
  3. **Ajuste manual fino bidireccional (`-10`, `-1`, `+1`, `+10 ms` y slider):** operable desde el Mezclador del Host o desde cada cliente, con modo **Comparar con Host**, modo **Pulso Seco** y persistencia por dispositivo en `DataStore`.

## Especificaciones (OpenSpec)

Las capacidades del sistema están especificadas bajo `openspec/specs/`:
- `openspec/specs/session-discovery-linking/spec.md`
- `openspec/specs/synchronized-local-playback/spec.md`
- `openspec/specs/acoustic-and-manual-calibration/spec.md`
- `openspec/specs/live-host-audio-streaming/spec.md`

## Compilación desde código fuente

```bash
./gradlew testDebugUnitTest assembleDebug assembleRelease
```
