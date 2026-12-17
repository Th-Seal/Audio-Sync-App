# Proposal

## Why

Al pulsar **"Crear Sala como Host"** en dispositivos físicos (incluyendo Android 14+ / `targetSdk 35`), la app avanzaba un instante a la pantalla de sala y regresaba de inmediato a la pantalla inicial (`HOME`), impidiendo crear salas en intentos posteriores. Esta corrección ya fue implementada y publicada en `v1.0.1` (commits `87ad9b4` y `ea55713`), y se registra formalmente en OpenSpec para mantener trazabilidad completa y especificaciones principales sincronizadas.

## What Changes

- Separar la detención programática del servicio foreground (`ACTION_STOP`, silenciosa) del cierre solicitado por el usuario desde la notificación (`ACTION_STOP_FROM_NOTIFICATION`, que emite `MediaControlEvent.StopSession`) en `HostSessionService`.
- Ajustar `foregroundServiceType` de `HostSessionService` a `mediaPlayback` en `AndroidManifest.xml` y `ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` en código para evitar excepciones de seguridad en Android 14+ (`targetSdk 35`).
- Serializar transiciones de sesión en `AudioSyncViewModel` mediante `sessionTransitionMutex`, mover el arranque/cierre del servidor a `Dispatchers.IO`, evitar `ACTION_STOP` previo al crear sala y exponer errores de enlace de red en `HOME`.
- Agregar respaldo automático de puertos en `HostKtorServer.start()` (`8765..8775` y puerto efímero `0`) y pruebas de regresión Robolectric en `HostSessionServiceRobolectricTest` y `AudioSyncViewModelHostLifecycleTest`.

## Capabilities

### New Capabilities

### Modified Capabilities
- `session-discovery-linking`: Refinar `Host local session creation` para garantizar estabilidad al crear y recrear salas en Android 14+, respaldo automático de puerto local cuando el puerto base está ocupado y separación entre limpieza interna y cierre iniciado desde la notificación.

## Impact

- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/audiosync/app/service/HostSessionService.kt`
- `app/src/main/java/com/audiosync/app/server/HostKtorServer.kt`
- `app/src/main/java/com/audiosync/app/ui/AudioSyncViewModel.kt`
- `app/src/test/java/com/audiosync/app/service/HostSessionServiceRobolectricTest.kt`
- `app/src/test/java/com/audiosync/app/ui/AudioSyncViewModelHostLifecycleTest.kt`
