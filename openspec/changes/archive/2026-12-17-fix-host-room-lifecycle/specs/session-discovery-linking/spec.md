# Spec Delta

## MODIFIED Requirements

### Requirement: Host local session creation
El dispositivo Host Android SHALL crear y mantener una sala de audio sobre la red Wi-Fi compartida o su propio Hotspot sin requerir acceso a Internet, exponiendo un enlace local de ingreso con token de sesión, seleccionando automáticamente un puerto libre si el puerto predeterminado está ocupado y conservando la sala activa aunque la pantalla del Host se apague o se creen salas sucesivas.

#### Scenario: Sala creada correctamente en red local sin Internet
- **WHEN** el usuario inicia una sesión como Host mientras el dispositivo tiene una IP local de Wi-Fi o Hotspot
- **THEN** el sistema inicia la sala local con un token de sesión y permanece en la pantalla de sala activa lista para recibir dispositivos sin regresar inesperadamente a la pantalla inicial

#### Scenario: Intento de crear sala sin red local activa
- **WHEN** el usuario intenta iniciar una sesión como Host sin conexión Wi-Fi ni Hotspot activo
- **THEN** el sistema informa que se requiere activar Wi-Fi o Hotspot local antes de abrir la sala

#### Scenario: Puerto local predeterminado ocupado al crear o recrear sala
- **WHEN** el usuario crea o vuelve a abrir una sala como Host mientras el puerto local predeterminado aún está en uso
- **THEN** el sistema enlaza automáticamente el siguiente puerto libre disponible y publica el enlace de ingreso actualizado, o muestra un mensaje de error claro si ningún puerto pudo abrirse

#### Scenario: Cierre desde la notificación frente a reinicio interno de sesión
- **WHEN** el usuario pulsa detener la sala desde la notificación persistente del sistema
- **THEN** el sistema cierra la sesión activa y regresa a la pantalla inicial, mientras que las limpiezas internas previas a iniciar una nueva sala no cancelan la sala recién abierta
