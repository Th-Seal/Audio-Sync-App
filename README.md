# Audio Sync

Aplicación para **Android (API 29+ / Android 10+)** que vincula inalámbricamente varios celulares y tablets en una misma red local (**Wi-Fi o Hotspot**, 100% sin Internet) para reproducir audio local elegido desde un **Host** en sincronía precisa, combinando auto-calibración acústica y ajuste manual de retraso en milisegundos.

## Características principales (v1.0.0)

- **Arquitectura híbrida offline-first (Ruta C):**
  - El **Host Android** levanta un servidor HTTP y WebSocket local embebido (`Ktor`) dentro de un `ForegroundService` con `WifiLock` y `MediaSession`.
  - **Clientes Android** nativos y **clientes Web** (navegador móvil/tablet sin instalar la app, usando Web Audio API) participan en la misma sala.
- **Vinculación multicanal:**
  - **NFC (HCE Type 4 Tag):** toque espalda con espalda para unir directamente otro Android con la app abierta, o abrir el reproductor Web automáticamente en un Android desbloqueado sin la app.
  - **Código QR:** para tablets sin NFC, invitados iOS o cámara.
  - **Descubrimiento en red local (`NsdManager` / mDNS)** e **ingreso manual (`IP:Puerto` + token)**.
- **Sincronización híbrida en 3 capas:**
  1. **Reloj maestro estilo NTP** sobre WebSocket con filtrado de picos de latencia Wi-Fi.
  2. **Auto-sincronización acústica ("El Host Escucha"):** ronda secuencial de *chirps* logarítmicos (`48 kHz`) capturados por el micrófono del Host con correlación cruzada FFT y validación SNR.
  3. **Ajuste manual fino bidireccional (`-10`, `-1`, `+1`, `+10 ms` y slider):** operable desde el Mezclador del Host o desde cada cliente, con modo **Comparar con Host**, modo **Pulso Seco** y persistencia por dispositivo en `DataStore`.

## Descarga e instalación

Descarga `AudioSync-v1.0.0.apk` y su verificación `AudioSync-v1.0.0.apk.sha256` desde la sección **Releases** del repositorio.

- Requisito mínimo: **Android 10 (API 29) o superior**.

## Compilación desde código fuente

```bash
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

> El proyecto incluye su especificación y plan de arquitectura bajo `openspec/changes/local-multi-device-audio-sync/`.
