# Design

## Context

Véase `proposal.md` para la motivación. Antes del commit `87ad9b4`, `AudioSyncViewModel.startHostSession()` llamaba a `stopAllSessions()`, que enviaba `ACTION_STOP` de forma asíncrona a `HostSessionService`. Ese intent llegaba después de pasar la UI a `HOST_ROOM`, disparando `MediaControlEvent.StopSession` y devolviendo inmediatamente el estado a `HOME`. Además, declarar `foregroundServiceType="mediaPlayback|connectedDevice"` provocaba `SecurityException` en Android 14+ (`targetSdk 35`) al iniciar el servicio en primer plano.

## Goals / Non-Goals

**Goals:**
- Garantizar que crear una sala como Host (y recrearla tras cerrar) mantenga la pantalla `HOST_ROOM` estable sin condiciones de carrera con el servicio foreground.
- Compatibilidad limpia con las restricciones de Foreground Service en Android 14+ (`targetSdk 35`).
- Tolerar puertos locales ocupados temporalmente mediante respaldo automático.

**Non-Goals:**
- Modificar el protocolo de descubrimiento NSD/mDNS o el emulador NFC HCE.

## Decisions

1. **Separación de acciones de parada en `HostSessionService`**
   - `ACTION_STOP` detiene el servicio foreground sin emitir `MediaControlEvent.StopSession`; solo `ACTION_STOP_FROM_NOTIFICATION` (asignado al botón de la notificación) emite `StopSession` para cerrar la sala en la UI.
   - En `AudioSyncViewModel.tearDownSessionsLocked(stopHostService = false)`, iniciar una nueva sala evita enviar parada al servicio; al cerrar sesión (`stopHostService = true`), detiene el servicio con `appContext.stopService(...)` únicamente si `HostSessionService.activeState.value` es verdadero.

2. **Tipo de servicio foreground `mediaPlayback` únicamente**
   - Declarar `android:foregroundServiceType="mediaPlayback"` en `AndroidManifest.xml` y usar `ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` en `startAsForeground()`, eliminando `connectedDevice` que requería permisos no usados.

3. **Serialización de transiciones y respaldo de puertos en `HostKtorServer`**
   - Proteger `startHostSession` y `stopAllSessions` con `sessionTransitionMutex` ejecutando `server.start` y `server.stop` en `Dispatchers.IO`.
   - En `HostKtorServer.start(preferredPort)`, intentar `preferredPort..(preferredPort + 10)` seguido del puerto efímero `0` y resolver el puerto efectivo vía `resolvedConnectors()`, reportando error en `uiState.networkError` si falla el enlace.

## Risks / Trade-offs

- [Cambio de puerto local si `8765` está ocupado] → El enlace QR/NFC/NSD y la tarjeta de IP manual leen `joinInfo.port` dinámico devuelto por `server.start(...)`, por lo que clientes Android y Web se conectan al puerto real sin configuración manual extra.
